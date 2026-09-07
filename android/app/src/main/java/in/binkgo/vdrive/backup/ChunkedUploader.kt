package `in`.binkgo.vdrive.backup

import android.content.ContentResolver
import `in`.binkgo.vdrive.media.LocalMedia
import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.RawResult
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
private data class InitResponse(
    val sessionId: String,
    val nodeId: String,
    val chunkSize: Int,
    val totalChunks: Int,
    val receivedIndices: List<Int>,
)

/** Where an upload got to. [nodeId] is present only on success. */
sealed interface UploadOutcome {
    data class Done(val nodeId: String) : UploadOutcome

    /**
     * The server already holds a ready file with this name, so there is nothing
     * to do.
     *
     * Not a failure. `/api/upload/init` answers 409 `name-taken` here because a
     * live sibling may not share a name, and the honest reading of that is
     * "already backed up" — reporting it as an error would show a red mark on a
     * photo that is in fact safe, and invite the user to retry forever.
     */
    data object AlreadyThere : UploadOutcome

    /** [code] is the server's own error slug where it sent one. */
    data class Failed(val code: String) : UploadOutcome
}

/**
 * Uploads one local file to v-drive as 4 MiB chunks.
 *
 * A direct port of `lib/upload/browser-uploader.ts`, and deliberately so — the
 * server's contract is the same for both clients, and every constraint the web
 * version documents applies here:
 *
 * - **Strictly serial.** Telegram allows about one message per second per chat,
 *   and with a single storage channel parallel chunks would only earn 429s.
 * - **The chunk size comes from the server**, not from a constant here.
 *   `lib/upload/rules.ts` explains why 4 MiB satisfies three separate ceilings
 *   at once, and why changing it would reinterpret every stored chunk.
 * - **The whole-file hash is computed from the same bytes that are uploaded**,
 *   so a multi-gigabyte video never has to be held in memory.
 * - **Already-received chunks are still read and hashed**, because the hash
 *   covers the file rather than the transfer. Skipping them would produce a
 *   different digest on a resumed upload and fail `complete`.
 */
