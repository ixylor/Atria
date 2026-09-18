package `in`.binkgo.atria.ui.drive

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.drive.RemoteMedia
import `in`.binkgo.atria.drive.RemoteMediaRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The full-resolution copy of whatever the viewer has open.
 *
 * A state rather than a nullable ByteArray because "not fetched yet",
 * "fetching", and "tried and could not" all look different on screen, and
 * collapsing them would leave the viewer unable to tell a slow download from
 * a failed one.
 */
sealed interface OriginalState {
    /** Nothing to fetch — the item is not an image the viewer can show full size. */
    data object NotApplicable : OriginalState

    data object Loading : OriginalState

    data class Loaded(val bytes: ByteArray) : OriginalState {
        // ByteArray uses identity equality, which would make two states
        // holding the same bytes compare unequal and recompose the viewer
        // needlessly. Compared by identity of the array itself instead,
        // which is what actually changes when a new original arrives.
        override fun equals(other: Any?): Boolean =
            this === other || (other is Loaded && bytes === other.bytes)

        override fun hashCode(): Int = System.identityHashCode(bytes)
    }

    data object Failed : OriginalState
}

data class RemoteGalleryState(
    val items: List<RemoteMedia> = emptyList(),
    val loading: Boolean = false,
    /**
     * True only while re-reading from the top, never while paging.
     *
     * The pull-to-refresh indicator sits above the first row, so driving it
     * from [loading] would spin it at the top of the grid every time another
     * page was fetched at the bottom.
     */
    val refreshing: Boolean = false,
    val hasMore: Boolean = true,
    /** Null until a read has been attempted, so the grid shows nothing rather than "empty". */
    val loadedOnce: Boolean = false,
    /** Set when a read failed. Distinct from an empty drive, which is not an error. */
    val failed: Boolean = false,
    /** The item open in the full-screen viewer, if any. */
    val viewing: RemoteMedia? = null,
    /** Absolute, because Coil needs a full URL and the server can be repointed. */
    val baseUrl: String = "",
    /**
     * Ids the user has ticked, or null when not selecting.
     *
     * Null rather than an empty set plus a boolean: two fields can disagree
     * about whether selection is on, and every reader here wants one answer.
     */
    val selected: Set<String>? = null,
    /** The open item's original bytes. Reset every time the viewer opens. */
    val original: OriginalState = OriginalState.NotApplicable,
) {
    val selecting: Boolean
        get() = selected != null

    val selectedCount: Int
        get() = selected?.size ?: 0

    val isEmpty: Boolean
        get() = loadedOnce && !failed && items.isEmpty()

    fun previewUrl(item: RemoteMedia): String = "$baseUrl/api/files/${item.id}/preview"
}

/**
 * What is actually in the user's Atria.
 *
 * The counterpart to `GalleryViewModel`, which reads the camera roll. Keeping
 * them apart is the point: that one answers "what is on this phone and is it
 * safe", this one answers "what is on the server". Merging them would mean one
 * screen holding two lists that page independently and can disagree.
 */
class RemoteGalleryViewModel(application: Application) : AndroidViewModel(application) {
    private val api = AppGraph.api(application)
    private val remote = RemoteMediaRepository(api)

    private val _state = MutableStateFlow(RemoteGalleryState(baseUrl = api.baseUrl))
    val state: StateFlow<RemoteGalleryState> = _state.asStateFlow()

    private var cursor: String? = null

    /** Re-reads from the top. Called on first show and on pull-to-refresh. */
    fun refresh() {
        cursor = null
        _state.update {
            it.copy(
                items = emptyList(),
                hasMore = true,
                loading = false,
                refreshing = true,
                failed = false,
                // The base URL is re-read here rather than captured once: the
                // server can be repointed from the profile tab while this view
                // model is alive, and stale tiles would all 404.
                baseUrl = api.baseUrl,
            )
        }
        loadMore()
    }

