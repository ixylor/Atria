package `in`.binkgo.atria.occasions

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.contacts.OccasionsRepository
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

    override suspend fun doWork(): Result {
        val context = applicationContext

        val calendar = Calendar.getInstance()
        val today = isoDate(calendar)
        val year = calendar.get(Calendar.YEAR)

        val occasions =
            try {
                OccasionsRepository(AppGraph.api(context)).upcoming(days = 0, today = today)
            } catch (t: Throwable) {
                Log.w(TAG, "could not load occasions", t)
                return Result.retry()
            }
                // Offline, or the session has lapsed. Retry rather than give
                // up: a reminder that arrives late in the day is still a
                // reminder, and a run that quietly succeeded with no answer
                // would mean the birthday is simply never mentioned. A missed
                // reminder beats a wrong one, but a late one beats both.
                ?: return Result.retry()

        val pending = NotifiedStore.unnotified(context, occasions, year)
        if (pending.isEmpty()) return Result.success()

        OccasionNotifications.notify(context, pending)
        NotifiedStore.markNotified(context, pending, year)

        return Result.success()
    }

    companion object {
        const val UNIQUE_NAME = "occasions-daily"

        private const val TAG = "OccasionWorker"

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
