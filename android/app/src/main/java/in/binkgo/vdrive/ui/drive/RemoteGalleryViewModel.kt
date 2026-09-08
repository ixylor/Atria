package `in`.binkgo.vdrive.ui.drive

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.vdrive.AppGraph
import `in`.binkgo.vdrive.drive.RemoteMedia
import `in`.binkgo.vdrive.drive.RemoteMediaRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RemoteGalleryState(
    val items: List<RemoteMedia> = emptyList(),
    val loading: Boolean = false,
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
 * What is actually in the user's v-drive.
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
                _state.update { it.copy(loading = false, loadedOnce = true, failed = true) }
                return@launch
            }

            cursor = page.nextCursor
            _state.update {
                // Guard against a refresh landing while this page was in
                // flight: appending then would duplicate or misorder items.
                if (requested != null && it.items.isEmpty()) it.copy(loading = false)
                else
                    it.copy(
                        items = it.items + page.items,
                        hasMore = page.nextCursor != null,
                        loading = false,
                        loadedOnce = true,
                        failed = false,
                    )
            }
        }
    }

    // --- Selection -------------------------------------------------------

    fun startSelecting() = _state.update { it.copy(selected = emptySet(), viewing = null) }

    fun clearSelection() = _state.update { it.copy(selected = null) }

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
        if (_state.value.selecting) toggleSelection(item)
        else _state.update { it.copy(viewing = item) }
    }

    fun closeViewer() = _state.update { it.copy(viewing = null) }
}
