package `in`.binkgo.atria.ui.gallery

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.backup.ActiveUpload
import `in`.binkgo.atria.backup.AutoBackupSettings
import `in`.binkgo.atria.backup.AutoBackupStore
import `in`.binkgo.atria.backup.AutoBackupWorker
import `in`.binkgo.atria.backup.BackupIndex
import `in`.binkgo.atria.backup.BackupScheduler
import `in`.binkgo.atria.backup.QueueEntry
import `in`.binkgo.atria.backup.QueueStatus
import `in`.binkgo.atria.drive.ManifestRepository
import `in`.binkgo.atria.media.Album
import `in`.binkgo.atria.media.LocalMedia
import `in`.binkgo.atria.media.MediaPermissions
import `in`.binkgo.atria.media.MediaStoreRepository
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What one tile is doing right now. */
sealed interface TileState {
    data object NotBackedUp : TileState

    data object BackedUp : TileState

    /** [progress] is 0f..1f. */
    data class Uploading(val progress: Float) : TileState

    data class Failed(val code: String) : TileState
}

data class GalleryState(
    val permissionGranted: Boolean = false,
    val permissionAsked: Boolean = false,
    /** The user granted only a hand-picked selection, so this list is short by design. */
    val partialAccess: Boolean = false,
    val media: List<LocalMedia> = emptyList(),
    val loading: Boolean = false,
    val hasMore: Boolean = true,
    /** Null until the manifest has been read; the grid shows no badges before then. */
    val index: BackupIndex? = null,
    /** Projected from the durable queue — see [tilesFrom]. Never mutated directly. */
    val tiles: Map<Long, TileState> = emptyMap(),
    val queued: Int = 0,
    /** Ids the user has picked. Non-empty means the grid is in selection mode. */
    val selected: Set<Long> = emptySet(),
    /** The item open in the single-item viewer, if any. */
    val viewing: LocalMedia? = null,
    /** Every on-device folder, for the albums tab. Empty until first read. */
    val albums: List<Album> = emptyList(),
    val albumsLoading: Boolean = false,
    /**
     * The folder the grid is restricted to, or null for the whole roll.
     *
     * An album is a filter on the one grid rather than a screen of its own.
     * That is what lets selection, the viewer, day sections and the backup
     * queue keep working inside an album without a second copy of any of them.
     */
    val albumFilter: Album? = null,
    /** What auto backup has been told to do. Defaults to off. */
    val autoBackup: AutoBackupSettings = AutoBackupSettings.Default,
) {
    val selectionMode: Boolean
        get() = selected.isNotEmpty()

    /**
     * Everything not yet finished: waiting and in flight together.
     *
     * The single tally every badge and warning reads. It is not a sum of two
     * counts because there are not two disjoint counts to add - [tilesFrom]
     * projects Queued and Uploading onto the same [TileState.Uploading], so
     * adding [queued] on top charged every waiting item twice and a five-photo
     * selection showed a badge of ten.
     */
    val outstandingCount: Int
        get() = tiles.values.count { it is TileState.Uploading }

    val failedCount: Int
        get() = tiles.values.count { it is TileState.Failed }

    val doneThisSessionCount: Int
        get() = tiles.values.count { it is TileState.BackedUp }

    /** Progress of whatever is currently going up, for the tab badge. */
    val activeProgress: Float?
        get() = tiles.values.filterIsInstance<TileState.Uploading>().firstOrNull()?.progress

    fun stateOf(media: LocalMedia): TileState =
        tiles[media.id]
            ?: if (index?.isBackedUp(media) == true) TileState.BackedUp else TileState.NotBackedUp
}

/**
 * Projects the durable queue onto what a tile draws.
 *
 * A top-level function rather than a method so it can be tested without an
 * `Application`. `Queued` deliberately maps to `Uploading(0f)` rather than
 * getting a state of its own: adding a fifth [TileState] would break the
 * exhaustive `when` blocks in three screens to say something the user cannot
 * act on differently anyway.
 *
 * The live fraction belongs only to the item actually in flight. Reading
 * [active] without checking the id would paint one photo's progress onto
 * another the moment the queue moved on.
 */