    fun loadMore() {
        val current = _state.value
        if (current.loading || !current.hasMore) return

        _state.update { it.copy(loading = true) }
        val requested = cursor

        viewModelScope.launch {
            val page = remote.page(requested)

            if (page == null) {
                // Keep whatever is already on screen. Clearing on a failed
                // *next* page would empty a grid the user was scrolling.
                _state.update {
                    it.copy(loading = false, refreshing = false, loadedOnce = true, failed = true)
                }
                return@launch
            }

            cursor = page.nextCursor
            _state.update {
                // Guard against a refresh landing while this page was in
                // flight: appending then would duplicate or misorder items.
                if (requested != null && it.items.isEmpty())
                    it.copy(loading = false, refreshing = false)
                else
                    it.copy(
                        items = it.items + page.items,
                        hasMore = page.nextCursor != null,
                        loading = false,
                        refreshing = false,
                        loadedOnce = true,
                        failed = false,
                    )
            }
        }
    }

    // --- Selection -------------------------------------------------------

    fun startSelecting() = _state.update { it.copy(selected = emptySet(), viewing = null) }

    fun clearSelection() = _state.update { it.copy(selected = null) }

    /** A long press: starts a selection, if one is not already open, with this tile ticked. */
    fun onLongPress(item: RemoteMedia) {
        if (!_state.value.selecting) startSelecting()
        toggleSelection(item)
    }

    fun toggleSelection(item: RemoteMedia) {
        _state.update {
            val current = it.selected ?: emptySet()
            it.copy(
                selected =
                    if (item.id in current) current - item.id else current + item.id
            )
        }
    }

    /**
     * Opens the viewer, unless the grid is selecting — in which case a tap is
     * a tick, and opening full screen over it would lose the selection the
     * user is halfway through making.
     */
    fun open(item: RemoteMedia) {
        if (_state.value.selecting) {
            toggleSelection(item)
            return
        }

        _state.update { it.copy(viewing = item, original = OriginalState.NotApplicable) }
        loadOriginal(item)
    }

    /**
     * Moves the open viewer to another item, as a swipe does.
     *
     * Separate from [open] because a swipe is not a tap: it can never mean
     * "tick this one", and it fires once per page as the pager settles —
     * including on the page the viewer opened at, which is why re-showing the
     * item already on screen has to be free rather than a second download of
     * the same bytes.
     */
    fun showing(item: RemoteMedia) {
        if (_state.value.viewing?.id == item.id) return

        _state.update { it.copy(viewing = item, original = OriginalState.NotApplicable) }
        loadOriginal(item)
    }

    /**
     * Pulls the original bytes down behind the preview.
     *
     * Only for images. A video's original is a file to hand to a player, not
     * something to decode into an ImageView, and reassembling hundreds of
     * megabytes to show one frame would be worse than the preview it
     * replaced. Anything without a preview is skipped for the same reason:
     * there is nothing to improve on.
     */
    private fun loadOriginal(item: RemoteMedia) {
        if (item.isVideo || item.width == null) return

        _state.update { it.copy(original = OriginalState.Loading) }
        viewModelScope.launch {
            val bytes = remote.original(item.id, item.size)
            _state.update {
                // The user may have closed or moved on while this was in
                // flight; painting it then would put one photo's pixels
                // over another.
                if (it.viewing?.id != item.id) it
                else
                    it.copy(
                        original =
                            if (bytes == null) OriginalState.Failed
                            else OriginalState.Loaded(bytes)
                    )
            }
        }
    }

    fun closeViewer() =
        // The bytes go with it. A full-resolution photo held after the
        // viewer closes is megabytes of heap nothing is showing.
        _state.update { it.copy(viewing = null, original = OriginalState.NotApplicable) }

    /**
     * Deletes every ticked item.
     *
     * One request per item rather than a batch endpoint: a selection this
     * screen ever sees is a handful of photos picked by hand, not thousands,
     * and a loop is the whole implementation on both ends. Items that failed
     * stay selected and on screen — a delete this screen already showed as
     * gone but the server still has would be a worse lie than a selection
     * that did not fully clear.
     */
    fun deleteSelected() {
        val ids = _state.value.selected ?: return
        if (ids.isEmpty()) return

        viewModelScope.launch {
            val removed = ids.filter { remote.delete(it) }.toSet()

            _state.update {
                val remaining = ids - removed
                it.copy(
                    items = it.items.filterNot { item -> item.id in removed },
                    selected = if (remaining.isEmpty()) null else remaining,
                )
            }
        }
    }
}
