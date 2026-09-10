package `in`.binkgo.atria.mail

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
 * Says that mail worth reading has arrived.
 *
 * Only High importance reaches here, which is the entire point of classifying
 * anything: a notification for every newsletter is what the smart inbox exists
 * to abolish, and one that fires for everything is one the owner turns off.
 *
 * `IMPORTANCE_DEFAULT` and audible, like the occasions channel and unlike
 * backup's. Backup reports on work the user started and already knows about;
 * this is news they have no other way of learning in time to act on it.
 */
object MailNotifications {

    const val NOTIFICATION_ID = 4302
    private const val CHANNEL_ID = "mail"

    /** No-op below API 26, where notification channels do not exist. */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val channel =
            NotificationChannel(CHANNEL_ID, "Important mail", NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    /**
     * Posts unread important mail as a single notification.
     *
     * One notification at a fixed id rather than one per message: five
     * important messages in a morning should not be five things to dismiss,
     * and reusing the id means a later run replaces the summary instead of
     * stacking a second one beside it.
     *
     * Silent on failure, as elsewhere in this app — a notification that cannot
     * be drawn is no reason to fail a worker that did its job.
     */
    fun notify(context: Context, messages: List<MailSummary>) {
        if (messages.isEmpty()) return

        ensureChannel(context)

        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return

        val open =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_MAIL, true),
                // IMMUTABLE is required from API 31 and correct everywhere: the
                // intent carries nothing a recipient should be able to rewrite.
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val builder =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tab_mail)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(open)

        if (messages.size == 1) {
            val message = messages.first()
            builder
                .setContentTitle(message.sender)
                .setContentText(message.subject ?: "(no subject)")
        } else {
            val lines = messages.map { "${it.sender} · ${it.subject ?: "(no subject)"}" }
            builder
                .setContentTitle("${messages.size} important messages")
                .setContentText(lines.first())
                // Collapsed, a notification shows one line; InboxStyle is what
                // lets the expanded form name every sender.
                .setStyle(
                    NotificationCompat.InboxStyle().also { style ->
                        for (line in lines.take(MAX_LINES)) style.addLine(line)
                    }
                )
        }

        runCatching { manager.notify(NOTIFICATION_ID, builder.build()) }
    }

    /** Tells [MainActivity] the user arrived by tapping a mail notification. */
    const val EXTRA_OPEN_MAIL = "open_mail"

    // Beyond this the shade truncates anyway, and the count in the title
    // already says how many there are.
    private const val MAX_LINES = 5
}
