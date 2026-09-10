package `in`.binkgo.atria.ui.contacts

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.contacts.ContactDetail
import `in`.binkgo.atria.contacts.ContactInput
import `in`.binkgo.atria.contacts.ContactSummary
import `in`.binkgo.atria.contacts.ContactSyncScheduler
import `in`.binkgo.atria.contacts.ContactsRepository
import android.net.Uri
import `in`.binkgo.atria.contacts.ContactFieldDto
import `in`.binkgo.atria.contacts.DeviceContacts
import `in`.binkgo.atria.contacts.DeviceIdStore
import `in`.binkgo.atria.contacts.PartialDate
import `in`.binkgo.atria.ledger.LedgerRepository
import `in`.binkgo.atria.ledger.LedgerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything the contacts tab is showing, including the contact it has open.
 *
 * The open contact, its ledger and the edit draft live in the same object
 * rather than in three flows because they are one screen's worth of state:
 * saving an edit has to close the sheet, refresh the list and drop the draft in
 * a single emission, and three flows would let the UI recompose halfway through
 * that — an edit sheet over a stale list, for a fraction of a frame.
 */
data class ContactsUiState(
    val loading: Boolean = false,
    val query: String = "",
    val contacts: List<ContactSummary> = emptyList(),
    val nextCursor: String? = null,
    val loadedOnce: Boolean = false,
    val error: String? = null,
    val open: ContactDetail? = null,
    val openLoading: Boolean = false,
    val ledger: LedgerView? = null,
    val editing: ContactInput? = null,
    val editingId: String? = null,
    val saving: Boolean = false,
    val message: String? = null,
    val syncPermissionNeeded: Boolean = false,
) {
    /**
     * True only when the server actually answered with nothing.
     *
     * [error] is checked here on purpose: an unreachable server must never be
     * allowed to render as "you have no contacts". That reading is the worst
     * failure this screen has — it tells someone their address book is gone.
     */
    val isEmpty: Boolean
        get() = loadedOnce && error == null && contacts.isEmpty()

    val isSearching: Boolean
        get() = query.isNotBlank()
}

/**
 * The phone's own local date as `yyyy-MM-dd`.
 *
 * Shared with the Today tab. Hand-formatted rather than `java.time.LocalDate`
 * because minSdk is 24 without core library desugaring, exactly as
 * `ui/DaySections.kt` explains for the ISO parser.
 */
internal fun localIsoDate(): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

/**
 * The contacts list, one open contact, and that contact's udhar.
 *
 * Every repository call in here answers null when it fails, and every one of
 * those nulls is turned into text. Nothing is allowed to fall through to an
 * unchanged state: a silent no-op after a tap is indistinguishable from a
 * broken button.
 */
class ContactsViewModel(application: Application) : AndroidViewModel(application) {
    private val api = AppGraph.api(application)
    private val contacts = ContactsRepository(api)
    private val ledger = LedgerRepository(api)

    private val _state = MutableStateFlow(ContactsUiState())
    val state: StateFlow<ContactsUiState> = _state.asStateFlow()

    /**
     * The in-flight debounce, held so a fifth keystroke can cancel the search
     * the fourth one was about to fire.
     */
    private var searchJob: Job? = null

    fun refresh() {
        val query = _state.value.query
        _state.update { it.copy(loading = true, error = null) }

        viewModelScope.launch {
            val page = contacts.list(query = query.takeIf { q -> q.isNotBlank() })
            _state.update {
                // The query may have moved on while this was in flight; a stale
                // page would overwrite the results of a newer search.
                if (it.query != query) return@update it

                if (page == null) {
                    it.copy(
                        loading = false,
                        loadedOnce = true,
                        error = "Couldn't reach Atria",
                    )
                } else {
                    it.copy(
                        contacts = page.contacts,
                        nextCursor = page.nextCursor,
                        loading = false,
                        loadedOnce = true,
                        error = null,
                    )
                }
            }
        }
    }

    /**
     * Debounced in the view model rather than in the text field.
     *
     * The field has to stay perfectly responsive — it renders straight from
     * [ContactsUiState.query] — so the delay sits between the keystroke and the
     * request, not between the keystroke and the caret.
     */
    fun search(q: String) {
        searchJob?.cancel()
        _state.update { it.copy(query = q) }
        searchJob =
            viewModelScope.launch {
                delay(300)
                refresh()
            }
    }

