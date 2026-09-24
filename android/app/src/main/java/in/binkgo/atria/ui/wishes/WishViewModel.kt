package `in`.binkgo.atria.ui.wishes

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.contacts.ContactDetail
import `in`.binkgo.atria.contacts.ContactFieldDto
import `in`.binkgo.atria.contacts.ContactsRepository
import `in`.binkgo.atria.contacts.Occasion
import `in`.binkgo.atria.contacts.OccasionsRepository
import `in`.binkgo.atria.ui.contacts.localIsoDate
import `in`.binkgo.atria.wishes.WhatsAppNumber
import `in`.binkgo.atria.wishes.WishKind
import `in`.binkgo.atria.wishes.WishTemplate
import `in`.binkgo.atria.wishes.WishTemplates
import `in`.binkgo.atria.wishes.WishedStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The one occasion the wish screen is open for: a contact plus which of their occasions today. */
data class WishTarget(val contactId: String, val kind: String, val label: String?)

data class WishUiState(
    val target: WishTarget? = null,
    val displayName: String = "",
    val firstName: String = "",
    val hasPhoto: Boolean = false,
    val occasionLine: String = "",
    /** Today's other occasions, so a household with two birthdays can hop between them. */
    val others: List<Occasion> = emptyList(),
    val templates: List<WishTemplate> = emptyList(),
    val templateIndex: Int = 0,
    val message: String = "",
    val phones: List<ContactFieldDto> = emptyList(),
    val phone: String? = null,
    val loading: Boolean = false,
    val loadFailed: Boolean = false,
) {
    /** Null hides the WhatsApp button rather than sending it to a number that can't be one. */
    val whatsAppDigits: String?
        get() = phone?.let(WhatsAppNumber::digits)
}

/**
 * Drives the wish screen: loading the contact and today's occasions
 * together, picking a template and a number, and recording that a wish went
 * out.
 *
 * Detail and occasions are fetched concurrently in [open] because neither
 * answers the other's question — the contact gives the name, phone and
 * photo, the occasions call gives the reason ("turns 30 today") and the
 * siblings to switch between — and there is no reason to pay for them one
 * after another.
 */
class WishViewModel(application: Application) : AndroidViewModel(application) {

    private val contacts = ContactsRepository(AppGraph.api(application))
    private val occasions = OccasionsRepository(AppGraph.api(application))

    private val _state = MutableStateFlow(WishUiState())
    val state: StateFlow<WishUiState> = _state.asStateFlow()

    private val _wishedToday = MutableStateFlow<Set<String>>(emptySet())
    val wishedToday: StateFlow<Set<String>> = _wishedToday.asStateFlow()

    /**
     * The in-flight [load], cancelled by every fresh [open]/[retry] so a slow
     * first answer can never land after a faster second one and overwrite the
     * target the user actually switched to.
     */
    private var loadJob: Job? = null

    /**
     * True once the user has hand-edited the message for the current target.
     * A [retry] after a failed load must not clobber typed text with the
     * template default — this is what [applyLoad] checks to decide which one
     * wins.
     */
    private var edited = false

    init {
        refreshWished()
    }

    fun open(target: WishTarget) {
        loadJob?.cancel()
        edited = false
        _state.value = WishUiState(target = target, loading = true)
        loadJob = viewModelScope.launch { load(target) }
    }

    /** Same as [open] — a different target is simply a different page to load. */
    fun switchTo(target: WishTarget) = open(target)

    /**
     * Re-runs the load for the same target without resetting the screen, so a
     * message the user already typed survives a failed load being retried.
     */
    fun retry() {
        val target = _state.value.target ?: return
        loadJob?.cancel()
        // Cleared here, not just left to applyLoad's next success: while the
        // retry is in flight the screen should show the loading indicator,
        // not the same failed state it's trying to get out of.
        _state.update { it.copy(loading = true, loadFailed = false) }
        loadJob = viewModelScope.launch { load(target) }
    }

