package `in`.binkgo.atria.vault

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import `in`.binkgo.atria.MainActivity
import `in`.binkgo.atria.R

/**
 * "Passport (Papa) expires in 30 days."
 *
 * A channel of its own, "Documents", so it can be silenced without silencing
 * birthdays. Private on the lock screen, because the document type and a
 * family member's name are nobody else's business. Tapping it opens the vault,
 * which still asks for the fingerprint.
 */
object VaultNotifications {
    const val NOTIFICATION_ID = 4401
    private const val CHANNEL_ID = "documents"

    /** Distinct from the occasions notification's 0, so FLAG_UPDATE_CURRENT never rewrites that one's extras. */
    private const val REQUEST_CODE = 1

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel =
            NotificationChannel(CHANNEL_ID, "Documents", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Reminders before an ID card or policy expires"
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    fun notify(context: Context, documents: List<ExpiringDocument>) {
        if (documents.isEmpty()) return
        ensureChannel(context)
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return

        val intent =
            Intent(context, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_OPEN_VAULT, true)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        val open =
            PendingIntent.getActivity(
                context,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val lines = documents.map(DocumentReminderPlan::headline)
        val public =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tab_you)
                .setContentTitle("Document reminder")
                .build()
        val builder =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tab_you)
                .setContentTitle(if (documents.size == 1) lines.first() else DocumentReminderPlan.summary(documents.size))
                .setAutoCancel(true)
                .setContentIntent(open)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
        if (documents.size > 1) {
            builder
                .setContentText(lines.joinToString(" Â· "))
                .setStyle(NotificationCompat.InboxStyle().also { style -> lines.forEach(style::addLine) })
        }

        runCatching { manager.notify(NOTIFICATION_ID, builder.build()) }
    }
}
