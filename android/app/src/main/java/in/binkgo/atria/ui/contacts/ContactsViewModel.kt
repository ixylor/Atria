package `in`.binkgo.atria.ui.contacts

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import `in`.binkgo.atria.ledger.LedgerEntry
import `in`.binkgo.atria.ledger.LedgerRepository
import `in`.binkgo.atria.ledger.LedgerView
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    /**
     * Which row is being opened, so the list can say so.
     *
     * Separate from [openLoading] because the list needs to mark one row while
     * the sheet needs only to know that something is loading. Without it a tap
     * looked like nothing happened and people tapped again.
     */
    val openingId: String? = null,
    val ledger: LedgerView? = null,
    val editing: ContactInput? = null,
    val editingId: String? = null,
    val saving: Boolean = false,
    /** An udhar entry is being written. Holds the form open and the button busy. */
    val ledgerSaving: Boolean = false,
    val photoSaving: Boolean = false,
    /**
     * Bumped whenever this contact's picture changes.
     *
     * The photo URL is derived from the contact id, so it does not change when
     * the image behind it does — and Coil would go on serving the old bitmap
     * from its cache indefinitely. Appending this as `?v=` makes a new picture
     * a new URL, which is the only thing a cache reliably respects.
     */
    val photoVersion: Int = 0,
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
    /**
     * Opens one contact.
     *
     * The repeat-tap guard is not defensive tidiness: this is a network read
     * behind a list row, and before the row showed any sign of working people
     * tapped it three or four times, which fired three or four fetches and then
     * raced them into the same slot.
     */
    fun open(id: String) {
        if (_state.value.openingId == id) return

        _state.update { it.copy(openLoading = true, openingId = id, ledger = null) }

        viewModelScope.launch {
            val detail = contacts.detail(id)
            if (detail == null) {
                _state.update {
                    it.copy(openLoading = false, openingId = null, message = "Couldn't reach Atria")
                }
                return@launch
            }

            _state.update { it.copy(open = detail, openLoading = false, openingId = null) }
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
        if (_state.value.ledgerSaving) return

        val cleanNote = note?.trim()?.ifBlank { null }
        _state.update { it.copy(ledgerSaving = true) }

        viewModelScope.launch {
            val ok = ledger.add(id, direction, amountMinor, occurredOn, cleanNote)
            if (!ok) {
                _state.update { it.copy(ledgerSaving = false, message = "Couldn't save that entry") }
                return@launch
            }

            appendOptimistically(id, direction, amountMinor, occurredOn, cleanNote)
            loadLedger(id)
        }
    }

    /**
     * Shows the entry before the refetch that confirms it.
     *
     * This is not a guess about whether the write will succeed — it runs only
     * after the server has already accepted the entry, so the fact is settled
     * and only the exact row is unknown. [loadLedger] runs immediately after and
     * replaces this row with the server's own, which corrects the id, the
     * created-at stamp and the position the ordering actually puts it in. The
     * only thing this buys is that the entry is on screen in the frame after the
     * save rather than a round trip later — and the only thing it costs is that
     * a delete tapped inside that window would fail against the placeholder id,
     * which is why the id is stamped as one rather than left to look real.
     */
    private fun appendOptimistically(
        contactId: String,
        direction: String,
        amountMinor: Long,
        occurredOn: String,
        note: String?,
    ) {
        _state.update {
            val view = it.ledger
            if (it.open?.id != contactId || view == null) return@update it.copy(ledgerSaving = false)

            val pending =
                LedgerEntry(
                    id = "pending-${System.nanoTime()}",
                    direction = direction,
                    amountMinor = amountMinor,
                    currency = view.currency,
                    occurredOn = occurredOn,
                    note = note,
                    createdAt = occurredOn,
                )

            it.copy(
                ledgerSaving = false,
                ledger =
                    view.copy(
                        entries = listOf(pending) + view.entries,
                        // Positive means they owe you, so lending adds and
                        // borrowing subtracts — the same arithmetic the server
                        // is doing to the number this row replaces.
                        balanceMinor =
                            view.balanceMinor +
                                if (direction == "lent") amountMinor else -amountMinor,
                    ),
            )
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

    /**
     * Puts a picture from the gallery on the open contact.
     *
     * Two variants go up, not one, because the list and the detail header want
     * completely different bytes: forty rows pulling a 1600px original each is
     * a scroll that stutters on mobile data, and a 256px thumbnail blown up to
     * 96dp is visibly soft. Sending both from here — where the bitmap is
     * already decoded — costs one extra encode and saves the server from ever
     * doing image work on a request.
     *
     * The [Uri] is whatever the Activity's picker handed back; this never opens
     * a picker itself, for the same reason nothing in this app starts an Intent
     * from outside an Activity.
     */
    fun setPhoto(uri: Uri) {
        val id = _state.value.open?.id ?: return
        if (_state.value.photoSaving) return

        _state.update { it.copy(photoSaving = true) }

        viewModelScope.launch {
            val prepared = withContext(Dispatchers.IO) { encodeVariants(uri) }
            if (prepared == null) {
                _state.update {
                    it.copy(
                        photoSaving = false,
                        message = "Couldn't use that picture — try a JPEG or PNG photo",
                    )
                }
                return@launch
            }

            val (original, preview) = prepared
            val ok =
                contacts.uploadPhoto(
                    id = id,
                    bytes = original.bytes,
                    width = original.width,
                    height = original.height,
                    mimeType = "image/jpeg",
                    variant = "original",
                    source = "manual",
                ) &&
                    contacts.uploadPhoto(
                        id = id,
                        bytes = preview.bytes,
                        width = preview.width,
                        height = preview.height,
                        mimeType = "image/jpeg",
                        variant = "preview",
                        source = "manual",
                    )

            if (!ok) {
                _state.update { it.copy(photoSaving = false, message = "Couldn't save that photo") }
                return@launch
            }

            finishPhotoChange(id, "Photo updated")
        }
    }

    fun removePhoto() {
        val id = _state.value.open?.id ?: return
        if (_state.value.photoSaving) return

        _state.update { it.copy(photoSaving = true) }

        viewModelScope.launch {
            if (!contacts.deletePhoto(id)) {
                _state.update {
                    it.copy(photoSaving = false, message = "Couldn't remove that photo")
                }
                return@launch
            }

            finishPhotoChange(id, "Photo removed")
        }
    }

    /**
     * Re-reads the contact and moves the cache-busting version on together.
     *
     * The refetch is what makes `hasPhoto` right — the flag decides whether the
     * avatar asks for an image at all, and a stale `false` would leave a picture
     * that was just uploaded invisible until the next open. The version bump is
     * what makes the *bytes* right, because the URL behind that flag never
     * changes on its own.
     */
    private suspend fun finishPhotoChange(id: String, message: String) {
        val detail = contacts.detail(id)
        _state.update {
            if (it.open?.id != id) {
                it.copy(photoSaving = false)
            } else {
                it.copy(
                    photoSaving = false,
                    open = detail ?: it.open,
                    photoVersion = it.photoVersion + 1,
                    message = message,
                )
            }
        }
        // The list carries its own avatars off the same flag, so it has to hear
        // about this too.
        refresh()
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

    /**
     * Turns one picked image into the two JPEGs the server will accept.
     *
     * Answers null for anything that cannot be made to fit, rather than
     * uploading something the server will reject: the size limits are the
     * server's (4 MiB original, 100 KB preview) and finding out about them from
     * a failed POST would cost a round trip to say what is knowable here.
     *
     * Everything below runs on [Dispatchers.IO] — see [setPhoto], which is the
     * only caller.
     */
    private fun encodeVariants(uri: Uri): Pair<EncodedImage, EncodedImage>? {
        val full = decodeScaled(uri, ORIGINAL_EDGE_PX) ?: return null

        val original = encodeUnder(full, quality = 90, maxBytes = ORIGINAL_MAX_BYTES)
        if (original == null) {
            full.recycle()
            return null
        }

        val small = scaleToEdge(full, PREVIEW_EDGE_PX)
        val preview = encodeUnder(small, quality = 80, maxBytes = PREVIEW_MAX_BYTES)

        if (small !== full) small.recycle()
        full.recycle()

        return if (preview == null) null else original to preview
    }

    /**
     * Decodes at a sane size instead of at the camera's.
     *
     * The bounds pass is not an optimisation: a 12 MP photo is roughly 48 MB as
     * an `ARGB_8888` bitmap, which is more than a mid-range phone will hand a
     * single app, so decoding one at full size to immediately shrink it is a
     * reliable way to be killed rather than a slow one.
     */
    private fun decodeScaled(uri: Uri, maxEdge: Int): Bitmap? {
        val resolver = getApplication<Application>().contentResolver

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
            .getOrNull()
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        if (longEdge <= 0) return null

        // inSampleSize only halves, so it is used to land just *above* the
        // target and the exact size comes from the scale below — sampling
        // straight past it would throw away detail the 1600px original keeps.
        var sample = 1
        while (longEdge / (sample * 2) >= maxEdge) sample *= 2

        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded =
            runCatching {
                    resolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    }
                }
                .getOrNull() ?: return null

        val scaled = scaleToEdge(decoded, maxEdge)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    /** Returns the bitmap untouched when it is already small enough — no copy, no cost. */
    private fun scaleToEdge(source: Bitmap, maxEdge: Int): Bitmap {
        val longEdge = maxOf(source.width, source.height)
        if (longEdge <= maxEdge) return source

        val ratio = maxEdge.toFloat() / longEdge
        val width = (source.width * ratio).toInt().coerceAtLeast(1)
        val height = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, width, height, true)
    }

    /**
     * Compresses down to a byte budget, dropping quality until it fits.
     *
     * JPEG size is a function of the picture as much as of the quality — a busy
     * photo of foliage can be several times the size of a portrait at the same
     * setting — so a fixed quality cannot promise a fixed ceiling and the only
     * honest way to guarantee the limit is to look at what came out.
     */
    private fun encodeUnder(bitmap: Bitmap, quality: Int, maxBytes: Int): EncodedImage? {
        var attempt = quality
        while (attempt >= MIN_JPEG_QUALITY) {
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, attempt, out)) return null

            val bytes = out.toByteArray()
            if (bytes.size <= maxBytes) {
                return EncodedImage(bytes, bitmap.width, bitmap.height)
            }
            attempt -= 10
        }
        return null
    }

    private companion object {
        const val ORIGINAL_EDGE_PX = 1600
        const val PREVIEW_EDGE_PX = 256

        /** The server's own limits, minus a little headroom for the multipart framing. */
        const val ORIGINAL_MAX_BYTES = 4 * 1024 * 1024 - 32 * 1024
        const val PREVIEW_MAX_BYTES = 100 * 1024 - 2 * 1024

        /** Below this a face stops looking like a photograph and starts looking like a fax. */
        const val MIN_JPEG_QUALITY = 40
    }
}

/** JPEG bytes with the dimensions the upload has to declare alongside them. */
private class EncodedImage(val bytes: ByteArray, val width: Int, val height: Int)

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
