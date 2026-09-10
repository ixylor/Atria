package `in`.binkgo.atria.contacts

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import kotlinx.coroutines.flow.first

private val Context.deviceIdDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "device_id")

private val DEVICE_ID = stringPreferencesKey("device_id")

/**
 * This install's half of every contact `sourceKey`.
 *
 * A random UUID rather than `ANDROID_ID` or anything else the phone already
 * knows about itself, for two reasons that both matter:
 *
 * No device identifier leaves the phone. The id travels to the server inside
 * every `sourceKey`, and a value derived from the hardware would make the
 * archive a place where a real identifier is stored — for no gain, since
 * nothing on either side ever needs to know *which* phone this is, only that it
 * is consistently the same one.
 *
 * A second phone must add contacts, not collide with the first. The server's
 * lookup key is `"${deviceId}:${lookupKey}"`, and Android's lookup keys are
 * only unique within one device's provider. Two phones sharing an id would
 * have their address books overwrite each other row by row; two random ids
 * means the second phone's contacts arrive as their own, and the owner can
 * merge them by hand if they want to.
 *
 * Minted on first read and then never changed — a new id would orphan every
 * contact this install has already synced, and the next sync would re-create
 * the whole address book as duplicates.
 */
object DeviceIdStore {

    suspend fun get(context: Context): String {
        val store = context.applicationContext.deviceIdDataStore

        store.data.first()[DEVICE_ID]?.takeIf { it.isNotEmpty() }?.let { return it }

        // `edit` is atomic, so two concurrent first-reads cannot each write
        // their own id: the second one runs after the first and finds it.
        return store
            .edit { prefs ->
                if (prefs[DEVICE_ID].isNullOrEmpty()) {
                    prefs[DEVICE_ID] = UUID.randomUUID().toString()
                }
            }[DEVICE_ID]!!
    }
}
