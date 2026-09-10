package `in`.binkgo.atria.mail

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** The only thing that starts a mail sync. */
object MailSyncScheduler {

    private val network =
        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /**
     * Every fifteen minutes, which is as often as WorkManager will run
     * anything periodic — and, conveniently, about as fresh as mail needs to
     * be when the alternative is a push channel Atria has no server to hold
     * open.
     *
     * Contacts sync daily and mail does not, because they change at different
     * rates: an address book changes a few times a year, an inbox a few times
     * an hour. The system still coalesces these into its own maintenance
     * windows, so the real interval on a dozing phone is longer, which is the
     * right trade for a battery.
     *
     * KEEP, so calling this on every app start leaves the existing schedule
     * alone rather than pushing the next run fifteen minutes further out each
     * time the app is opened.
     */
    fun ensurePeriodic(context: Context) {
        val request =
            PeriodicWorkRequestBuilder<MailSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(network)
                .build()

        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(
                MailSyncWorker.PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
    }

    /**
     * Pull-to-refresh, on its own unique name so it never disturbs the
     * schedule.
     *
     * REPLACE rather than KEEP: a pull-to-refresh is an explicit request for
     * mail *now*, and dropping it as a duplicate of a background run already
     * in flight would leave the user staring at an unchanged list having just
     * asked for a change.
     */
    fun syncNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<MailSyncWorker>().setConstraints(network).build()

        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(MailSyncWorker.UNIQUE_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    /** Stops mail sync entirely, schedule included. */
    fun cancel(context: Context) {
        val manager = WorkManager.getInstance(context.applicationContext)
        manager.cancelUniqueWork(MailSyncWorker.UNIQUE_NAME)
        manager.cancelUniqueWork(MailSyncWorker.PERIODIC_NAME)
    }
}