fun tilesFrom(entries: List<QueueEntry>, active: ActiveUpload?): Map<Long, TileState> =
    entries.associate { entry ->
        entry.mediaId to
            when (entry.status) {
                QueueStatus.Queued -> TileState.Uploading(0f)
                QueueStatus.Uploading ->
                    TileState.Uploading(
                        if (active?.mediaId == entry.mediaId) active.fraction else 0f
                    )
                QueueStatus.Done -> TileState.BackedUp
                QueueStatus.Failed -> TileState.Failed(entry.failureCode ?: "unknown")
            }
    }

/**
 * Drives the gallery: pages the camera roll, decides which items are already
 * backed up, and reports on the backup queue.
 *
 * It no longer *runs* the queue. That work belongs to `BackupWorker`, which
 * survives this view model being cleared and the process being killed; this
 * class only enqueues and displays. While it kept its own copy of the queue
 * there were two truths, and the durable one lost every time the app was
 * closed.
 *
 * Separate from `AppViewModel` because it answers a different question. That
 * one owns "who is signed in"; this one owns "what is on this device and what
 * is safe". They share the process-wide [AppGraph] client, so they share one
 * session.
 */
class GalleryViewModel(application: Application) : AndroidViewModel(application) {
    private val api = AppGraph.api(application)
    private val manifest = ManifestRepository(api)
    private val mediaStore = MediaStoreRepository(application)
    private val queue = AppGraph.backupQueue(application)
    private val progress = AppGraph.backupProgress()
    private val autoBackupStore = AutoBackupStore(application)

    /** Everything the gallery owns itself. Backup state is merged in below. */
    private val local = MutableStateFlow(GalleryState())

    val state: StateFlow<GalleryState> =
        combine(local, queue.entries, progress.active, autoBackupStore.settings) {
                base,
                entries,
                active,
                autoBackup ->
                base.copy(
                    tiles = tilesFrom(entries, active),
                    queued = entries.count { it.status == QueueStatus.Queued },
                    autoBackup = autoBackup,
                )
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, GalleryState())

    init {
        viewModelScope.launch {
            // WorkManager keeps its own schedule across restarts, but not
            // across a reinstall or "clear data" — and a user who left auto
            // backup on expects it still on. KEEP makes re-asking free.
            //
            // The immediate sweep alongside it is what stops a photo taken
            // since the last launch from waiting on the 6-hour periodic
            // schedule: opening the app is itself a sign someone might want
            // to see it catch up.
            if (autoBackupStore.settings.first().enabled) {
                AutoBackupWorker.ensureScheduled(getApplication())
                sweepNow()
            }

            // So a relaunch shows outstanding work before the user touches
            // anything — which is the entire point of persisting the queue.
            queue.hydrate()

            // Then unstick it. The worker recovers stranded entries when it
            // starts, but nothing restarts the worker if WorkManager already
            // considers the run finished — so without this the app can sit
            // showing a spinner that will never move until the user happens to
            // queue something else.
            //
            // Guarded on being idle: doing this while an upload is genuinely in
            // flight would knock its progress back to zero.
            if (BackupScheduler.isIdle(getApplication())) {
                queue.recoverStranded()
                if (queue.entries.value.any { it.status == QueueStatus.Queued }) {
                    BackupScheduler.ensureRunning(getApplication())
                }
            }
        }
    }

    /**
     * Binds the queue to the signed-in account.
     *
     * Called whenever the app learns who is signed in, not only after an
     * explicit sign-out — an install restored onto a second person's phone, or
     * a session that lapsed and was replaced, changes the account without
     * anyone pressing sign out. If the queue belonged to someone else it is
     * emptied here, before a worker can upload its contents into the wrong
     * Atria.
     */
    fun onSignedInUserChanged(userId: String) {
        viewModelScope.launch { queue.adoptOwner(userId) }
    }

