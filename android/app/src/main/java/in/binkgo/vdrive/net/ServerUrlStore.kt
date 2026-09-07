package `in`.binkgo.vdrive.net

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

private val Context.serverDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "server")

private val SERVER_URL = stringPreferencesKey("server_url")

/**
 * Remembers which server this install talks to, overriding the build default.
 *
 * This exists because the build default is baked in by `buildConfigField`, so
 * every change of address otherwise needs a reinstall — and worse, a build from
 * the IDE silently reverts it to the emulator's `10.0.2.2`, which a physical
 * device cannot reach. An override that outlives the APK is the fix.
 *
 * Blocking reads, for the same reason [DataStoreCookieStore] blocks: the value
 * is needed while constructing the HTTP client, before any coroutine exists to
 * suspend in.
 */
object ServerUrlStore {

    fun read(context: Context): String? =
        runBlocking { context.serverDataStore.data.first()[SERVER_URL] }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    fun write(context: Context, url: String) {
        runBlocking {
            context.serverDataStore.edit { it[SERVER_URL] = url.trim().trimEnd('/') }
        }
    }

    fun clear(context: Context) {
        runBlocking { context.serverDataStore.edit { it.remove(SERVER_URL) } }
    }
}