    /**
     * Fetches the next page, and doubles as the retry after a failure.
     *
     * With no cursor and no results there is nothing to page towards, so the
     * only sensible reading of "load more" is "try that first page again" —
     * which is what the error state's button wants.
     */
    fun loadMore() {
        val current = _state.value
        if (current.loading) return

        val cursor = current.nextCursor
        if (cursor == null) {
            if (current.contacts.isEmpty()) refresh()
            return
        }

        val query = current.query
        _state.update { it.copy(loading = true) }

        viewModelScope.launch {
            val page = contacts.list(query = query.takeIf { q -> q.isNotBlank() }, cursor = cursor)
            _state.update {
                if (it.query != query) return@update it

                if (page == null) {
                    // The pages already on screen stay: losing them because the
                    // seventh page failed would be a far worse answer than a
                    // list that simply stops.
                    it.copy(loading = false, message = "Couldn't reach Atria")
                } else {
                    it.copy(
                        contacts = it.contacts + page.contacts,
                        nextCursor = page.nextCursor,
                        loading = false,
                    )
                }
            }
        }
    }

    /** Opens a contact and its udhar together, so the sheet never half-fills. */
    fun open(id: String) {
        _state.update { it.copy(openLoading = true, ledger = null) }

        viewModelScope.launch {
            val detail = contacts.detail(id)
            if (detail == null) {
                _state.update {
                    it.copy(openLoading = false, message = "Couldn't reach Atria")
                }
                return@launch
            }

            _state.update { it.copy(open = detail, openLoading = false) }
            loadLedger(id)
        }
    }

    private suspend fun loadLedger(contactId: String) {
        val view = ledger.forContact(contactId)
        _state.update {
            // Only apply it if this is still the contact on screen.
            if (it.open?.id != contactId) it
            else if (view == null) it.copy(message = "Couldn't load the udhar")
            else it.copy(ledger = view)
        }
    }

    fun close() = _state.update { it.copy(open = null, ledger = null) }

    /** A blank draft with no id behind it — [save] reads that as "create". */
    fun startCreate() = _state.update { it.copy(editing = ContactInput(), editingId = null) }

    fun startEdit() {
        val open = _state.value.open ?: return
        _state.update { it.copy(editing = open.toInput(), editingId = open.id) }
    }

    fun cancelEdit() = _state.update { it.copy(editing = null, editingId = null) }

    fun updateDraft(draft: ContactInput) = _state.update { it.copy(editing = draft) }

    fun save() {
        val current = _state.value
        val draft = current.editing ?: return
        if (current.saving) return

        _state.update { it.copy(saving = true) }

        viewModelScope.launch {
            val id = current.editingId
            val saved = if (id == null) contacts.create(draft) else contacts.update(id, draft)

            if (saved == null) {
                // The draft is deliberately kept. Throwing away a form someone
                // just typed because the network blinked is unforgivable.
                _state.update { it.copy(saving = false, message = "Couldn't reach Atria") }
                return@launch
            }

            _state.update {
                it.copy(
                    saving = false,
                    editing = null,
                    editingId = null,
                    open = saved,
                    message = if (id == null) "Contact added" else "Saved",
                )
            }
            refresh()
            loadLedger(saved.id)
        }
    }

    fun deleteOpen() {
        val id = _state.value.open?.id ?: return
        _state.update { it.copy(saving = true) }

        viewModelScope.launch {
            val ok = contacts.delete(id)
            _state.update {
                if (ok) {
                    it.copy(saving = false, open = null, ledger = null, message = "Contact deleted")
                } else {
                    it.copy(saving = false, message = "Couldn't delete that contact")
                }
            }
            if (ok) refresh()
        }
    }

    fun addLedgerEntry(direction: String, amountMinor: Long, occurredOn: String, note: String?) {
        val id = _state.value.open?.id ?: return
        if (amountMinor <= 0) return

        viewModelScope.launch {
            val ok = ledger.add(id, direction, amountMinor, occurredOn, note?.trim()?.ifBlank { null })
            if (!ok) {
                _state.update { it.copy(message = "Couldn't save that entry") }
                return@launch
            }
            loadLedger(id)
        }
    }