    fun pickTemplate(index: Int) {
        val templates = _state.value.templates
        if (index !in templates.indices) return
        edited = false
        _state.update { it.copy(templateIndex = index, message = templates[index].text) }
    }

    /** Free-hand edits don't move [WishUiState.templateIndex] — the chips just stop matching. */
    fun editMessage(text: String) {
        edited = true
        _state.update { it.copy(message = text) }
    }

    fun pickPhone(value: String) = _state.update { it.copy(phone = value) }

    /**
     * Only called once the message has actually gone out (WhatsApp/SMS
     * opened, or the text copied), so a wish that was merely viewed never
     * counts as sent.
     *
     * Runs in [viewModelScope] rather than the caller's own scope: the
     * caller here is `MainActivity`, and closing the wish screen right after
     * calling this — which every caller does — would cancel a coroutine
     * scoped to the Activity before the write ever reached disk.
     */
    fun markSent() {
        val target = _state.value.target ?: return
        viewModelScope.launch {
            val year = wishYear()
            WishedStore.markWished(
                getApplication(),
                WishedStore.key(target.contactId, target.kind, target.label, year),
                year,
            )
            refreshWished()
        }
    }

    fun refreshWished() {
        viewModelScope.launch {
            _wishedToday.value = WishedStore.wished(getApplication(), wishYear())
        }
    }

    private suspend fun load(target: WishTarget) = coroutineScope {
        val detailAsync = async { contacts.detail(target.contactId) }
        val todayAsync = async { occasions.upcoming(0, localIsoDate()) }
        applyLoad(target, detailAsync.await(), todayAsync.await())
    }

    /**
     * Guarded by target equality rather than trusting the caller: [open] and
     * [retry] both cancel the previous [loadJob] before starting a new one,
     * but cancellation isn't instant, so a load already past its last
     * suspension point can still reach here for a target the user has since
     * left. Applying it then would overwrite whatever the current target has
     * already shown.
     */
    private fun applyLoad(target: WishTarget, detail: ContactDetail?, today: List<Occasion>?) {
        if (_state.value.target != target) return

        val matching =
            today?.firstOrNull {
                it.contactId == target.contactId && it.kind == target.kind && it.label == target.label
            }
        val others =
            today.orEmpty().filterNot {
                it.contactId == target.contactId && it.kind == target.kind && it.label == target.label
            }

        // The name used inside the templates: the real given name when the
        // contact loaded, the occasion's display name as a fallback so Copy
        // still has a usable message, and only "there" when neither answered.
        val templateName =
            when {
                detail != null -> WishTemplates.firstName(detail.givenName, detail.displayName)
                matching != null -> WishTemplates.firstName(null, matching.displayName)
                else -> "there"
            }
        val templates = WishTemplates.forKind(WishKind.of(target.kind), templateName, target.label)

        _state.update {
            it.copy(
                displayName = detail?.displayName ?: matching?.displayName ?: "",
                firstName = if (detail != null || matching != null) templateName else "",
                hasPhoto = detail?.hasPhoto ?: matching?.hasPhoto ?: false,
                occasionLine = matching?.let(::occasionLine) ?: "",
                others = others,
                templates = templates,
                templateIndex = 0,
                // A reload (retry) of the same target keeps whatever the user
                // already typed instead of stomping it with the template
                // default — see `edited`.
                message = if (edited) it.message else templates.firstOrNull()?.text ?: "",
                phones = detail?.let { d -> WishTemplates.phones(d.fields) } ?: emptyList(),
                phone = detail?.let { d -> WishTemplates.defaultPhone(d.fields)?.value },
                loading = false,
                loadFailed = detail == null,
            )
        }
    }

    private fun occasionLine(occasion: Occasion): String =
        when (WishKind.of(occasion.kind)) {
            WishKind.Birthday -> (occasion.turningAge?.let { "turns $it" } ?: "birthday") + " today"
            WishKind.Anniversary -> "anniversary today"
            WishKind.Custom -> "${occasion.label} today"
        }

    private fun wishYear(): Int = localIsoDate().take(4).toInt()
}
