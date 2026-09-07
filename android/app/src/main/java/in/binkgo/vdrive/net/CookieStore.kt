package `in`.binkgo.vdrive.net

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Where the cookie jar's bytes live.
 *
 * An interface rather than DataStore directly, so the jar's own logic — the
 * part with the domain matching and the expiry rules — is testable on the JVM
 * without an Android context.
 */
interface CookieStore {
    fun load(): String?

    fun save(json: String)
}

private val Context.cookieDataStore: DataStore<Preferences> by preferencesDataStore(name = "cookies")

private val COOKIE_JSON = stringPreferencesKey("cookie_json")

/**
 * Blocking on DataStore is deliberate. OkHttp's `CookieJar` contract is
 * synchronous — it is called on whichever thread is dispatching a request, and
 * that is never the main thread. An asynchronous save would let the process die
 * between "logged in" and "cookie written", which is the one failure this whole
 * class exists to prevent.
 */
class DataStoreCookieStore(private val context: Context) : CookieStore {
    override fun load(): String? = runBlocking {
        context.cookieDataStore.data.first()[COOKIE_JSON]
    }

    override fun save(json: String) {
        runBlocking { context.cookieDataStore.edit { it[COOKIE_JSON] = json } }
    }
}
