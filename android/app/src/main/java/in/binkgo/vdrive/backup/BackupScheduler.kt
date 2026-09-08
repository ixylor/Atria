package `in`.binkgo.vdrive.backup

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The only thing that starts a backup run.
 *
 * Callers ask for "keep going" rather than "start now", which is what lets the
 * view model stay ignorant of WorkManager: queueing an item and running the
 * queue are one action from the UI's point of view.
 */
object BackupScheduler {

    /**
     * Whether no backup run is scheduled, waiting or running.
     *
     * Asked before recovering entries stuck in `Uploading`, because the answer
     * decides whether such an entry is residue from a killed process or an
     * upload that is genuinely in flight right now. Recovering the second kind
     * would reset a live upload's progress to zero in the UI.
     *
     * Blocking `get()` on WorkManager's future, moved off the main thread. The
     * suspending wrapper for this lives in `work-runtime-ktx`, which this
     * project does not depend on for one call.
     */
    suspend fun isIdle(context: Context): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                    WorkManager.getInstance(context.applicationContext)
                        .getWorkInfosForUniqueWork(BackupWorker.UNIQUE_NAME)
                        .get()
                        .none { !it.state.isFinished }
                }
                // If WorkManager cannot say, assume something is running. The
                // cost of being wrong that way is a delayed recovery; the other
                // way it is a live upload knocked back to the start.
                .getOrDefault(false)
        }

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

    /**
     * [network] is the user's Wi-Fi-only choice, translated. It is a
     * parameter rather than a setting read in here so this object stays free
     * of DataStore and can be called from a worker that has already loaded
     * the settings for its own reasons.
     *
     * Note what the constraint does and does not do: WorkManager will not
     * *start* a run on a metered connection under [RequiredNetwork.Unmetered],
     * and stops one that is running if the phone leaves Wi-Fi. Chunks already
     * sent stay on the server, so the resumed run picks up where it left off
     * rather than re-spending the allowance it was protecting.
     */
    fun ensureRunning(context: Context, network: RequiredNetwork = RequiredNetwork.Any) {
        val required =
            when (network) {
                RequiredNetwork.Unmetered -> NetworkType.UNMETERED
                RequiredNetwork.Any -> NetworkType.CONNECTED
            }

        val request =
            OneTimeWorkRequestBuilder<BackupWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(required).build()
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
