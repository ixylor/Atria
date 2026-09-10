package `in`.binkgo.atria.mail

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

private val Context.mailNotifiedDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "mail_notified")

private val NOTIFIED = stringSetPreferencesKey("notified")

/**
 * Remembers which messages this phone has already announced.
 *
 * Local rather than server-side, for the reason
 * [`in`.binkgo.atria.occasions.NotifiedStore] gives: having been told is a
 * property of a device, not of the archive, so a second device should get its
 * own notification rather than be silenced by the first.
 *
 * It is also what stops the same message buzzing every fifteen minutes.
 * "Unread and important" stays true until the owner opens it, so without this
 * every run would re-announce the same mail indefinitely — which is exactly
 * the behaviour that makes people disable a notification channel.
 */
object MailNotifiedStore {

    /**
     * Trimmed rather than kept forever.
     *
     * The set only exists to suppress repeats, and a message stops being a
     * repeat risk once it has been read. Keeping every id ever notified would
     * grow this file without bound on a mailbox that runs for years.
     */
    private const val MAX_REMEMBERED = 500

    /** The ones this device has not announced yet, in the order given. */
    suspend fun unnotified(context: Context, messages: List<MailSummary>): List<MailSummary> {
        if (messages.isEmpty()) return emptyList()

        val seen = context.applicationContext.mailNotifiedDataStore.data.first()[NOTIFIED].orEmpty()
        return messages.filter { it.id !in seen }
    }

    /**
     * Written only after the notification has been posted, never before. The
     * failure this ordering chooses is a repeated announcement rather than a
     * silent one, which is the right way round for mail the owner is waiting
     * on.
     */
    suspend fun remember(context: Context, ids: List<String>) {
        if (ids.isEmpty()) return

        context.applicationContext.mailNotifiedDataStore.edit { prefs ->
            // A preferences string set is unordered, so which ids the trim
            // drops is arbitrary — this is a bound on the file's size, not an
            // eviction policy. The worst case is one repeated notification for
            // a message that is still unread after five hundred others, which
            // is not worth a second store to order them properly.
            prefs[NOTIFIED] = (prefs[NOTIFIED].orEmpty() + ids).take(MAX_REMEMBERED).toSet()
        }
    }
}
