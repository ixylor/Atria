package `in`.binkgo.atria.vault

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Decoding (and, for uploads, re-encoding) the vault's images, always sized down first. */
object VaultImages {
    /**
     * Decodes at no more than [maxEdge] on the long side.
     *
     * ImageDecoder on API 28+ because it applies the EXIF orientation, which
     * matters for a licence photographed sideways. BitmapFactory below that,
     * subsampled. Software allocation, because a hardware bitmap cannot be
     * re-compressed. Null for anything it cannot read, never a throw.
     */
    fun decode(bytes: ByteArray, maxEdge: Int): Bitmap? =
        runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) {
                        decoder,
                        info,
                        _ ->
                        val longest = maxOf(info.size.width, info.size.height)
                        if (longest > maxEdge) {
                            val ratio = maxEdge.toFloat() / longest
                            decoder.setTargetSize(
                                (info.size.width * ratio).toInt().coerceAtLeast(1),
                                (info.size.height * ratio).toInt().coerceAtLeast(1),
                            )
                        }
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                } else {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
                    BitmapFactory.decodeByteArray(
                        bytes,
                        0,
                        bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                }
            }
            .getOrNull()

    class Encoded(val bytes: ByteArray, val width: Int, val height: Int)

    /** The small JPEG a list tile shows, under the server's 100 KB cap, or null (then the tile shows a badge). */
    fun preview(bytes: ByteArray): Encoded? {
        val bitmap = decode(bytes, VaultUploadRules.PREVIEW_EDGE) ?: return null
        return try {
            compressUnder(bitmap, VaultUploadRules.MAX_PREVIEW_BYTES, startQuality = 85, minQuality = 40)
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Re-encodes an over-size image as JPEG until it fits [maxBytes]. It tries
     * a long edge that still reads fine print first, then smaller ones. Null
     * when nothing fits, which for a photo of a card should never happen.
     */
    fun shrinkToFit(bytes: ByteArray, maxBytes: Int): Encoded? {
        for (edge in intArrayOf(3000, 2200, 1600)) {
            val bitmap = decode(bytes, edge) ?: return null
            try {
                compressUnder(bitmap, maxBytes, startQuality = 85, minQuality = 55)?.let { return it }
            } finally {
                bitmap.recycle()
            }
        }
        return null
    }

    /** Width and height without decoding pixels. */
    fun dimensions(bytes: ByteArray): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth to bounds.outHeight else null
    }

    private fun compressUnder(bitmap: Bitmap, maxBytes: Int, startQuality: Int, minQuality: Int): Encoded? {
        var quality = startQuality
        while (quality >= minQuality) {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            val encoded = out.toByteArray()
            if (encoded.size <= maxBytes) return Encoded(encoded, bitmap.width, bitmap.height)
            quality -= 10
        }
        return null
    }
}
