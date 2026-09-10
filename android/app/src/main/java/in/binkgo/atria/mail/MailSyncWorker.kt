package `in`.binkgo.atria.mail

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import `in`.binkgo.atria.AppGraph

/**
 * Pulls new mail in and has it sorted, then says so if any of it matters.
 *
 * A plain `CoroutineWorker` like [`in`.binkgo.atria.contacts.ContactSyncWorker]
 * and for the same reason: this is JSON measured in kilobytes, not the
 * gigabytes that earn `BackupWorker` its foreground service and notification.
 *
 * Two drains, in order, because the server keeps them separate: ingest is
 * cheap and must not be held up by the classifier, and a classification
 * failure must not lose mail that is already stored. Each call does one
 * bounded page and says whether more is waiting, so the loops below are the
 * client half of that contract.
 *
 * Both loops are capped. A first connect with "all mail" chosen can be years
 * of messages, and a worker that ran until it finished would be killed by the
 * system long before it did — the cap makes each run a fixed, modest amount of
 * work and lets the next one continue from the cursor the server kept.
 */
class MailSyncWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val repo = MailRepository(AppGraph.api(context))

        // No mailbox connected is success, not failure: there is nothing to do
        // and no amount of retrying will connect one.
        val accounts = repo.accounts() ?: return Result.retry()
        if (accounts.none { it.status == "active" }) return Result.success()

        var ingested = 0
        for (round in 0 until MAX_ROUNDS) {
            val outcome =
                try {
                    repo.sync()
                } catch (t: Throwable) {
                    Log.w(TAG, "sync failed", t)
                    return Result.retry()
                }

            // Null is the server not answering. Nothing was lost — the cursor
            // only moves when a page lands — so a retry redoes exactly this.
            if (outcome == null) return Result.retry()

            ingested += outcome.ingested
            if (outcome.done) break
        }

        for (round in 0 until MAX_ROUNDS) {
            val outcome =
                try {
                    repo.classify()
                } catch (t: Throwable) {
                    Log.w(TAG, "classify failed", t)
                    break
                }

            // A failed classification is not a failed sync: the mail is
            // stored, and the rows stay unclassified for the next run to pick
            // up. Retrying the whole worker would re-ingest for nothing.
            if (outcome == null) break
            if (outcome.done) break
        }

        notifyImportant(context, repo)

        // Success even when nothing arrived: an empty inbox is a correct
        // answer, and a retry would only ask again a minute later.
        Log.i(TAG, "ingested $ingested")
        return Result.success()
    }

    /**
     * Announces unread High-importance mail this device has not mentioned yet.
     *
     * Asked of the server rather than counted from what this run ingested,
     * because a message can become High only once the classifier has seen it —
     * which is often the run *after* the one that fetched it.
     */
    private suspend fun notifyImportant(context: Context, repo: MailRepository) {
        val page =
            try {
                repo.messages(importance = "high", unreadOnly = true)
            } catch (t: Throwable) {
                Log.w(TAG, "could not read important mail", t)
                null
            } ?: return

        val fresh = MailNotifiedStore.unnotified(context, page.messages)
        if (fresh.isEmpty()) return

        MailNotifications.notify(context, fresh)
        MailNotifiedStore.remember(context, fresh.map { it.id })
    }

    companion object {
        const val UNIQUE_NAME = "mail-sync"
        const val PERIODIC_NAME = "mail-sync-periodic"

        /** Pages per run, per drain. See the class note. */
        private const val MAX_ROUNDS = 10
        private const val TAG = "MailSyncWorker"
    }
}