    // --- Auto backup -----------------------------------------------------

    /**
     * Turning it on schedules the periodic sweep and runs one immediately,
     * so the switch produces a visible result rather than nothing for six
     * hours. Turning it off cancels the sweep but leaves whatever is already
     * queued alone — the user switched off *automatic* backups, not the
     * uploads they can see in progress.
     */
    fun setAutoBackupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            autoBackupStore.setEnabled(enabled)
            if (enabled) {
                AutoBackupWorker.ensureScheduled(getApplication())
                sweepNow()
            } else {
                AutoBackupWorker.cancel(getApplication())
            }
        }
    }

    fun setAutoBackupWifiOnly(wifiOnly: Boolean) {
        viewModelScope.launch { autoBackupStore.setWifiOnly(wifiOnly) }
    }

    /**
     * Adding a folder sweeps straight away. Waiting would leave the user
     * looking at a folder they just chose with nothing happening to it.
     */
    fun toggleAutoBackupFolder(folderId: Long) {
        viewModelScope.launch {
            autoBackupStore.toggleFolder(folderId)
            if (state.value.autoBackup.enabled) sweepNow()
        }
    }

    /** One immediate pass, on top of the periodic schedule. */
    private fun sweepNow() {
        WorkManager.getInstance(getApplication<Application>().applicationContext)
            .enqueue(OneTimeWorkRequestBuilder<AutoBackupWorker>().build())
    }

    fun onPermissionResult(granted: Boolean) {
        local.update {
            it.copy(
                permissionGranted = granted,
                permissionAsked = true,
                partialAccess = MediaPermissions.partialOnly(getApplication()),
            )
        }
        if (granted) {
            refresh()
            loadAlbums()
        }
    }

    // --- Albums ----------------------------------------------------------

    fun loadAlbums() {
        if (local.value.albumsLoading || !local.value.permissionGranted) return

        local.update { it.copy(albumsLoading = true) }
        viewModelScope.launch {
            val found = mediaStore.albums()
            local.update { it.copy(albums = found, albumsLoading = false) }
        }
    }

    /**
     * Restricts the grid to one folder and re-pages from the top.
     *
     * Selection is dropped on the way in. Carrying a selection made in the full
     * roll into a filtered view would leave the count promising work on items
     * the user can no longer see.
     */
    fun openAlbum(album: Album) {
        local.update { it.copy(albumFilter = album, selected = emptySet(), viewing = null) }
        refresh()
    }

    fun clearAlbum() {
        if (local.value.albumFilter == null) return
        local.update { it.copy(albumFilter = null, selected = emptySet(), viewing = null) }
        refresh()
    }

    /** Re-reads both sides: the camera roll's first page and the server manifest. */
    fun refresh() {
        // `loading` is reset along with the list. Leaving it set stalls the
        // pager: the in-flight page that set it lands, sees a list it no longer
        // matches, and drops itself — with nothing left to clear the flag.
        local.update { it.copy(media = emptyList(), hasMore = true, loading = false) }
        loadMore()
        loadIndex()
    }

    fun loadMore() {
        val current = local.value
        if (current.loading || !current.hasMore || !current.permissionGranted) return

        local.update { it.copy(loading = true) }
        viewModelScope.launch {
            val offset = local.value.media.size
            val page = mediaStore.page(offset, bucketId = local.value.albumFilter?.id)
            local.update {
                // Guard against a refresh landing while this page was in
                // flight: appending then would duplicate or misorder items.
                if (it.media.size != offset) it.copy(loading = false)
                else
                    it.copy(
                        media = it.media + page.items,
                        hasMore = page.hasMore,
                        loading = false,
                    )
            }
        }
    }

    private fun loadIndex() {
        viewModelScope.launch {
            val entries = manifest.entries()
            // Null means the read failed. Leaving the previous index in place is
            // better than clearing it: a stale index shows a few stale badges,
            // while no index shows everything as un-backed-up and invites the
            // user to re-upload their whole library.
            if (entries == null) return@launch

            val index = BackupIndex.from(entries)
            local.update { it.copy(index = index) }
            // The server is now the one asserting these files are safe, so the
            // queue's own record of them is redundant. This is what stops the
            // queue growing without bound.
            queue.pruneConfirmed { name, size -> index.isBackedUp(name, size) }
        }
    }

    fun backUp(media: LocalMedia) {
        val already = state.value.stateOf(media)
        if (already is TileState.BackedUp || already is TileState.Uploading) return

        viewModelScope.launch {
            queue.enqueue(
                mediaId = media.id,
                uri = media.uri.toString(),
                name = media.name,
                size = media.size,
                mimeType = media.mimeType,
            )
            BackupScheduler.ensureRunning(getApplication())
        }
    }

    /**
     * Stops backing up one item.
     *
     * The running worker is only interrupted when the cancelled item is the one
     * actually in flight — otherwise cancelling something further down the
     * queue would abandon a chunk of an unrelated upload for no reason. When it
     * is in flight, the run is restarted so it moves on rather than sitting on
     * an entry that no longer exists.
     */
    fun cancelBackup(mediaId: Long) {
        val wasInFlight =
            queue.entries.value.any {
                it.mediaId == mediaId && it.status == QueueStatus.Uploading
            }

        viewModelScope.launch {
            if (wasInFlight) BackupScheduler.cancel(getApplication())
            queue.remove(mediaId)
            // Only worth restarting if something is still waiting.
            if (queue.entries.value.any { it.status == QueueStatus.Queued }) {
                BackupScheduler.ensureRunning(getApplication())
            }
        }
    }

    /** Stops everything outstanding. Finished items keep their tick. */
    fun cancelAllBackups() {
        viewModelScope.launch {
            // Cancel first, then empty: the other order lets the running worker
            // pull one more item off the queue between the two calls.
            BackupScheduler.cancel(getApplication())
            queue.clearPending()
        }
    }

    /** Re-queues everything that failed terminally. Reached from the profile tab. */
    fun retryFailed() {
        viewModelScope.launch {
            queue.requeueFailed()
            BackupScheduler.ensureRunning(getApplication())
        }
    }

    // --- Selection -------------------------------------------------------

    fun toggleSelection(media: LocalMedia) {
        local.update {
            val next = if (media.id in it.selected) it.selected - media.id else it.selected + media.id
            it.copy(selected = next)
        }
    }

    /**
     * Selects or clears a whole day section.
     *
     * Toggling on what is *already* selected rather than blindly selecting:
     * tapping a fully-selected day should clear it, which is what makes the
     * section control feel like a checkbox instead of a one-way switch.
     *
     * Already-backed-up items are skipped — including them would let the header
     * count promise work that the backup queue then declines to do.
     */
    fun toggleDay(day: List<LocalMedia>) {
        val eligible =
            day.filter { state.value.stateOf(it) !is TileState.BackedUp }.map { it.id }.toSet()
        if (eligible.isEmpty()) return

        local.update {
            val allSelected = eligible.all { id -> id in it.selected }
            it.copy(
                selected = if (allSelected) it.selected - eligible else it.selected + eligible
            )
        }
    }

    fun clearSelection() {
        local.update { it.copy(selected = emptySet()) }
    }

    /** Queues every selected item, then leaves selection mode. */
    fun backUpSelected() {
        val chosen = state.value.selected
        state.value.media.filter { it.id in chosen }.forEach { backUp(it) }
        clearSelection()
    }

    // --- Viewer ----------------------------------------------------------

    fun open(media: LocalMedia) {
        local.update { it.copy(viewing = media) }
    }

    fun closeViewer() {
        local.update { it.copy(viewing = null) }
    }
}