    /**
     * Posts the single entry that brings the balance to zero.
     *
     * Modelled as one more entry rather than as a wipe, because the history is
     * the point: "we settled up on the 4th" is a fact worth keeping, and a
     * ledger that can be emptied is a ledger nobody trusts.
     */
    fun settleUp() {
        val balance = _state.value.ledger?.balanceMinor ?: return
        if (balance == 0L) return

        val direction = if (balance > 0) "borrowed" else "lent"
        addLedgerEntry(
            direction = direction,
            amountMinor = if (balance > 0) balance else -balance,
            occurredOn = localIsoDate(),
            note = "Settled up",
        )
    }

    fun deleteLedgerEntry(id: String) {
        val contactId = _state.value.open?.id ?: return

        viewModelScope.launch {
            val ok = ledger.delete(id)
            if (!ok) {
                _state.update { it.copy(message = "Couldn't delete that entry") }
                return@launch
            }
            loadLedger(contactId)
        }
    }

    fun messageShown() = _state.update { it.copy(message = null, syncPermissionNeeded = false) }

    /**
     * Asks the sync worker to run now.
     *
     * The permission is only reported, never requested: asking for it is an
     * Activity's job, and a view model that could launch a dialog would make
     * the request survive into places it has no business appearing.
     */
    fun syncNow() {
        val context = getApplication<Application>()
        if (!DeviceContacts.granted(context)) {
            _state.update { it.copy(syncPermissionNeeded = true) }
            return
        }

        ContactSyncScheduler.syncNow(context, force = true)
        _state.update { it.copy(message = "Syncing this phone's contacts…") }
    }

    /**
     * Copies in one contact the user picked from the system picker.
     *
     * Deliberately not a shortcut into the full sync: the picker grants access
     * to just this contact, so this path works with no `READ_CONTACTS`
     * permission at all — which is the whole point of offering it beside
     * "sync everything".
     *
     * It opens the editor rather than saving straight away. An import is a
     * good moment to fix the spelling of a name or drop a work number, and a
     * silent save would leave the user hunting for what just landed.
     */
    fun importFromDevice(contactUri: Uri) {
        viewModelScope.launch {
            val context = getApplication<Application>()
            val deviceId = DeviceIdStore.get(context)
            val device = DeviceContacts.readOne(context, contactUri, deviceId)

            if (device == null) {
                _state.update { it.copy(message = "Couldn't read that contact.") }
                return@launch
            }

            _state.update {
                it.copy(
                    editingId = null,
                    editing =
                        ContactInput(
                            displayName = device.displayName,
                            prefix = device.prefix,
                            givenName = device.givenName,
                            middleName = device.middleName,
                            familyName = device.familyName,
                            suffix = device.suffix,
                            nickname = device.nickname,
                            organization = device.organization,
                            jobTitle = device.jobTitle,
                            department = device.department,
                            birthday = device.birthday,
                            anniversary = device.anniversary,
                            notes = device.notes,
                            fields =
                                device.fields.map { field ->
                                    ContactFieldDto(
                                        kind = field.kind,
                                        label = field.label,
                                        value = field.value,
                                        valueDate = field.valueDate?.toWire(),
                                    )
                                },
                        ),
                )
            }
        }
    }
}

/**
 * The server's view of a contact, turned back into something editable.
 *
 * `phone`/`email` are dropped rather than carried across: they are summaries
 * the server derives from [ContactDetail.fields], and sending them back as
 * fields would duplicate every number on the first save.
 */
private fun ContactDetail.toInput(): ContactInput =
    ContactInput(
        displayName = displayName,
        prefix = prefix,
        givenName = givenName,
        middleName = middleName,
        familyName = familyName,
        suffix = suffix,
        nickname = nickname,
        organization = organization,
        jobTitle = jobTitle,
        department = department,
        birthday = PartialDate.of(birthday, birthdayHasYear),
        anniversary = PartialDate.of(anniversary, anniversaryHasYear),
        notes = notes,
        starred = starred,
        fields = fields,
    )
