package `in`.binkgo.atria.drive

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import `in`.binkgo.atria.net.ApiClient
import java.io.IOException
import kotlinx.coroutines.runBlocking

/**
 * Feeds Media3 from `GET /api/files/{nodeId}/chunk/{index}`.
 *
 * The endpoint has no Range support and cannot grow any: the bytes live in
 * Telegram as a series of fixed-size messages, and the server can only hand
 * back a whole one. So the unit of transfer is a chunk, and this class is the
 * adapter between that and Media3, which asks for arbitrary byte offsets.
 *
 * It exists because [RemoteMediaRepository.original] — fetch every chunk,
 * concatenate — is fine for a photo and unusable for a video: a 500 MB clip
 * would mean 500 MB of heap and a wait for the last byte before the first
 * frame. Here at most one chunk is resident, and playback starts as soon as
 * the extractor has sniffed the container.
 *
 * Not thread-safe, which matches the contract: Media3 drives a [DataSource]
 * from a single loader thread at a time.
 */
@UnstableApi
class ChunkDataSource(
    private val api: ApiClient,
    /**
     * Injectable purely so tests can work in kilobytes. Production always
     * takes the default — a different value here would silently ask for the
     * wrong chunk index, since the server's chunking is fixed at upload time.
     */
    private val chunkSize: Int = RemoteMediaRepository.CHUNK_SIZE,
) : DataSource {

    private var openUri: Uri? = null
    private var nodeId: String? = null

    /** Absolute offset in the file of the next byte [read] will return. */
    private var position = 0L

    private var bytesRemaining = 0L

    /**
     * The single resident chunk, and which one it is. Kept as a one-entry
     * cache rather than a real one because holding two 4 MiB arrays to serve
     * strictly forward reads buys nothing, and the second one is exactly the
     * heap this class was written to avoid.
     */
    private var heldChunk: ByteArray? = null
    private var heldIndex = -1

    /**
     * Positions the source, and reports how many bytes it will serve from
     * there.
     *
     * This is also how Media3 seeks: it closes and reopens the same instance
     * at the new offset. The held chunk therefore has to survive [close] — see
     * the note there — because a seek within the chunk we already have must
     * not cost a round trip.
     */
    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        val node = nodeIdOf(uri)
        val size =
            uri.getQueryParameter(SIZE_PARAM)?.toLongOrNull()
                ?: throw malformed(uri, "no $SIZE_PARAM")

        // A different file makes the held chunk worthless, and worse than
        // worthless if kept: index 0 of one file is not index 0 of another.
        if (node != nodeId) {
            heldChunk = null
            heldIndex = -1
        }

        nodeId = node
        position = dataSpec.position
        bytesRemaining =
            if (dataSpec.length == C.LENGTH_UNSET.toLong()) (size - position).coerceAtLeast(0)
            else dataSpec.length
        openUri = uri

        // Never C.LENGTH_UNSET: the size travels in the uri, because the
        // caller knows it from the manifest and the chunk endpoint offers no
        // way to discover it.
        return bytesRemaining
    }

    /**
     * Copies out at most what is left of the resident chunk.
     *
     * Deliberately does not loop to fill [length]. A short read is legal — the
     * `DataSource` contract only forbids returning zero — and looping would
     * mean fetching the next chunk before the caller has consumed this one,
     * turning a bounded working set into an unbounded one.
     */
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val chunk = chunkAt((position / chunkSize).toInt())
        val within = (position % chunkSize).toInt()

        // The final chunk is short, so a position past its end is the real end
        // of the file even when `size` in the uri claimed otherwise. Trusting
        // the uri over the bytes would spin forever on a stale manifest.
        if (within >= chunk.size) return C.RESULT_END_OF_INPUT

        val count = minOf(length.toLong(), (chunk.size - within).toLong(), bytesRemaining).toInt()
        System.arraycopy(chunk, within, buffer, offset, count)
        position += count
        bytesRemaining -= count
        return count
    }

    override fun getUri(): Uri? = openUri

    /**
     * Media3 calls [read] on its own loader thread and expects it to block
     * until bytes are available — that thread exists to wait on IO. Bridging
     * with [runBlocking] is therefore not a workaround but the correct shape;
     * [ApiClient.getBytes] already moves the request onto `Dispatchers.IO`, so
     * what blocks here is the loader thread, which is what Media3 wants.
     */
    private fun chunkAt(index: Int): ByteArray {
        heldChunk?.let { if (heldIndex == index) return it }

        // Dropped before the fetch so a failure cannot leave a stale array
        // paired with a new index.
        heldChunk = null
        heldIndex = -1

        val bytes =
            runBlocking { api.getBytes("/api/files/$nodeId/chunk/$index") }
                ?: throw DataSourceException(
                    IOException("chunk $index of $nodeId could not be fetched"),
                    // Media3 surfaces an IOException as a playback error the
                    // UI can show. Returning C.RESULT_END_OF_INPUT instead
                    // would look like a shorter video that played fine.
                    PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                )

        heldChunk = bytes
        heldIndex = index
        return bytes
    }

    /**
     * Ends the current read, but keeps the resident chunk.
     *
     * Retaining it is the point of the class: Media3 closes and reopens
     * constantly while sniffing a container and on every seek, and all of that
     * probing lands in the same chunk. Releasing here would turn each probe
     * into a fresh 4 MiB download and make a video slower to start than
     * downloading it whole.
     *
     * The heap stays bounded at one chunk and dies with this instance — the
     * factory hands out one per playback and nothing outlives the player — so
     * "release on close" would buy no ceiling, only round trips.
     */
    override fun close() {
        openUri = null
        bytesRemaining = 0
    }

    /**
     * A no-op. [TransferListener] exists so Media3's bandwidth meter can size
     * its buffers from observed throughput, and reporting ours would poison
     * that: a chunk served from [heldChunk] transfers megabytes in microseconds
     * and would be measured as an impossibly fast network. Leaving it silent
     * lets the default bandwidth estimate stand.
     */
    override fun addTransferListener(transferListener: TransferListener) = Unit

    private fun nodeIdOf(uri: Uri): String {
        if (uri.scheme != SCHEME || uri.host != HOST) throw malformed(uri, "not an $SCHEME file uri")
        return uri.lastPathSegment?.takeIf { it.isNotEmpty() } ?: throw malformed(uri, "no node id")
    }

    private fun malformed(uri: Uri, why: String) =
        DataSourceException(
            IOException("$uri is not playable: $why"),
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        )

    /** One source per playback; they are cheap and each owns its resident chunk. */
    @UnstableApi
    class Factory(
        private val api: ApiClient,
        private val chunkSize: Int = RemoteMediaRepository.CHUNK_SIZE,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkDataSource(api, chunkSize)
    }

    companion object {
        private const val SCHEME = "atria"
        private const val HOST = "file"
        private const val SIZE_PARAM = "size"

        /**
         * Builds the uri a [MediaItem][androidx.media3.common.MediaItem] carries.
         *
         * A custom scheme rather than the file's real https url, because that
         * url is a lie as far as Media3 is concerned: it answers with one
         * chunk, ignores `Range`, and reports neither the file's length nor
         * `Accept-Ranges`. Handing it to the default HTTP data source would
         * get a video that plays four megabytes and stops, with no way to
         * seek. The scheme is the honest signal that these bytes are only
         * reachable through [ChunkDataSource].
         *
         * The size rides along as a query parameter for the same reason: with
         * no `Content-Length` for the whole file anywhere on the wire, the
         * only place that knows it is the manifest the caller already has.
         */
        fun uriFor(nodeId: String, size: Long): Uri =
            Uri.Builder()
                .scheme(SCHEME)
                .authority(HOST)
                .appendPath(nodeId)
                .appendQueryParameter(SIZE_PARAM, size.toString())
                .build()
    }
}
