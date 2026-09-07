package `in`.binkgo.vdrive.backup

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Size
import `in`.binkgo.vdrive.media.LocalMedia
import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.RawResult
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Builds the one small JPEG that makes a grid tile cheap, and posts it to
 * `/api/upload/preview`.
 *
 * The ceilings come from `lib/upload/rules.ts` and are product decisions rather
 * than platform limits: 100 KB keeps a screenful of tiles to a couple of
 * megabytes, and a 512 px long edge is enough for a retina tile.
 *
 * The server never decodes the image — decoding untrusted image data is exactly
 * the risk that design avoids — so the client reports the dimensions it
 * actually rendered at, via the `w` and `h` query parameters.
 *
 * A failed preview is not a failed backup. The file is already stored and
 * verified by the time this runs; a missing preview only costs the grid a
 * placeholder, so every failure here is swallowed.
 */
class PreviewMaker(
    private val api: ApiClient,
    private val resolver: ContentResolver,
) {
    private companion object {
        const val MAX_BYTES = 100 * 1024
        const val MAX_EDGE = 512
        const val MIN_QUALITY = 40
    }

    /** True if a preview was stored. Never throws. */
    suspend fun attach(nodeId: String, media: LocalMedia): Boolean =
        withContext(Dispatchers.IO) {
            val bitmap = runCatching { decode(media) }.getOrNull() ?: return@withContext false
            try {
                val scaled = scaleToFit(bitmap)
                val bytes = compressUnderCap(scaled) ?: return@withContext false
                val path =
                    "/api/upload/preview?node=$nodeId&w=${scaled.width}&h=${scaled.height}"
                val result = api.postBytes(path, bytes)
                (result as? RawResult.Answered)?.status in 200..299
            } catch (_: Throwable) {
                // Decoding and scaling arbitrary device media can fail in ways
                // that are not exceptions we can enumerate — a truncated file,
                // an unsupported codec, an OOM on a huge panorama.
                false
            } finally {
                bitmap.recycle()
            }
        }

    private fun decode(media: LocalMedia): Bitmap? {
        // API 29+ has one call that handles both images and video frames and
        // returns something already near thumbnail size, which avoids decoding
        // a 50-megapixel photo at full resolution just to shrink it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { resolver.loadThumbnail(media.uri, Size(MAX_EDGE, MAX_EDGE), null) }
                .getOrNull()
                ?.let { return it }
        }

        return if (media.isVideo) decodeVideoFrame(media) else decodeImage(media)
    }

    private fun decodeImage(media: LocalMedia): Bitmap? {
        // Two passes: measure, then decode subsampled. A single full-resolution
        // decode of a modern phone photo is tens of megabytes of heap for an
        // image about to be shrunk to 512 px.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(media.uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (
            bounds.outWidth / (sample * 2) >= MAX_EDGE && bounds.outHeight / (sample * 2) >= MAX_EDGE
        ) {
            sample *= 2
        }

        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return resolver.openInputStream(media.uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }

    private fun decodeVideoFrame(media: LocalMedia): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(resolver.openFileDescriptor(media.uri, "r")?.fileDescriptor)
            retriever.frameAtTime
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun scaleToFit(bitmap: Bitmap): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= MAX_EDGE) return bitmap
        val ratio = MAX_EDGE.toFloat() / longest
        val width = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val height = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    /**
     * Steps quality down until the JPEG fits the byte cap.
     *
     * Null rather than a too-large preview: the server enforces the same cap
     * and would answer 413, so sending it anyway just wastes the upload.
     */
    private fun compressUnderCap(bitmap: Bitmap): ByteArray? {
        var quality = 85
        while (quality >= MIN_QUALITY) {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            val bytes = out.toByteArray()
            if (bytes.size <= MAX_BYTES) return bytes
            quality -= 15
        }
        return null
    }
}
