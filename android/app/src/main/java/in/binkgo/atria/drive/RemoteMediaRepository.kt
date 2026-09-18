package `in`.binkgo.atria.drive

import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.ApiResult
import `in`.binkgo.atria.ui.isoToMillis
import java.io.ByteArrayOutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/**
 * One file already in the user's Atria.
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

    /**
     * When the file was uploaded, for day grouping. Null when the stamp is
     * unparseable, which the grid treats as "no day" rather than crashing.
     */
    val createdAtMillis: Long?
        get() = isoToMillis(createdAt)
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
     * Removes one file from the drive.
     *
     * The Telegram bytes are never touched — only the record of the file. See
     * the matching `DELETE /api/files/[id]` route for why: nothing in Atria
     * ever deletes a Telegram message.
     */
    suspend fun delete(id: String): Boolean = api.delete("/api/files/$id") is ApiResult.Ok

    /**
     * The cursor contains a `:` and a `|` from the timestamp and the separator.
     * Left raw they would be read as URL syntax by some proxies, so it is
     * percent-encoded rather than trusted to survive as-is.
     */
    private fun encode(cursor: String): String =
        java.net.URLEncoder.encode(cursor, Charsets.UTF_8.name())

    /**
     * Reassembles one file's original bytes, chunk by chunk.
     *
     * Strictly serial, matching the web downloader and the uploader: there is
     * one storage channel and Telegram's one-message-per-second guidance means
     * parallel requests would only earn 429s.
     *
     * A missing chunk abandons the whole file and answers null. A partially
     * reassembled image is not a smaller image, it is a corrupt one, and
     * handing that to a decoder shows a mangled photo instead of an honest
     * failure.
     */
    suspend fun original(nodeId: String, size: Long): ByteArray? {
        val total = totalChunksFor(size)
        if (total == 0) return ByteArray(0)

        val assembled = ByteArrayOutputStream(size.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        for (index in 0 until total) {
            val bytes = api.getBytes("/api/files/$nodeId/chunk/$index") ?: return null
            assembled.write(bytes)
        }
        return assembled.toByteArray()
    }

    companion object {
        /**
         * Mirrors `CHUNK_SIZE` in `lib/upload/rules.ts`.
         *
         * Duplicated rather than fetched because a download has no upload
         * session to carry it, and an endpoint returning one number would be a
         * second source of truth for a constant that cannot change without a
         * migration anyway. The web downloader duplicates it the same way.
         */
        const val CHUNK_SIZE = 4 * 1024 * 1024

        fun totalChunksFor(size: Long): Int =
            if (size <= 0) 0 else ((size + CHUNK_SIZE - 1) / CHUNK_SIZE).toInt()
    }
}
