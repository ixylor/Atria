package `in`.binkgo.atria.occasions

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
import `in`.binkgo.atria.contacts.Occasion

/**
 * The one notification that says whose day it is.
 *
 * Unlike the backup channel, this one is `IMPORTANCE_DEFAULT` and makes a
 * sound. The two are opposites on the only axis that matters: backup's
 * notification is a status readout for work the user started themselves and
 * already knows about, so interrupting them with it would be rude. This one is
 * news — a fact about the day that the user has no other way of learning, and
 * which is worthless if noticed at midnight. A birthday reminder that arrives
 * silently is a birthday missed, so it is allowed to ask for attention once.
 */
object OccasionNotifications {

    const val NOTIFICATION_ID = 4301
    private const val CHANNEL_ID = "occasions"

    /** No-op below API 26, where notification channels do not exist. */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val channel =
            NotificationChannel(
                CHANNEL_ID,
                "Birthdays and dates",
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    /**
     * Posts today's occasions as a single notification.
     *
     * One notification rather than one per person, and always at the same id.
     * A family with three birthdays in a week should not get three separate
     * items to dismiss, and reusing the id means a second run on the same day
     * replaces the first rather than stacking a duplicate beside it.
     *
     * Tapping it opens the wish screen for the first occasion — the one the
     * title names, and, on a multi-occasion day, the first line of the
     * expanded list. The others that day are one switcher chip away from
     * there rather than each getting their own notification or extra.
     *
     * Silent on failure, for the same reason the backup notification is: a
     * notification that cannot be drawn — permission denied, channel blocked,
     * the shade full — is not a reason to fail a worker that did its job.
     */
    fun notify(context: Context, occasions: List<Occasion>) {
        if (occasions.isEmpty()) return

        ensureChannel(context)

        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return

        // Tapping the notification opens the wish screen straight away, for
        // the first occasion of the day — the one the title (and, expanded,
        // the top line) is actually about. Any others are reachable from
        // there via the switcher chips, so there is no need to pick one intent
        // per person.
        val first = occasions.first()
        val contentIntent =
            Intent(context, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_WISH_CONTACT, first.contactId)
                putExtra(MainActivity.EXTRA_WISH_KIND, first.kind)
                putExtra(MainActivity.EXTRA_WISH_LABEL, first.label)
                // SINGLE_TOP so a tap while the app is already open is routed
                // through onNewIntent instead of a second instance; CLEAR_TOP
                // so it lands on top of whatever screen was showing rather
                // than stacking behind it.
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        val open =
            PendingIntent.getActivity(
                context,
                0,
                contentIntent,
                // IMMUTABLE is required from API 31 and correct everywhere: the
                // intent carries nothing a recipient should be able to rewrite.
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val builder =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tab_you)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(open)

        if (occasions.size == 1) {
            // The whole message fits in the title, so there is nothing useful
            // to put underneath it — a second line repeating the name would
            // only make the notification taller.
            builder.setContentTitle(headline(occasions.first()))
        } else {
            val lines = occasions.map(::headline)
            builder
                .setContentTitle("${occasions.size} occasions today")
                // Collapsed, a notification shows one line; InboxStyle is what
                // lets the expanded form name everyone rather than making the
                // user open the app to find out who.
                .setContentText(lines.joinToString(" · "))
                .setStyle(
                    NotificationCompat.InboxStyle().also { style ->
                        for (line in lines) style.addLine(line)
                    }
                )
        }

        runCatching { manager.notify(NOTIFICATION_ID, builder.build()) }
    }

    /**
     * The age is the part a reminder is actually for — knowing it is Asha's
     * birthday is half the message; knowing she is turning 36 is what tells you
     * whether to call or to make a fuss. It is only shown when the server knows
     * the year, which for a yearless birthday it does not.
     */
    private fun headline(occasion: Occasion): String {
        val name = occasion.displayName
        return when {
            occasion.kind == "birthday" && occasion.turningAge != null ->
                "$name turns ${occasion.turningAge} today"
            occasion.kind == "birthday" -> "$name's birthday today"
            occasion.kind == "anniversary" -> "$name's anniversary today"
            // A custom date the user labelled themselves; their own word for it
            // beats anything this file could invent.
            !occasion.label.isNullOrBlank() -> "$name · ${occasion.label} today"
            else -> "$name today"
        }
    }
}
