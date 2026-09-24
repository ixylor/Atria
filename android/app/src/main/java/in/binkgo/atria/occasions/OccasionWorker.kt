package `in`.binkgo.atria.occasions

import android.content.Context
import android.util.Log
import `in`.binkgo.atria.bills.BillNotifications
import `in`.binkgo.atria.bills.BillsRepository
import `in`.binkgo.atria.bills.BillPayWorker
import kotlinx.coroutines.CancellationException
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.contacts.OccasionsRepository
import `in`.binkgo.atria.vault.DocumentReminders
import java.util.Calendar

/**
 * Asks the server whose day it is, once a day, and says so.
 *
 * The date is computed here rather than on the server because "today" is a
 * local question: a phone in Mumbai and a server in Virginia disagree about it
 * for five and a half hours every day, and a birthday announced on the wrong
 * side of that gap is announced on the wrong day.
 *
 * Like [`in`.binkgo.atria.contacts.ContactSyncWorker] this is a plain
 * `CoroutineWorker` — one small request and at most one notification, which
 * needs none of the foreground-service machinery backup requires.
 */
class OccasionWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    /**
     * Occasions and bills, independently: one failing must not stop the other
     * being announced. Retries if either failed — safe, because occasions are
     * de-duplicated by [NotifiedStore] and the bills notification replaces
     * itself at one id.
     */
    override suspend fun doWork(): Result {
        val context = applicationContext

        val calendar = Calendar.getInstance()
        val today = isoDate(calendar)
        val year = calendar.get(Calendar.YEAR)

        // Independent of birthdays and bills: any one outage makes the job
        // retry without suppressing the other reminders.
        val documentsDone = DocumentReminders.run(context, today)

        val occasionsDone = remindOccasions(context, today, year)
        val billsDone = remindBills(context, today)

        // Offline, or the session has lapsed. A reminder that arrives late in
        // the day is still a reminder; a run that quietly succeeded with no
        // answer would mean it is simply never mentioned.
        return if (documentsDone && occasionsDone && billsDone) Result.success() else Result.retry()
    }

    private suspend fun remindOccasions(context: Context, today: String, year: Int): Boolean {
        val occasions =
            try {
                OccasionsRepository(AppGraph.api(context)).upcoming(days = 0, today = today)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                Log.w(TAG, "could not load occasions", t)
                null
            } ?: return false

        val pending = NotifiedStore.unnotified(context, occasions, year)
        if (pending.isNotEmpty()) {
            OccasionNotifications.notify(context, pending)
            NotifiedStore.markNotified(context, pending, year)
        }
        return true
    }

    /** No de-duplication on purpose: the nag repeats daily while a bill is overdue. */
    private suspend fun remindBills(context: Context, today: String): Boolean {
        val api = AppGraph.api(context)
        val session = BillPayWorker.sessionKey(api) ?: run {
            BillNotifications.cancel(context)
            return true
        }
        val due =
            try {
                BillsRepository(api).due(today = today, within = BILL_WITHIN_DAYS)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Exception) {
                Log.w(TAG, "could not load bills", t)
                null
            } ?: return false

        BillNotifications.notify(context, due, session)
        return true
    }

    companion object {
        const val UNIQUE_NAME = "occasions-daily"

        private const val TAG = "OccasionWorker"
        private const val BILL_WITHIN_DAYS = 3

        /**
         * `java.time.LocalDate` would say this in one call, but it needs API 26
         * and this module's `minSdk` is 24 with no core-library desugaring
         * configured — so the date is assembled from [Calendar] by hand.
         * Formatted here rather than with `SimpleDateFormat` because that class
         * is locale-sensitive: under a Hindi or Thai locale it can render the
         * year in non-Gregorian digits or a different calendar entirely, and
         * the server expects a plain ISO date.
         */
        private fun isoDate(calendar: Calendar): String {
            val year = calendar.get(Calendar.YEAR)
            // Calendar months are zero-based; January is 0.
            val month = calendar.get(Calendar.MONTH) + 1
            val day = calendar.get(Calendar.DAY_OF_MONTH)
            return "%04d-%02d-%02d".format(java.util.Locale.US, year, month, day)
        }
    }
}
