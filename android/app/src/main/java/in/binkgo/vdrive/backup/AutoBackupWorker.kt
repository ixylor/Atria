package `in`.binkgo.vdrive.backup

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import `in`.binkgo.vdrive.AppGraph
import `in`.binkgo.vdrive.drive.ManifestRepository
import `in`.binkgo.vdrive.media.MediaStoreRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

/**
 * Finds photos the user never asked to upload, and asks for them.
 *
 * Separate from [BackupWorker], which drains the queue. This one only *fills*
 * it and then asks the drainer to run. Keeping the two apart means an
 * automatic sweep and a hand-picked selection travel the identical path from
 * the queue onward — there is no second uploader to keep in step.
 *
 * A periodic worker rather than a MediaStore `ContentObserver`: an observer
 * only lives as long as the process, and the photos worth catching are the
 * ones taken while the app is closed.
 */
class AutoBackupWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val settings = AutoBackupStore(context).settings.first()
        // Cheap exit for the common case. The worker stays scheduled while
        // switched off so turning it back on needs no rescheduling.
        if (!settings.enabled || settings.folderIds.isEmpty()) return Result.success()

        val queue = AppGraph.backupQueue(context)
        queue.hydrate()

        val manifest = ManifestRepository(AppGraph.api(context))
        val entries = manifest.entries()
        // Null means the manifest read failed. Stopping is the safe answer: no
        // index means nothing looks backed up, and this worker would queue the
        // user's entire library over their mobile data.
        if (entries == null) {
            Log.w(TAG, "skipping sweep: manifest unavailable")
            return Result.retry()
        }
        val index = BackupIndex.from(entries)

        val mediaStore = MediaStoreRepository(context)
        val queued = queue.entries.value.map { it.mediaId }.toSet()

        var enqueued = 0
        for (folderId in settings.folderIds) {
            val candidates = mediaStore.allIn(folderId)

            val plan =
                planAutoBackup(
                    candidates =
                        candidates.map {
                            BackupCandidate(
                                id = it.id,
                                bucketId = folderId,
                                name = it.name,
                                size = it.size,
                            )
                        },
                    settings = settings,
                    isBackedUp = { index.isBackedUp(it.name, it.size) },
                    isQueued = { it.id in queued },
                )

            val byId = candidates.associateBy { it.id }
            for (candidate in plan) {
                val media = byId[candidate.id] ?: continue
                queue.enqueue(
                    mediaId = media.id,
                    uri = media.uri.toString(),
                    name = media.name,
                    size = media.size,
                    mimeType = media.mimeType,
                )
                enqueued++
            }
        }

        if (enqueued > 0) {
            Log.i(TAG, "auto backup queued $enqueued item(s)")
            // The drainer inherits the user's network choice, so a Wi-Fi-only
            // setting is honoured by the run that actually spends the data.
            BackupScheduler.ensureRunning(context, settings.requiredNetwork)
        }

        return Result.success()
    }

    companion object {
        private const val TAG = "AutoBackupWorker"
        const val UNIQUE_NAME = "auto-backup-sweep"

        /**
         * Fifteen minutes is WorkManager's floor for periodic work, and the
         * system will space runs out further than that on its own. The sweep
         * is cheap when there is nothing to do — one settings read and, at
         * most, one manifest fetch.
         *
         * The constraint here is only about *this* sweep, which reads the
         * manifest. The uploads it schedules carry the user's own choice.
         */
        fun ensureScheduled(context: Context) {
            val request =
                PeriodicWorkRequestBuilder<AutoBackupWorker>(6, TimeUnit.HOURS)
                    .setConstraints(
                        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                    )
                    .build()

            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(
                    UNIQUE_NAME,
                    // KEEP, so opening the app does not reset the interval and
                    // push the next sweep six hours out every time.
                    ExistingPeriodicWorkPolicy.KEEP,
                    request,
                )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_NAME)
        }
    }
}
