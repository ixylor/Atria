package `in`.binkgo.vdrive.backup

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import `in`.binkgo.vdrive.AppGraph
import `in`.binkgo.vdrive.media.LocalMedia

/**
 * Drains the backup queue, and keeps draining it with the app closed.
 *
 * A `CoroutineWorker` rather than a bare foreground `Service` because
 * WorkManager already owns the four things this needs and none of them are
 * interesting to write again: waiting for a network, backing off a retry,
 * surviving a crash, and coming back after a reboot.
 *
 * Being stopped part-way through is a normal event here, not an error. Android
 * 15 caps `dataSync` foreground services at roughly six hours per 24, and the
 * system may stop the work sooner under memory pressure. Nothing special
 * handles that: [BackupQueue] is durable and `/api/upload/init` resumes a
 * part-sent file from its `receivedIndices`, so the recovery path is identical
 * to the one process death already takes.
 */
class BackupWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val queue = AppGraph.backupQueue(context)
        val progress = AppGraph.backupProgress()
        val api = AppGraph.api(context)
        // Never build an ApiClient here: AppGraph's is the one holding the
        // cookie jar, and a fresh client would be signed out.
        val uploader = ChunkedUploader(api, context.contentResolver)
        val previews = PreviewMaker(api, context.contentResolver)

        BackupNotifications.ensureChannel(context)
        queue.hydrate()
        // Nothing can be uploading before this run starts, so anything claiming
        // to be is the residue of a killed process. Without this the queue
        // stalls behind an entry no lookup will ever return.
        queue.recoverStranded()

        var retryNeeded = false
        try {
            while (true) {
                val entry = queue.nextQueued() ?: break
                val media = entry.toLocalMedia()

                queue.markUploading(entry.mediaId)
                val remaining = queue.entries.value.count { it.status == QueueStatus.Queued }
                setForegroundSafely(entry.name, remaining, 0f)

                // Android silently drops notification updates posted too
                // rapidly, so the shade is only redrawn when the whole
                // percentage actually changes. In-app progress has no such
                // limit and gets every callback.
                var shownPercent = -1

                val outcome =
                    uploader.upload(media) { fraction ->
                        progress.publish(entry.mediaId, fraction)

                        val percent = (fraction.coerceIn(0f, 1f) * 100).toInt()
                        if (percent != shownPercent) {
                            shownPercent = percent
                            BackupNotifications.update(context, entry.name, remaining, fraction)
                        }
                    }

                when (outcome) {
                    // The server already had it. Same outcome as a fresh upload
                    // from the user's point of view, so it gets the same tick.
                    UploadOutcome.AlreadyThere -> queue.markDone(entry.mediaId)

                    is UploadOutcome.Done -> {
                        // Best effort, and deliberately after the file is safe:
                        // a missing preview costs a placeholder tile, never a
                        // backup.
                        runCatching { previews.attach(outcome.nodeId, media) }
                            .onFailure { Log.w(TAG, "preview failed for ${entry.name}", it) }
                        queue.markDone(entry.mediaId)
                    }

                    is UploadOutcome.Failed ->
                        if (BackupOutcome.shouldRetry(outcome.code, entry.attempts)) {
                            queue.markRetryable(entry.mediaId)
                            retryNeeded = true
                            // Stop the whole drain rather than continue. When
                            // the cause is no signal or a lapsed session, every
                            // remaining item would fail the same way and burn
                            // its attempt counter on one outage.
                            break
                        } else {
                            // Either the file itself is the problem, or a
                            // retryable one has now used up its attempts. Both
                            // are things the user has to be shown: one
                            // unreadable file must not stop the queue, and an
                            // item retrying invisibly forever looks like a
                            // stall rather than a failure.
                            queue.markFailed(entry.mediaId, outcome.code)
                        }
                }
            }
        } finally {
            // In a finally so a cancelled worker cannot strand a progress bar
            // in the UI for an upload that is no longer running.
            progress.clear()
        }

        return if (retryNeeded) Result.retry() else Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        foregroundInfo(applicationContext, "Starting…", 0, 0f)

    /**
     * A denied notification permission is not a reason to stop backing up.
     *
     * Checked up front rather than only caught, because the interesting failure
     * is not catchable here: the promotion happens inside WorkManager's own
     * service on the main thread, so an exception it raises kills the process
     * instead of surfacing in this coroutine. Not asking is the only reliable
     * way to not be killed.
     *
     * Without the promotion the work still runs — it just stops when the system
     * reclaims the process, which is recoverable, unlike a crash.
     */
    private suspend fun setForegroundSafely(name: String, remaining: Int, fraction: Float) {
        if (!NotificationManagerCompat.from(applicationContext).areNotificationsEnabled()) {
            return
        }
        runCatching { setForeground(foregroundInfo(applicationContext, name, remaining, fraction)) }
            .onFailure { Log.w(TAG, "could not show backup progress", it) }
    }

    private fun foregroundInfo(
        context: Context,
        name: String,
        remaining: Int,
        fraction: Float,
    ): ForegroundInfo {
        val notification = BackupNotifications.progress(context, name, remaining, fraction)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // API 34 refuses a foreground service that does not declare its
            // type. dataSync is ours: a network transfer the user asked for.
            ForegroundInfo(
                BackupNotifications.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(BackupNotifications.NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val UNIQUE_NAME = "backup-drain"
        private const val TAG = "BackupWorker"
    }
}

/**
 * The queue stores primitives so its logic stays testable off-device; the
 * uploader wants a [LocalMedia]. This is the one place the two meet.
 */
internal fun QueueEntry.toLocalMedia(): LocalMedia =
    LocalMedia(
        id = mediaId,
        uri = Uri.parse(uri),
        name = name,
        size = size,
        mimeType = mimeType,
        // Not stored: the uploader never reads it, and MediaStore is the
        // authority on it anyway.
        dateModified = 0,
        isVideo = mimeType.startsWith("video/"),
    )
