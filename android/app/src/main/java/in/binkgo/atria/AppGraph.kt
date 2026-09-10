package `in`.binkgo.atria

import android.content.Context
import `in`.binkgo.atria.backup.BackupProgress
import `in`.binkgo.atria.backup.BackupQueue
import `in`.binkgo.atria.backup.DataStoreQueueStore
import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.DataStoreCookieStore
import `in`.binkgo.atria.net.PersistentCookieJar
import `in`.binkgo.atria.net.ServerUrl
import `in`.binkgo.atria.net.ServerUrlStore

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
                        )
                        .also { api = it }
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
