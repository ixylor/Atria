package `in`.binkgo.atria.occasions

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import `in`.binkgo.atria.contacts.Occasion
import kotlinx.coroutines.flow.first

private val Context.notifiedDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "occasions_notified")

private val NOTIFIED = stringSetPreferencesKey("notified")

/**
 * Remembers which occasions this phone has already announced.
 *
 * Local rather than server-side, and that is the point rather than an
 * expedient. Having been told is a property of a device, not of the archive: if
 * the owner adds a tablet, it should get its own reminder on the day, and it
 * would not if the phone had already marked the birthday as delivered for
 * everyone.
 *
 * It is also what stops a second run buzzing twice. WorkManager makes no
 * promise about running a periodic job exactly once a day — a reboot, a
 * constraint that lapses and returns, or a `syncNow` can all put a second run
 * inside the same day — and without this the user would get the same birthday
 * announced again an hour later.
 *
 * Keyed `"<contactId>:<kind>:<year>"`, so the year rolls the record over on its
 * own: next year's birthday is a different key and notifies again, with no
 * expiry pass to write.
 */
object NotifiedStore {

    /** The ones this device has not announced yet, in the order given. */
    suspend fun unnotified(context: Context, occasions: List<Occasion>, year: Int): List<Occasion> {
        if (occasions.isEmpty()) return emptyList()
        val seen = context.applicationContext.notifiedDataStore.data.first()[NOTIFIED].orEmpty()
        return occasions.filter { key(it, year) !in seen }
    }

    /**
     * Written only after the notification has been posted, never before. The
     * failure this ordering chooses is a repeated reminder rather than a
     * missing one, which is the right way round for something whose whole value
     * is arriving on the day.
     */
    suspend fun markNotified(context: Context, occasions: List<Occasion>, year: Int) {
        if (occasions.isEmpty()) return
        context.applicationContext.notifiedDataStore.edit { prefs ->
            prefs[NOTIFIED] = prefs[NOTIFIED].orEmpty() + occasions.map { key(it, year) }
        }
    }

    private fun key(occasion: Occasion, year: Int): String =
        "${occasion.contactId}:${occasion.kind}:$year"
}
