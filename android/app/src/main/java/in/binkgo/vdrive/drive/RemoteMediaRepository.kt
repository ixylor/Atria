package `in`.binkgo.vdrive.drive

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.ApiResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/**
 * One file already in the user's v-drive.
 *
 * `width`/`height` are the stored preview's, and null when there is none — the
 * file is not an image, or it predates previews. The grid reserves a square in
 * that case rather than hiding the item, because a file you uploaded going
 * missing from the view is worse than an imperfect tile.
 */
@Serializable
data class RemoteMedia(
    val id: String,
    val name: String,
    val size: Long,
    val mimeType: String? = null,
    val createdAt: String,
    val width: Int? = null,
    val height: Int? = null,
) {
    val isVideo: Boolean
        get() = mimeType?.startsWith("video/") == true
}

@Serializable
private data class RemoteMediaPageBody(
    val items: List<RemoteMedia>,
    val nextCursor: String? = null,
)

/** One page, plus the cursor that fetches the next. Null cursor means the end. */
data class RemoteMediaPage(val items: List<RemoteMedia>, val nextCursor: String?)

/**
 * Reads `GET /api/files/media` — what is in the drive, newest first.
 *
 * Deliberately *not* built on [ManifestRepository]. That one reads every page
 * to the end to build a dedup index; this one hands back a single page so the
 * grid can paint before the rest arrives. Sharing an implementation would mean
 * either the index paging one screen at a time or the gallery waiting for the
 * whole library.
 */
class RemoteMediaRepository(private val api: ApiClient) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Null on any failure, so the caller can tell "empty drive" from "could not ask". */
    suspend fun page(cursor: String? = null): RemoteMediaPage? {
        val path =
            if (cursor == null) "/api/files/media"
            else "/api/files/media?cursor=${encode(cursor)}"

        val body = (api.get(path) as? ApiResult.Ok)?.body ?: return null
        val parsed =
            runCatching { json.decodeFromString<RemoteMediaPageBody>(body) }.getOrNull()
                ?: return null

        return RemoteMediaPage(items = parsed.items, nextCursor = parsed.nextCursor)
    }

    /**
     * The cursor contains a `:` and a `|` from the timestamp and the separator.
     * Left raw they would be read as URL syntax by some proxies, so it is
     * percent-encoded rather than trusted to survive as-is.
     */
    private fun encode(cursor: String): String =
        java.net.URLEncoder.encode(cursor, Charsets.UTF_8.name())
}
