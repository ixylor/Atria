package `in`.binkgo.vdrive

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache

/**
 * Supplies the process-wide Coil loader.
 *
 * This class exists for one reason: Coil does not register optional decoders on
 * its own, so without `VideoFrameDecoder` here every video tile in the gallery
 * silently renders as a blank placeholder — Coil sees bytes it has no decoder
 * for and simply fails the request.
 */
class VDriveApp : Application(), ImageLoaderFactory {

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components { add(VideoFrameDecoder.Factory()) }
            // The app's own client, so remote thumbnails travel with the
            // session cookie. Coil's default client has no jar and every
            // /api/files/*/preview would come back 401.
            .okHttpClient { AppGraph.api(this).http }
            // A grid scrolls back and forth over the same tiles constantly, so
            // the caches are what stop it re-decoding on every pass. The disk
            // cache matters more than usual here: decoding a video frame is far
            // more expensive than decoding a JPEG, and it survives a relaunch.
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("media_thumbnails"))
                    .maxSizeBytes(96L * 1024 * 1024)
                    .build()
            }
            .build()
}
