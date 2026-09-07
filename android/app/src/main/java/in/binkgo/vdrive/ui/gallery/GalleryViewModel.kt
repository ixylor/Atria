package `in`.binkgo.vdrive.ui.gallery

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.vdrive.AppGraph
import `in`.binkgo.vdrive.backup.BackupIndex
import `in`.binkgo.vdrive.backup.ChunkedUploader
import `in`.binkgo.vdrive.backup.PreviewMaker
import `in`.binkgo.vdrive.backup.UploadOutcome
import `in`.binkgo.vdrive.drive.ManifestRepository
import `in`.binkgo.vdrive.media.LocalMedia
import `in`.binkgo.vdrive.media.MediaPermissions
import `in`.binkgo.vdrive.media.MediaStoreRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val tiles: Map<Long, TileState> = emptyMap(),
    val queued: Int = 0,
) {
    fun stateOf(media: LocalMedia): TileState =
        tiles[media.id]
            ?: if (index?.isBackedUp(media) == true) TileState.BackedUp else TileState.NotBackedUp
}

/**
 * Drives the gallery: pages the camera roll, decides which items are already
 * backed up, and runs the backup queue.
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
    private val uploader = ChunkedUploader(api, application.contentResolver)
    private val previews = PreviewMaker(api, application.contentResolver)

    private val _state = MutableStateFlow(GalleryState())
    val state: StateFlow<GalleryState> = _state.asStateFlow()

    /**
     * One backup at a time, process-wide. Telegram's rate limit is per chat and
     * the server has a single storage channel, so parallel uploads would earn
     * 429s and finish no sooner. The queue is a list rather than a set because
     * the user's tap order is the order they expect.
     */
    private val queue = ArrayDeque<LocalMedia>()
    private var worker: Job? = null

    fun onPermissionResult(granted: Boolean) {
        _state.update {
            it.copy(
                permissionGranted = granted,
                permissionAsked = true,
                partialAccess = MediaPermissions.partialOnly(getApplication()),
            )
        }
        if (granted) refresh()
    }

    /** Re-reads both sides: the camera roll's first page and the server manifest. */
    fun refresh() {
        _state.update { it.copy(media = emptyList(), hasMore = true, tiles = emptyMap()) }
        loadMore()
        loadIndex()
    }

    fun loadMore() {
        val current = _state.value
        if (current.loading || !current.hasMore || !current.permissionGranted) return

        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            val offset = _state.value.media.size
            val page = mediaStore.page(offset)
            _state.update {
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
            if (entries != null) _state.update { it.copy(index = BackupIndex.from(entries)) }
        }
    }

    fun backUp(media: LocalMedia) {
        val already = _state.value.stateOf(media)
        if (already is TileState.BackedUp || already is TileState.Uploading) return

        queue.addLast(media)
        _state.update {
            it.copy(
                tiles = it.tiles + (media.id to TileState.Uploading(0f)),
                queued = queue.size,
            )
        }
        drain()
    }

    /** Queues every item the index does not already account for. */
    fun backUpAll() {
        _state.value.media.forEach { media ->
            if (_state.value.stateOf(media) is TileState.NotBackedUp) backUp(media)
        }
    }

    private fun drain() {
        if (worker?.isActive == true) return
        worker =
            viewModelScope.launch {
                while (queue.isNotEmpty()) {
                    val media = queue.removeFirst()
                    _state.update { it.copy(queued = queue.size) }

                    val outcome =
                        uploader.upload(media) { progress ->
                            _state.update {
                                it.copy(tiles = it.tiles + (media.id to TileState.Uploading(progress)))
                            }
                        }

                    when (outcome) {
                        is UploadOutcome.Done -> {
                            // Best effort, and deliberately after the file is
                            // safe: a missing preview costs a placeholder, not
                            // a backup.
                            previews.attach(outcome.nodeId, media)
                            _state.update {
                                it.copy(
                                    tiles = it.tiles + (media.id to TileState.BackedUp),
                                    // Fold into the index too, so a later
                                    // refresh does not briefly un-mark it.
                                    index = it.index?.plus(media),
                                )
                            }
                        }
                        is UploadOutcome.Failed ->
                            _state.update {
                                it.copy(tiles = it.tiles + (media.id to TileState.Failed(outcome.code)))
                            }
                    }
                }
            }
    }
}
