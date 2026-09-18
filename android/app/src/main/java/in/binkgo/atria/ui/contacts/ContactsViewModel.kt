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
    /**
     * True only for a whole-list reload, never for paging.
     *
     * Separate from [loading] because the pull-to-refresh indicator lives at
     * the top of the list: driving it from [loading] would spin it every time
     * the user scrolled to the bottom and fetched another page, which is a
     * spinner at the opposite end of the screen from the thing it describes.
     */
    val refreshing: Boolean = false,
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
     * A picture that has been chosen but not yet framed.
     *
     * Non-null exactly while the crop screen is up. Kept here rather than in
     * the Activity so that the half-finished choice survives a rotation — a
     * picker, a crop and an upload is a long enough errand that losing it to a
     * turned phone would be its own small betrayal.
     */
    val pendingPhoto: Uri? = null,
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
    /** How many contacts match the current query, server-counted. Null until the first page answers. */
    val total: Int? = null,
    /** Ids the user has ticked. Selection mode is exactly "this is non-empty". */
    val selected: Set<String> = emptySet(),
) {
    val selectionMode: Boolean
        get() = selected.isNotEmpty()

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
 * How many contacts' details are worth remembering at once.
 *
 * Enough to cover the handful someone moves between while comparing two
 * numbers or settling up, and small enough that the cache cannot quietly
 * become a copy of the whole address book held in the view model.
 */
private const val DETAIL_CACHE_ENTRIES = 32

/**
 * A least-recently-used map bounded to [DETAIL_CACHE_ENTRIES].
 *
 * `accessOrder = true` is the part that matters: it makes a *read* count as
 * use, so the contact someone keeps reopening is the last one evicted rather
 * than the first, which is the opposite of what insertion order would do.
 */
private fun <T> lruCache(): MutableMap<String, T> =
    object : LinkedHashMap<String, T>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, T>): Boolean =
            size > DETAIL_CACHE_ENTRIES
    }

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

    /**
     * The last answer for each contact opened this session.
     *
     * Opening a contact used to mean a blank sheet and a spinner every single
     * time, including when the very same contact had been closed a second
     * earlier — the detail was fetched fresh on every open and never kept.
     * These two maps let the sheet paint immediately from what was true last
     * time while the refetch confirms it, which is the difference between a
     * screen that feels instant and one that feels like a web page.
     *
     * Held in the view model rather than on disk on purpose. A stale contact
     * that survives a restart is a wrong phone number someone might dial; one
     * that survives a single session is a screen that was already on screen.
     *
     * An access-ordered [LinkedHashMap] capped at [DETAIL_CACHE_ENTRIES],
     * because an address book has no natural size and this must not become a
     * leak that grows with every row the user is curious about.
     */
    private val detailCache = lruCache<ContactDetail>()

    private val ledgerCache = lruCache<LedgerView>()

    /** Records a fresh answer, so the next open of this contact is instant. */
    private fun remember(id: String, detail: ContactDetail) {
        detailCache[id] = detail
    }

    /**
     * Drops everything remembered about one contact.
     *
     * Called after any write rather than trying to patch the cached copy to
     * match: the server does its own normalising on save, so a locally-edited
     * copy is a guess at what was stored, and a guess is exactly what a cache
     * must never serve.
     */
    private fun forget(id: String) {
        detailCache.remove(id)
        ledgerCache.remove(id)
    }

    fun refresh() {
        val query = _state.value.query
        _state.update { it.copy(loading = true, refreshing = true, error = null) }

        viewModelScope.launch {
            val page = contacts.list(query = query.takeIf { q -> q.isNotBlank() })
            _state.update {
                // The query may have moved on while this was in flight; a stale
                // page would overwrite the results of a newer search. The
                // indicator is still released, or it would spin until whatever
                // search replaced this one happened to finish.
                if (it.query != query) return@update it.copy(refreshing = false)

                if (page == null) {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        loadedOnce = true,
                        error = "Couldn't reach Atria",
                    )
                } else {
                    it.copy(
                        contacts = page.contacts,
                        nextCursor = page.nextCursor,
                        // A fresh first page always answers with a count; keeping
                        // it rather than overwriting with null protects against a
                        // race where this update lands after a later page's.
                        total = page.total ?: it.total,
                        selected = emptySet(),
                        loading = false,
                        refreshing = false,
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
        val cached = detailCache[id]

        if (cached != null) {
            // Straight onto the screen, then confirmed below. Showing a spinner
            // over an answer already in hand would be pretending not to know
            // something, and the refetch almost always agrees with it.
            _state.update {
                it.copy(
                    open = cached,
                    ledger = ledgerCache[id],
                    openLoading = false,
                    openingId = null,
                )
            }
        } else {
            if (_state.value.openingId == id) return
            _state.update { it.copy(openLoading = true, openingId = id, ledger = null) }
        }

        viewModelScope.launch {
            val detail = contacts.detail(id)

            if (detail != null) {
                remember(id, detail)
                _state.update {
                    // The user may have closed the sheet or opened someone else
                    // while this was in flight; applying it then would swap one
                    // person's details in under another's name.
                    if (it.open?.id != id && it.openingId != id) it
                    else it.copy(open = detail, openLoading = false, openingId = null)
                }
            } else if (cached == null) {
                _state.update {
                    it.copy(openLoading = false, openingId = null, message = "Couldn't reach Atria")
                }
                return@launch
            }
            // Falling through with a null answer but a cached copy is
            // deliberate: the sheet is already showing something true as of a
            // moment ago, and replacing it with an error would be a downgrade.

            loadLedger(id)
        }
    }

    private suspend fun loadLedger(contactId: String) {
        val view = ledger.forContact(contactId)
        if (view != null) ledgerCache[contactId] = view

        _state.update {
            // Only apply it if this is still the contact on screen.
            if (it.open?.id != contactId) it
            else if (view != null) it.copy(ledger = view)
            // Silent when a cached copy is already showing: "couldn't load the
            // udhar" over a balance the user can see reads as though the
            // number on screen is wrong, when it is merely a minute old.
            else if (it.ledger != null) it
            else it.copy(message = "Couldn't load the udhar")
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

            // The server normalises on save, so `saved` is what is actually
            // stored rather than what was typed — which is exactly what the
            // cache is allowed to hold.
            remember(saved.id, saved)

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

    // --- Batch selection --------------------------------------------------

    fun toggleSelection(id: String) {
        _state.update {
            val next = if (id in it.selected) it.selected - id else it.selected + id
            it.copy(selected = next)
        }
    }

    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    /**
     * Deletes every ticked contact.
     *
     * One request per id rather than a batch endpoint — an address book is not
     * uploaded a thousand rows at once, and a selection someone actually makes
     * by hand is small enough that a loop is the whole implementation on both
     * ends. Contacts that failed to delete stay ticked and on the list: a row
     * this screen already showed as gone but the server still has would be a
     * worse lie than a selection that did not fully clear.
     */
    fun deleteSelected() {
        val ids = _state.value.selected
        if (ids.isEmpty() || _state.value.saving) return

        _state.update { it.copy(saving = true) }

        viewModelScope.launch {
            val removed = ids.filter { id -> contacts.delete(id) }.toSet()
            removed.forEach(::forget)

            _state.update {
                it.copy(
                    saving = false,
                    contacts = it.contacts.filterNot { c -> c.id in removed },
                    selected = it.selected - removed,
                    message =
                        if (removed.size == ids.size) {
                            if (removed.size == 1) "Contact deleted" else "${removed.size} contacts deleted"
                        } else {
                            "Deleted ${removed.size} of ${ids.size} — the rest couldn't reach Atria"
                        },
                )
            }
        }
    }

    fun deleteOpen() {
        val id = _state.value.open?.id ?: return
        _state.update { it.copy(saving = true) }

        viewModelScope.launch {
            val ok = contacts.delete(id)
            if (ok) forget(id)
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

            // Dropped before the refetch, not after: if the refetch fails, the
            // remembered balance is the one from before this entry, and serving
            // it on the next open would show money that has already moved.
            ledgerCache.remove(id)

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
            ledgerCache.remove(contactId)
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
    /**
     * Holds a just-picked image while the user decides which square of it to
     * keep. Nothing is uploaded until [setPhoto].
     */
    fun beginPhoto(uri: Uri) = _state.update { it.copy(pendingPhoto = uri) }

    fun cancelPhoto() = _state.update { it.copy(pendingPhoto = null) }

    fun setPhoto(crop: CropRect) {
        val uri = _state.value.pendingPhoto ?: return
        val id = _state.value.open?.id ?: return
        if (_state.value.photoSaving) return

        // Dismissed on submit rather than on success. The crop screen's job is
        // finished either way, and leaving it up over a failed upload would put
        // the error message behind a full-screen picture of the cause.
        _state.update { it.copy(photoSaving = true, pendingPhoto = null) }

        viewModelScope.launch {
            val prepared = withContext(Dispatchers.IO) { encodeVariants(uri, crop) }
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
        // Whether or not the refetch answered, the remembered copy is now
        // describing a picture that no longer exists. Replace it if there is
        // something better, drop it if there is not — anything else would let
        // the next open serve a `hasPhoto` that was true before the delete.
        if (detail != null) remember(id, detail) else forget(id)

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
     *
     * [force] is "Resync everything" — see `ContactSyncWorker`. Either way the
     * message below is what gives the tap a visible result: enqueueing a
     * background worker on its own leaves the button looking like it did
     * nothing until the sync finishes minutes later.
     */
    fun syncNow(force: Boolean) {
        val context = getApplication<Application>()
        if (!DeviceContacts.granted(context)) {
            _state.update { it.copy(syncPermissionNeeded = true) }
            return
        }

        // A sync rewrites contacts in the background, out of this view model's
        // sight, so everything remembered here is now a guess. Cleared rather
        // than refetched: the worker decides when it is finished, and the next
        // open will read whatever it left behind.
        detailCache.clear()
        ledgerCache.clear()

        ContactSyncScheduler.syncNow(context, force = force)
        _state.update {
            it.copy(
                message =
                    if (force) "Resyncing everything…" else "Syncing this phone's contacts…"
            )
        }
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
    private fun encodeVariants(uri: Uri, crop: CropRect?): Pair<EncodedImage, EncodedImage>? {
        // Decoded larger than the target when only part of the picture is being
        // kept, because the 1600px budget applies to the *crop*, not to the
        // photograph it came from: decoding to 1600 first and then taking a
        // quarter of it would upload a 400px original. Capped all the same —
        // the point of the bounds pass is to not decode a 12 MP frame at full
        // size, and an aggressive crop must not undo that.
        val decodeEdge =
            if (crop == null) {
                ORIGINAL_EDGE_PX
            } else {
                (ORIGINAL_EDGE_PX / crop.longestFraction.coerceAtLeast(MIN_CROP_FRACTION))
                    .toInt()
                    .coerceIn(ORIGINAL_EDGE_PX, MAX_DECODE_EDGE_PX)
            }

        val decoded = decodeScaled(uri, decodeEdge) ?: return null
        val cropped = if (crop == null) decoded else applyCrop(decoded, crop)
        if (cropped !== decoded) decoded.recycle()

        val full = scaleToEdge(cropped, ORIGINAL_EDGE_PX)
        if (full !== cropped) cropped.recycle()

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

    /**
     * Cuts out the square the user framed.
     *
     * Every edge is clamped against the bitmap it is actually being applied to
     * rather than trusted from the crop screen, because the two are different
     * sizes by design — the rect was chosen against whatever Coil displayed and
     * is applied against whatever the decoder chose to give us. A rounding
     * error of one pixel in that translation is an `IllegalArgumentException`
     * out of `createBitmap`, which would surface as "couldn't use that picture"
     * for a picture that is perfectly fine.
     */
    private fun applyCrop(source: Bitmap, crop: CropRect): Bitmap {
        val x = (crop.left * source.width).toInt().coerceIn(0, source.width - 1)
        val y = (crop.top * source.height).toInt().coerceIn(0, source.height - 1)
        val width = (crop.width * source.width).toInt().coerceIn(1, source.width - x)
        val height = (crop.height * source.height).toInt().coerceIn(1, source.height - y)

        // Nothing to do when the frame already holds the whole picture; the
        // copy would be a few megabytes spent to produce the same image.
        if (x == 0 && y == 0 && width == source.width && height == source.height) return source

        return runCatching { Bitmap.createBitmap(source, x, y, width, height) }.getOrDefault(source)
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

        /**
         * The smallest fraction of a picture a crop is allowed to ask us to
         * decode for. Without a floor, a crop of one twentieth of a frame would
         * ask for a 32000px decode and be killed for it; with one, a very tight
         * crop is merely a slightly soft one.
         */
        const val MIN_CROP_FRACTION = 0.25f

        /**
         * The largest edge worth decoding, whatever the crop asks for.
         *
         * 3200px is four times the pixels of the 1600px original — enough that a
         * quarter-frame crop still lands on its full budget — and roughly 40 MB
         * as a bitmap, which is the most that can be asked of a mid-range phone
         * without inviting the killer that [decodeScaled] exists to avoid.
         */
        const val MAX_DECODE_EDGE_PX = 3200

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
