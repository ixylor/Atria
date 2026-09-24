package `in`.binkgo.atria

import android.content.Context
import android.os.SystemClock
import `in`.binkgo.atria.backup.BackupProgress
import `in`.binkgo.atria.backup.BackupQueue
import `in`.binkgo.atria.backup.DataStoreQueueStore
import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.DataStoreCookieStore
import `in`.binkgo.atria.net.PersistentCookieJar
import `in`.binkgo.atria.net.ServerUrl
import `in`.binkgo.atria.net.ServerUrlStore
import java.io.File
import okhttp3.Cache

/**
 * How much disk the HTTP cache may hold.
 *
 * Sized for the things actually worth keeping — contact photos and grid
 * previews, which are tens of kilobytes each and are re-requested constantly —
 * with enough headroom that opening one full-size photograph does not evict
 * every avatar in the address book. File chunks are 4 MiB apiece and will
 * dominate whatever is left; that is fine, because OkHttp evicts least-recently
 * used and the small entries are the ones that keep getting touched.
 */
private const val HTTP_CACHE_BYTES = 96L * 1024 * 1024

/**
 * Hand-rolled rather than a DI framework: the graph is one client and one jar,
 * and a framework would be more moving parts than the thing it wires.
 *
 * The client is a singleton on purpose — two cookie jars would mean two
 * sessions, and the second would silently be anonymous.
 */
object AppGraph {
    @Volatile private var api: ApiClient? = null
    @Volatile private var queue: BackupQueue? = null
    @Volatile private var progress: BackupProgress? = null
    /** Process-memory only. Killing the app always locks the vault. */
    val vaultLock =
        `in`.binkgo.atria.vault.VaultLock(clock = { SystemClock.elapsedRealtime() })

    fun api(context: Context): ApiClient =
        api
            ?: synchronized(this) {
                api
                    ?: ApiClient(
                            // A saved override wins over the build default, so
                            // an IDE build cannot silently send the app back to
                            // the emulator address.
                            baseUrl =
                                ServerUrl.resolve(
                                    override = ServerUrlStore.read(context.applicationContext)
                                ),
                            cookieJar =
                                PersistentCookieJar(
                                    DataStoreCookieStore(context.applicationContext),
                                ),
                            cache = httpCache(context.applicationContext),
                        )
                        .also { api = it }
            }

    /**
     * The HTTP cache directory, or null if it cannot be made.
     *
     * In `cacheDir` rather than `filesDir` because these bytes are all
     * re-fetchable: Android is free to delete the lot when the device runs
     * short of space, and losing them costs a round trip, not data.
     *
     * Returns null rather than throwing when the directory cannot be created.
     * A device with no writable cache is a device that should still run the
     * app slowly, not one that crashes on launch.
     */
    private fun httpCache(context: Context): Cache? {
        val dir = File(context.cacheDir, "http")
        if (!dir.exists() && !dir.mkdirs()) return null
        return Cache(dir, HTTP_CACHE_BYTES)
    }

    /**
     * Singletons for the same reason the client is one: `BackupWorker` and
     * `GalleryViewModel` must see the same queue and the same progress. Two
     * instances would mean the grid reporting on work nobody is doing, and a
     * worker draining a queue the UI cannot see.
     */
    fun backupQueue(context: Context): BackupQueue =
        queue
            ?: synchronized(this) {
                queue
                    ?: BackupQueue(DataStoreQueueStore(context.applicationContext)).also {
                        queue = it
                    }
            }

    fun backupProgress(): BackupProgress =
        progress ?: synchronized(this) { progress ?: BackupProgress().also { progress = it } }

    /**
     * Persists a new server address and repoints the live client at it.
     *
     * Both halves matter: without the write the change dies with the process,
     * and without the repoint the running app keeps talking to the old host
     * until it is killed.
     */
    fun setServerUrl(context: Context, url: String) {
        val resolved = ServerUrl.resolve(override = url)
        ServerUrlStore.write(context.applicationContext, resolved)
        api(context).repoint(resolved)
    }

    /** Falls back to whatever the build was compiled with. */
    fun resetServerUrl(context: Context) {
        ServerUrlStore.clear(context.applicationContext)
        api(context).repoint(ServerUrl.resolve(override = null))
    }
}
