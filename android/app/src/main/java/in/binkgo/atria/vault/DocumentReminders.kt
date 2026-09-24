package `in`.binkgo.atria.vault

import android.content.Context
import android.util.Log
import `in`.binkgo.atria.AppGraph

/**
 * The vault's part of the daily 9 o'clock run: ask what is expiring, post what
 * is due today and not yet posted, remember it.
 *
 * @return false when the server could not be asked, so the worker can retry.
 * A retry repeats nothing that was already posted.
 */
object DocumentReminders {
    /** The first milestone is 90 days out. */
    private const val WINDOW_DAYS = 90
    private const val TAG = "DocumentReminders"

    suspend fun run(context: Context, today: String): Boolean {
        val report =
            try {
                VaultRepository(AppGraph.api(context)).expiring(today, WINDOW_DAYS)
            } catch (t: Throwable) {
                Log.w(TAG, "could not load expiring documents", t)
                null
            } ?: return false

        val due = DocumentReminderPlan.due(report.documents, DocumentNotifiedStore.sent(context))
        if (due.isNotEmpty()) VaultNotifications.notify(context, due)
        DocumentNotifiedStore.record(context, due.mapNotNull(DocumentReminderPlan::key), report.documents)
        return true
    }
}
