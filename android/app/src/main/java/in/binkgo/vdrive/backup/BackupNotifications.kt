package `in`.binkgo.vdrive.backup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import `in`.binkgo.vdrive.MainActivity
import `in`.binkgo.vdrive.R

/**
 * The backup run's one notification.
 *
 * It is not decoration: from API 28 a service may only keep running with the
 * app closed while it shows one, so this is the price of backing up in the
 * background and the user's only window onto work they cannot otherwise see.
 */
object BackupNotifications {

    const val NOTIFICATION_ID = 4201
    private const val CHANNEL_ID = "backup"

    /** No-op below API 26, where notification channels do not exist. */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val channel =
            NotificationChannel(
                CHANNEL_ID,
                "Backing up",
                // LOW, not DEFAULT: this is a status readout for work the user
                // started themselves. It must not make a sound every time a
                // photo finishes.
                NotificationManager.IMPORTANCE_LOW,
            )
        channel.setShowBadge(false)
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    /**
     * Redraws the ongoing notification in place.
     *
     * `setForeground` is only called when an item starts, so without this the
     * notification would sit on the first filename at 0% until the whole file
     * finished — which on a large video is minutes of a progress bar that is
     * lying. Posting the same id updates the foreground service's own
     * notification rather than adding a second one.
     *
     * Silent on failure. A notification that cannot be drawn is not a reason to
     * interrupt an upload that is working.
     */
    fun update(context: Context, name: String, remaining: Int, fraction: Float) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        runCatching {
            manager.notify(NOTIFICATION_ID, progress(context, name, remaining, fraction))
        }
    }

    fun progress(context: Context, name: String, remaining: Int, fraction: Float): Notification {
        val open =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                // IMMUTABLE is required from API 31 and correct everywhere: the
                // intent carries nothing a recipient should be able to rewrite.
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val percent = (fraction.coerceIn(0f, 1f) * 100).toInt()
        return NotificationCompat.Builder(context, CHANNEL_ID)
            // The percentage is in the title because the progress bar alone
            // cannot be read from a collapsed notification shade.
            .setContentTitle(
                if (remaining > 0) "Backing up · $percent% · $remaining waiting"
                else "Backing up · $percent%"
            )
            .setContentText(name)
            .setSmallIcon(R.drawable.ic_backup)
            .setProgress(100, (fraction.coerceIn(0f, 1f) * 100).toInt(), false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .build()
    }
}
