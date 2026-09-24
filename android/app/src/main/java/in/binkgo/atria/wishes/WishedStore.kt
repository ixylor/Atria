package `in`.binkgo.atria.wishes

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.wishesDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "wishes_sent")

private val WISHED = stringSetPreferencesKey("wished")

/**
 * Remembers which occasions this phone has already sent a wish for.
 *
 * Local rather than server-side, for the same reason as `NotifiedStore`: a
 * "wished" tick is a fact about this device having sent the message, not
 * about the contact having been wished by the household. It also survives
 * the app being reopened later the same day, so a wish sent from a
 * notification and one sent later from Today don't both show as unsent.
 *
 * Keyed with the year as the last segment, so next year's occasion is a
 * different key and starts unwished on its own — nothing has to expire it.
 */
object WishedStore {

    /** This year's wished keys, in no particular order. */
    suspend fun wished(context: Context, year: Int): Set<String> {
        val all = context.applicationContext.wishesDataStore.data.first()[WISHED].orEmpty()
        return all.filterTo(mutableSetOf()) { it.substringAfterLast('|') == year.toString() }
    }

    /**
     * Records [key] as wished, and drops every stored key from a year other
     * than [year] while it's here — a cheap, ongoing prune instead of a
     * separate cleanup pass, since this is the only place the set is written.
     */
    suspend fun markWished(context: Context, key: String, year: Int) {
        context.applicationContext.wishesDataStore.edit { prefs ->
            val kept =
                prefs[WISHED].orEmpty().filterTo(mutableSetOf()) {
                    it.substringAfterLast('|') == year.toString()
                }
            kept += key
            prefs[WISHED] = kept
        }
    }

    fun key(contactId: String, kind: String, label: String?, year: Int): String =
        "$contactId|$kind|${label.orEmpty()}|$year"
}
