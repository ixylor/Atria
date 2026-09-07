package `in`.binkgo.vdrive

import android.content.Context
import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.DataStoreCookieStore
import `in`.binkgo.vdrive.net.PersistentCookieJar
import `in`.binkgo.vdrive.net.ServerUrl

/**
 * Hand-rolled rather than a DI framework: the graph is one client and one jar,
 * and a framework would be more moving parts than the thing it wires.
 *
 * The client is a singleton on purpose — two cookie jars would mean two
 * sessions, and the second would silently be anonymous.
 */
object AppGraph {
    @Volatile private var api: ApiClient? = null

    fun api(context: Context): ApiClient =
        api
            ?: synchronized(this) {
                api
                    ?: ApiClient(
                            baseUrl = ServerUrl.resolve(override = null),
                            cookieJar =
                                PersistentCookieJar(
                                    DataStoreCookieStore(context.applicationContext),
                                ),
                        )
                        .also { api = it }
            }
}
