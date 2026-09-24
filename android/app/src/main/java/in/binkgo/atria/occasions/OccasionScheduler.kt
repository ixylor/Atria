package `in`.binkgo.atria.occasions

import android.content.Context
import `in`.binkgo.atria.bills.BillNotifications
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** The only thing that schedules the daily occasions check. */
object OccasionScheduler {

    /** Morning, but not so early it beats the user out of bed. */
    private const val HOUR_OF_DAY = 9

    /**
     * Runs the occasions check every day, aiming at 09:00 local time.
     *
     * Aiming, not promising. WorkManager cannot fire at an exact moment — it
     * batches deferrable work, and Doze can hold a job until the device next
     * wakes — so the initial delay below moves the *window* to the morning
     * rather than scheduling an appointment. In practice the notification
     * arrives some time after nine; on a phone left untouched in a drawer it
     * may be hours after.
     *
     * That is the right trade for a birthday. Firing at an exact time now means
     * `AlarmManager.setExactAndAllowWhileIdle` and, since API 31,
     * `SCHEDULE_EXACT_ALARM` — a permission the Play Store polices for alarm
     * clocks and calendar events, which this is not. Asking the owner to grant
     * a special permission so a reminder lands at 09:00 sharp instead of 09:40
     * is a worse app than one that is occasionally late, and being late is
     * harmless here: the day is the unit, not the minute, and [NotifiedStore]
     * makes sure a late run still notifies exactly once.
     *
     * The one-day period is what keeps it near nine over time — the delay only
     * places the first run, and each subsequent one is scheduled a day from the
     * last, so the hour drifts later only as far as the system's own lateness
     * accumulates.
     */
    fun ensureDaily(context: Context) {
        OccasionNotifications.ensureChannel(context)
        `in`.binkgo.atria.vault.VaultNotifications.ensureChannel(context)
        BillNotifications.ensureChannel(context)

        val request =
            PeriodicWorkRequestBuilder<OccasionWorker>(1, TimeUnit.DAYS)
                .setConstraints(
                    // The worker's first act is a request, so without a network
                    // it could only return retry. Better to not wake at all.
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .setInitialDelay(millisUntilNextNine(), TimeUnit.MILLISECONDS)
                .build()

        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(
                OccasionWorker.UNIQUE_NAME,
                // KEEP, so calling this on every app start does not reset the
                // schedule — REPLACE would recompute the delay each time and,
                // for a user who opens the app every evening, push the run past
                // nine forever.
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
    }

    /**
     * Time from now until the next 09:00 local.
     *
     * Built from [Calendar] rather than `java.time` because `minSdk` is 24 and
     * this module does not enable core-library desugaring. Rolling the day
     * forward with `add` rather than by adding 24 hours of milliseconds keeps
     * it correct across a daylight-saving change, where a day is 23 or 25
     * hours.
     */
    private fun millisUntilNextNine(): Long {
        val now = Calendar.getInstance()

        val target =
            (now.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, HOUR_OF_DAY)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

        // Nine has already passed today, so the first run is tomorrow's. Never
        // a negative delay, which WorkManager would reject.
        if (!target.after(now)) target.add(Calendar.DAY_OF_YEAR, 1)

        return target.timeInMillis - now.timeInMillis
    }

    /**
     * Stops the reminders. The [NotifiedStore] record is deliberately left
     * alone: if the user turns them back on later today, they should not be
     * told again about a birthday they were already told about this morning.
     */
    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(OccasionWorker.UNIQUE_NAME)
    }
}
