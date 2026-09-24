package `in`.binkgo.atria.vault

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.documentNotifiedDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "documents_notified")

private val SENT = stringSetPreferencesKey("sent")

/**
 * The (document, expiry, milestone) reminders this phone has already posted.
 * Local for the same reason as the occasions store: having been told is a
 * fact about a device, not about the vault.
 */
object DocumentNotifiedStore {
    suspend fun sent(context: Context): Set<String> =
        context.applicationContext.documentNotifiedDataStore.data.first()[SENT].orEmpty()

    /** Written after posting, never before: a repeated reminder beats a missing one. */
    suspend fun record(context: Context, newKeys: Collection<String>, current: List<ExpiringDocument>) {
        context.applicationContext.documentNotifiedDataStore.edit { prefs ->
            prefs[SENT] = DocumentReminderPlan.prune(prefs[SENT].orEmpty(), current, newKeys)
        }
    }
}
