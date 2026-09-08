package `in`.binkgo.vdrive.ui.drive

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.vdrive.AppGraph
import `in`.binkgo.vdrive.drive.AlbumDetail
import `in`.binkgo.vdrive.drive.AlbumsRepository
import `in`.binkgo.vdrive.drive.CreateAlbumResult
import `in`.binkgo.vdrive.drive.DriveAlbum
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the albums half of the v-drive tab is showing. */
data class DriveAlbumsState(
    val mine: List<DriveAlbum> = emptyList(),
    val shared: List<DriveAlbum> = emptyList(),
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val failed: Boolean = false,
    /** The album open right now, or null for the list. */
    val open: AlbumDetail? = null,
    val openLoading: Boolean = false,
    /** Set while a share is being created or revoked, to keep the buttons honest. */
    val busy: Boolean = false,
    /**
     * A link the user just made, waiting to be handed to the share sheet.
     *
     * Held here rather than fired from the view model because starting an
     * Activity is the screen's job — and because a configuration change while
     * the sheet is open must not send it twice.
     */
    val linkToShare: String? = null,
    /** One-shot text for a snackbar. */
    val message: String? = null,
    val baseUrl: String = "",
) {
    val isEmpty: Boolean
        get() = loadedOnce && !failed && mine.isEmpty() && shared.isEmpty()

    /**
     * Album covers go through the album-scoped route, never the owner-scoped
     * one: an album shared with this user contains nodes they do not own, and
     * `/api/files/:id/preview` would answer 404 for every tile.
     */
    fun coverUrl(album: DriveAlbum): String? =
        album.coverNodeId?.let { "$baseUrl/api/albums/${album.id}/photos/$it/preview" }

    fun photoUrl(albumId: String, nodeId: String): String =
        "$baseUrl/api/albums/$albumId/photos/$nodeId/preview"
}

/**
 * Albums that live in the v-drive, and who they are shared with.
 *
 * Separate from [RemoteGalleryViewModel] even though both read the server: that
 * one owns a single paged list, this one owns a list, a detail, and a set of
 * mutations that invalidate both. Folding them together would mean every share
 * revocation re-paging the photo grid.
 */
class DriveAlbumsViewModel(application: Application) : AndroidViewModel(application) {
    private val api = AppGraph.api(application)
    private val albums = AlbumsRepository(api)

    private val _state = MutableStateFlow(DriveAlbumsState(baseUrl = api.baseUrl))
    val state: StateFlow<DriveAlbumsState> = _state.asStateFlow()

    fun refresh() {
        if (_state.value.loading) return

        _state.update { it.copy(loading = true, baseUrl = api.baseUrl) }
        viewModelScope.launch {
            val lists = albums.list()
            _state.update {
                if (lists == null) it.copy(loading = false, loadedOnce = true, failed = true)
                else
                    it.copy(
                        mine = lists.mine,
                        shared = lists.shared,
                        loading = false,
                        loadedOnce = true,
                        failed = false,
                    )
            }
        }
    }

    fun open(album: DriveAlbum) {
        _state.update { it.copy(openLoading = true) }
        viewModelScope.launch {
            val detail = albums.detail(album.id)
            _state.update {
                if (detail == null) it.copy(openLoading = false, message = "Could not open that album")
                else it.copy(open = detail, openLoading = false)
            }
        }
    }

    fun closeAlbum() = _state.update { it.copy(open = null) }

    /** Re-reads the open album after a change, so the share list is never stale. */
    private fun reloadOpen() {
        val id = _state.value.open?.id ?: return
        viewModelScope.launch {
            albums.detail(id)?.let { detail -> _state.update { it.copy(open = detail) } }
        }
    }

    fun createPublicLink(allowDownload: Boolean) {
        val id = _state.value.open?.id ?: return

        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val share = albums.sharePublicly(id, allowDownload)
            _state.update {
                if (share?.token == null) it.copy(busy = false, message = "Could not create the link")
                else
                    it.copy(
                        busy = false,
                        linkToShare = albums.publicUrl(share.token),
                        message = "Link created",
                    )
            }
            reloadOpen()
        }
    }

    fun shareWithTelegram(telegramUserId: String, allowDownload: Boolean) {
        val id = _state.value.open?.id ?: return

        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val share = albums.shareWithTelegram(id, telegramUserId, allowDownload)
            _state.update {
                it.copy(
                    busy = false,
                    message = if (share == null) "Could not share that" else "Shared",
                )
            }
            reloadOpen()
        }
    }

    /** Re-offers an existing link to the share sheet, without minting a second one. */
    fun shareExistingLink(token: String) {
        _state.update { it.copy(linkToShare = albums.publicUrl(token)) }
    }

    fun revoke(shareId: String) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val ok = albums.revoke(shareId)
            _state.update {
                it.copy(busy = false, message = if (ok) "Revoked" else "Could not revoke that")
            }
            reloadOpen()
        }
    }

    /**
     * Deletes the album, not the photos. Every share into it stops resolving as
     * a consequence, which is why this doubles as "unshare everything".
     */
    fun deleteOpenAlbum() {
        val id = _state.value.open?.id ?: return

        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val ok = albums.delete(id)
            _state.update {
                if (ok) it.copy(busy = false, open = null, message = "Album deleted")
                else it.copy(busy = false, message = "Could not delete that album")
            }
            if (ok) refresh()
        }
    }

    /**
     * Called by the photo grid once a selection has been named.
     *
     * Lives here rather than on [RemoteGalleryViewModel] so there is one place
     * that knows how to talk to the albums endpoints — the grid only supplies
     * the ids.
     */
    fun createFromSelection(name: String, nodeIds: List<String>, onCreated: () -> Unit) {
        if (name.isBlank() || nodeIds.isEmpty()) return

        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = albums.create(name.trim(), nodeIds)
            _state.update { it.copy(busy = false, message = messageFor(result)) }

            if (result is CreateAlbumResult.Created) {
                onCreated()
                refresh()
            }
        }
    }

    /**
     * Says what actually went wrong.
     *
     * This used to report "is that name taken?" for every failure, which was
     * wrong in the one case that mattered: a 500 from the server sent the
     * user off inventing new names for an album that could never save.
     */
    private fun messageFor(result: CreateAlbumResult): String =
        when (result) {
            is CreateAlbumResult.Created -> "Album created"
            is CreateAlbumResult.NameTaken -> "You already have an album called that"
            is CreateAlbumResult.Offline -> "Could not reach your drive"
            // The status is included on purpose: it is the difference
            // between "sign in again" and "this is a bug", and without it a
            // report of this is unactionable.
            is CreateAlbumResult.Failed -> "Could not create the album (error ${result.status})"
        }

    /** Consumed by the screen once the share sheet has been launched. */
    fun linkShared() = _state.update { it.copy(linkToShare = null) }

    fun messageShown() = _state.update { it.copy(message = null) }
}