class ChunkedUploader(
    private val api: ApiClient,
    private val resolver: ContentResolver,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Enough attempts to ride out a rate-limit window, few enough to fail visibly. */
    private val maxAttempts = 5

    /**
     * [onProgress] receives 0f..1f. Cancelling the calling coroutine abandons
     * the upload; the server keeps the chunks already stored, and starting again
     * resumes rather than restarts.
     */
    suspend fun upload(
        media: LocalMedia,
        onProgress: (Float) -> Unit = {},
    ): UploadOutcome {
        val session =
            when (val started = begin(media)) {
                is Begin.Ready -> started.session
                Begin.AlreadyThere -> return UploadOutcome.AlreadyThere
                is Begin.Broken -> return UploadOutcome.Failed(started.code)
            }
        val already = session.receivedIndices.toHashSet()
        val digest = MessageDigest.getInstance("SHA-256")

        val stream =
            runCatching { resolver.openInputStream(media.uri) }.getOrNull()
                ?: return UploadOutcome.Failed("cannot-read-file")

        stream.use { input ->
            val buffer = ByteArray(session.chunkSize)

            for (index in 0 until session.totalChunks) {
                currentCoroutineContext().ensureActive()

                val length = input.readFully(buffer)
                if (length <= 0) return UploadOutcome.Failed("file-shorter-than-declared")

                // Hash before the upload decision, so a resumed transfer still
                // digests every byte of the file.
                digest.update(buffer, 0, length)

                if (index !in already) {
                    val chunk = buffer.copyOf(length)
                    val failure = postChunk(session.sessionId, index, chunk)
                    if (failure != null) return UploadOutcome.Failed(failure)
                }

                onProgress((index + 1).toFloat() / session.totalChunks.coerceAtLeast(1))
            }
        }

        return finish(session, digest.digest().hex())
    }

    /** What `/api/upload/init` told us. */
    private sealed interface Begin {
        data class Ready(val session: InitResponse) : Begin

        data object AlreadyThere : Begin

        data class Broken(val code: String) : Begin
    }

    private suspend fun begin(media: LocalMedia): Begin {
        val body =
            buildString {
                append("{")
                append("\"name\":").append(quote(media.name)).append(',')
                append("\"size\":").append(media.size).append(',')
                append("\"mimeType\":").append(quote(media.mimeType)).append(',')
                append("\"parentId\":null")
                append("}")
            }
        val answered =
            api.postJsonRaw("/api/upload/init", body) as? RawResult.Answered
                ?: return Begin.Broken("offline")

        // 409 name-taken is the server saying a ready file already owns this
        // name. Init resumes a *pending* node on its own, so this can only mean
        // the file is finished and stored.
        if (answered.status == 409 && slug(answered.body) == "name-taken") {
            return Begin.AlreadyThere
        }
        if (answered.status != 200) {
            return Begin.Broken(slug(answered.body) ?: "http-${answered.status}")
        }

        val session =
            runCatching { json.decodeFromString<InitResponse>(answered.body) }.getOrNull()
                ?: return Begin.Broken("bad-init-response")
        return Begin.Ready(session)
    }

    /** Null on success, else the error slug to report. */
    private suspend fun postChunk(sessionId: String, index: Int, chunk: ByteArray): String? {
        val sha = MessageDigest.getInstance("SHA-256").digest(chunk).hex()
        val path = "/api/upload/chunk?session=$sessionId&index=$index"

        for (attempt in 1..maxAttempts) {
            currentCoroutineContext().ensureActive()

            when (val result = api.postBytes(path, chunk, mapOf("x-chunk-sha256" to sha))) {
                is RawResult.Answered -> {
                    if (result.status in 200..299) return null

                    val retryable = result.status == 429 || result.status >= 500
                    if (!retryable || attempt == maxAttempts) {
                        return slug(result.body) ?: "http-${result.status}"
                    }
                    delay(backoff(attempt, result.retryAfterSeconds))
                }
                is RawResult.Failed -> {
                    if (attempt == maxAttempts) return "offline"
                    delay(backoff(attempt, null))
                }
            }
        }
        return "retries-exhausted"
    }

    private suspend fun finish(session: InitResponse, sha256: String): UploadOutcome {
        val body = "{\"sessionId\":${quote(session.sessionId)},\"sha256\":${quote(sha256)}}"
        val answered =
            api.postJsonRaw("/api/upload/complete", body) as? RawResult.Answered
                ?: return UploadOutcome.Failed("offline")
        return if (answered.status == 200) UploadOutcome.Done(session.nodeId)
        else UploadOutcome.Failed(slug(answered.body) ?: "http-${answered.status}")
    }

    /** The server names its own failures; surfacing `http-409` instead loses that. */
    private fun slug(body: String): String? =
        runCatching { json.decodeFromString<Map<String, String>>(body)["error"] }.getOrNull()

    private fun backoff(attempt: Int, retryAfterSeconds: Long?): Long =
        if (retryAfterSeconds != null && retryAfterSeconds > 0) retryAfterSeconds * 1_000
        else (1L shl attempt) * 250
}

/**
 * Fills [buffer] as far as the stream allows.
 *
 * `InputStream.read` is free to return fewer bytes than asked for, and a
 * content-provider stream routinely does. Treating one short read as the end of
 * the file is how a chunked upload silently sends a truncated chunk — which the
 * server then rejects for a size mismatch, or worse accepts as the final chunk.
 */
private fun InputStream.readFully(buffer: ByteArray): Int {
    var filled = 0
    while (filled < buffer.size) {
        val read = read(buffer, filled, buffer.size - filled)
        if (read < 0) break
        filled += read
    }
    return filled
}

private fun ByteArray.hex(): String {
    val out = StringBuilder(size * 2)
    for (byte in this) {
        val value = byte.toInt() and 0xff
        out.append("0123456789abcdef"[value ushr 4])
        out.append("0123456789abcdef"[value and 0x0f])
    }
    return out.toString()
}

/** Minimal JSON string escaping — filenames carry quotes and backslashes. */
private fun quote(raw: String): String {
    val out = StringBuilder(raw.length + 2)
    out.append('"')
    for (character in raw) {
        when (character) {
            '"' -> out.append("\\\"")
            '\\' -> out.append("\\\\")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            else ->
                if (character < ' ') out.append("\\u%04x".format(character.code))
                else out.append(character)
        }
    }
    out.append('"')
    return out.toString()
}
