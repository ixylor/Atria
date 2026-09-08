package `in`.binkgo.vdrive.backup

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * The only thing that starts a backup run.
 *
 * Callers ask for "keep going" rather than "start now", which is what lets the
 * view model stay ignorant of WorkManager: queueing an item and running the
 * queue are one action from the UI's point of view.
 */
object BackupScheduler {

    /**
     * Stops the run in progress.
     *
     * Cancelling the work cancels the coroutine, which `ChunkedUploader` already
     * cooperates with — it calls `ensureActive()` between chunks, so an
     * in-flight upload stops at a chunk boundary rather than being abandoned
     * mid-request. The chunks already sent stay on the server and a later
     * upload resumes from them, so cancelling costs nothing but the current
     * chunk.
     *
     * This does not empty the queue. The caller decides what should still
     * happen, which is what lets "cancel this one" and "cancel everything" both
     * be built on it.
     */
    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(BackupWorker.UNIQUE_NAME)
    }

    fun ensureRunning(context: Context) {
        val request =
            OneTimeWorkRequestBuilder<BackupWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                // Matches the uploader's own retry curve rather than fighting
                // it: by the time WorkManager retries, ChunkedUploader has
                // already exhausted its per-chunk attempts, so the cause is an
                // outage that needs time rather than another immediate try.
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()

        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                BackupWorker.UNIQUE_NAME,
                // KEEP, not REPLACE. The running worker already drains whatever
                // is in the queue, including items added after it started, so
                // REPLACE would cancel a live upload every time the user tapped
                // another photo.
                ExistingWorkPolicy.KEEP,
                request,
            )
    }
}
