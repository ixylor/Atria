package `in`.binkgo.vdrive.drive

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.ApiResult
import `in`.binkgo.vdrive.net.RawResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One album as it appears in a list. */
@Serializable
data class DriveAlbum(
    val id: String,
    val name: String,
    val itemCount: Int,
    val coverNodeId: String? = null,
    val updatedAt: String,
)

/** A grant of access to an album: a public link, or one Telegram account. */
@Serializable
data class DriveShare(
    val id: String,
    val kind: String,
    val token: String? = null,
    val telegramUserId: String? = null,
    val allowDownload: Boolean = true,
    val revokedAt: String? = null,
    val lastViewedAt: String? = null,
) {
    val isPublic: Boolean
        get() = kind == "public"

    val isRevoked: Boolean
        get() = revokedAt != null
}

/** Albums the caller owns, and albums shared with them. */
@Serializable
private data class AlbumListBody(
    val mine: List<DriveAlbum> = emptyList(),
    val shared: List<DriveAlbum> = emptyList(),
)

data class AlbumLists(val mine: List<DriveAlbum>, val shared: List<DriveAlbum>)

@Serializable private data class AlbumRef(val id: String, val name: String)

@Serializable
private data class AccessBody(val view: Boolean = true, val download: Boolean = true, val `as`: String = "none")

@Serializable
private data class AlbumDetailBody(
    val album: AlbumRef,
    val access: AccessBody,
    val photos: List<RemoteMedia> = emptyList(),
    val shares: List<DriveShare> = emptyList(),
)

/**
 * One album opened.
 *
 * [isOwner] rather than a raw access object: the screen only ever asks "may I
 * show the sharing controls", and passing the whole shape through would invite
 * the client to re-derive a permission the server already decided.
 */
data class AlbumDetail(
    val id: String,
    val name: String,
    val isOwner: Boolean,
    val canDownload: Boolean,
    val photos: List<RemoteMedia>,
    val shares: List<DriveShare>,
)

@Serializable private data class CreateAlbumBody(val name: String, val nodeIds: List<String>)

@Serializable private data class CreatedAlbumBody(val album: DriveAlbum)

@Serializable
private data class CreateShareBody(
    val kind: String,
    val telegramUserId: String? = null,
    val allowDownload: Boolean = true,
)

@Serializable private data class CreatedShareBody(val share: DriveShare)

@Serializable private data class NodeIdsBody(val nodeIds: List<String>)

/** What happened when an album was created. Each case reads differently on screen. */
sealed interface CreateAlbumResult {
    data class Created(val album: DriveAlbum) : CreateAlbumResult

    /** The owner already has a live album with this name. */
    data object NameTaken : CreateAlbumResult

    /** The server answered, but not with success. [status] is worth showing. */
    data class Failed(val status: Int) : CreateAlbumResult

    /** The request never got an answer at all. */
    data object Offline : CreateAlbumResult
}

/**
 * Albums and their shares, over the same endpoints the web uses.
 *
 * Every method answers null on failure rather than throwing. The screens above
 * turn that into "could not reach your drive" — which has to stay
 * distinguishable from "you have no albums", or an outage reads as data loss.
 */
class AlbumsRepository(private val api: ApiClient) {
    private val json = Json {
        ignoreUnknownKeys = true
        // The server omits nulls on some fields; encoding ours the same way
        // keeps the request bodies small and matches what the routes expect.
        explicitNulls = false
    }

    suspend fun list(): AlbumLists? {
        val body = (api.get("/api/albums") as? ApiResult.Ok)?.body ?: return null
        val parsed =
            runCatching { json.decodeFromString<AlbumListBody>(body) }.getOrNull() ?: return null
        return AlbumLists(mine = parsed.mine, shared = parsed.shared)
    }

    suspend fun detail(albumId: String): AlbumDetail? {
        val body = (api.get("/api/albums/$albumId") as? ApiResult.Ok)?.body ?: return null
        val parsed =
            runCatching { json.decodeFromString<AlbumDetailBody>(body) }.getOrNull() ?: return null

        return AlbumDetail(
            id = parsed.album.id,
            name = parsed.album.name,
            isOwner = parsed.access.`as` == "owner",
            canDownload = parsed.access.download,
            photos = parsed.photos,
            shares = parsed.shares,
        )
    }

    /**
     * Creates an album, distinguishing a name clash from everything else.
     *
     * This reads the raw status rather than folding every failure into null,
     * because the two outcomes need different words. Reporting "that name is
     * taken" for a 500 sent the user off renaming an album that was never
     * going to save, and hid a real server fault behind a plausible lie.
     */
    suspend fun create(name: String, nodeIds: List<String>): CreateAlbumResult {
        val answer =
            api.postJsonRaw("/api/albums", json.encodeToString(CreateAlbumBody(name, nodeIds)))

        if (answer !is RawResult.Answered) return CreateAlbumResult.Offline
        if (answer.status == 409) return CreateAlbumResult.NameTaken
        if (answer.status !in 200..299) return CreateAlbumResult.Failed(answer.status)

        val album =
            runCatching { json.decodeFromString<CreatedAlbumBody>(answer.body).album }
                .getOrNull() ?: return CreateAlbumResult.Failed(answer.status)
        return CreateAlbumResult.Created(album)
    }

    suspend fun addItems(albumId: String, nodeIds: List<String>): Boolean =
        api.postJson("/api/albums/$albumId/items", json.encodeToString(NodeIdsBody(nodeIds))) is
            ApiResult.Ok

    suspend fun removeItems(albumId: String, nodeIds: List<String>): Boolean =
        api.delete("/api/albums/$albumId/items", json.encodeToString(NodeIdsBody(nodeIds))) is
            ApiResult.Ok

    suspend fun delete(albumId: String): Boolean =
        api.delete("/api/albums/$albumId") is ApiResult.Ok

    suspend fun sharePublicly(albumId: String, allowDownload: Boolean): DriveShare? =
        share(albumId, CreateShareBody(kind = "public", allowDownload = allowDownload))

    suspend fun shareWithTelegram(
        albumId: String,
        telegramUserId: String,
        allowDownload: Boolean,
    ): DriveShare? =
        share(
            albumId,
            CreateShareBody(
                kind = "telegram",
                telegramUserId = telegramUserId,
                allowDownload = allowDownload,
            ),
        )

    private suspend fun share(albumId: String, request: CreateShareBody): DriveShare? {
        val body =
            (api.postJson("/api/albums/$albumId/shares", json.encodeToString(request))
                    as? ApiResult.Ok)
                ?.body ?: return null
        return runCatching { json.decodeFromString<CreatedShareBody>(body).share }.getOrNull()
    }

    suspend fun revoke(shareId: String): Boolean =
        api.delete("/api/shares/$shareId") is ApiResult.Ok

    /**
     * The URL to hand someone.
     *
     * Built from the client's current base URL rather than returned by the
     * server, for the same reason the web page builds it in the browser: the
     * server does not know which host this install reaches it on, and a link
     * pointing at the wrong one is worse than no link.
     */
    fun publicUrl(token: String): String = "${api.baseUrl}/s/$token"
}
