package `in`.binkgo.vdrive.drive

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.ApiResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
data class ManifestEntry(
    val id: String,
    val name: String,
    val size: Long,
    val sha256: String,
)

@Serializable
private data class ManifestPage(
    val items: List<ManifestEntry>,
    val nextCursor: String? = null,
)

data class ManifestSummary(val fileCount: Int, val totalBytes: Long)

/**
 * Reads `GET /api/files/manifest`, following the keyset cursor to the end.
 *
 * This slice needs only the totals, but the paging belongs here rather than in
 * the caller: slice 2 matches the camera roll against the entries themselves
 * and will read the same pages.
 */
class ManifestRepository(private val api: ApiClient) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Null on any failure — a partial count would read as data loss. */
    suspend fun summary(): ManifestSummary? {
        val all = entries() ?: return null
        return ManifestSummary(fileCount = all.size, totalBytes = all.sumOf { it.size })
    }

    /**
     * Every ready file the caller owns, following the keyset cursor to the end.
     *
     * Null on any failure rather than a partial list: a short list would make
     * the gallery mark already-backed-up photos as missing, and the user would
     * re-upload them.
     */
    suspend fun entries(): List<ManifestEntry>? {
        var cursor: String? = null
        val all = ArrayList<ManifestEntry>()

        while (true) {
            val path =
                if (cursor == null) "/api/files/manifest" else "/api/files/manifest?cursor=$cursor"
            val body = (api.get(path) as? ApiResult.Ok)?.body ?: return null
            val page =
                runCatching { json.decodeFromString<ManifestPage>(body) }.getOrNull() ?: return null

            all.addAll(page.items)
            cursor = page.nextCursor ?: return all
        }
    }
}
