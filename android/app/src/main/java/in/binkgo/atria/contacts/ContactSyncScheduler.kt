package `in`.binkgo.atria.contacts

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** The only thing that starts a contact sync. */
object ContactSyncScheduler {

    private val network =
        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /**
     * Keeps the address book syncing once a day, forever.
     *
     * Daily rather than a `ContentObserver` on `ContactsContract`. An observer
     * would be the obvious choice and is the wrong one here: it fires for every
     * edit — including the storm of them a Google account sync produces on
     * first sign-in — and would turn a quiet archive into a request per typed
     * character. Contacts change a handful of times a year, so a day is the
     * right granularity for something whose purpose is to still have your
     * address book in ten years, not to mirror it within the second.
     *
     * KEEP rather than REPLACE, so calling this on every app start — which is
     * how it is meant to be called — leaves the existing schedule alone instead
     * of resetting its interval and pushing the next run a full day out each
     * time the user opens the app.
     */
    fun ensurePeriodic(context: Context) {
        val request =
            PeriodicWorkRequestBuilder<ContactSyncWorker>(1, TimeUnit.DAYS)
                .setConstraints(network)
                .build()

        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(
                ContactSyncWorker.PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
    }

    /**
     * Syncs now, on its own unique name so it never disturbs the daily
     * schedule.
     *
     * [force] is "Resync everything", and it changes the policy as well as the
     * flag: a REPLACE is what lets the user's explicit request pre-empt an
     * ordinary sync that happens to be in flight. Without it a tap on the
     * button would be silently dropped as a duplicate — the one case where
     * KEEP's usual virtue becomes the bug.
     */
    fun syncNow(context: Context, force: Boolean = false) {
        val request =
            OneTimeWorkRequestBuilder<ContactSyncWorker>()
                .setConstraints(network)
                .setInputData(
                    Data.Builder().putBoolean(ContactSyncWorker.KEY_FORCE, force).build()
                )
                .build()

        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                ContactSyncWorker.UNIQUE_NAME,
                if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request,
            )
    }

    /**
     * Stops contact sync entirely — both the run in progress and the daily
     * schedule, because leaving the periodic work alive would quietly resume
     * syncing an address book the user just asked to stop sending.
     */
    fun cancel(context: Context) {
        val manager = WorkManager.getInstance(context.applicationContext)
        manager.cancelUniqueWork(ContactSyncWorker.UNIQUE_NAME)
        manager.cancelUniqueWork(ContactSyncWorker.PERIODIC_NAME)
    }
}
