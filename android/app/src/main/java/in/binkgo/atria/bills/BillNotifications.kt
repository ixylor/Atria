package `in`.binkgo.atria.bills

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import `in`.binkgo.atria.MainActivity
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.R

/**
 * The daily bills notification, on its own "Bills" channel so it can be
 * silenced without silencing birthdays.
 *
 * There is no "already notified" store, unlike occasions: the spec wants the
 * nag to repeat every day while a bill is overdue. One notification at one id,
 * so each day's post — or a same-day retry — replaces the last rather than
 * stacking beside it; and when nothing is due, yesterday's is cancelled.
 */
object BillNotifications {
    const val NOTIFICATION_ID = 4302
    private const val CHANNEL_ID = "bills"

    // Distinct from the occasions notification's request code 0. PendingIntents
    // are matched by Intent equality, which ignores extras, so reusing 0 would
    // let this notification's extras overwrite the birthday one's tap target.
    private const val REQUEST_OPEN = 1
    private const val REQUEST_MARK_PAID = 2

    /** No-op below API 26, where notification channels do not exist. */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(CHANNEL_ID, "Bills", NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    /** Silent on failure, as the occasions notification is. */
    fun notify(context: Context, bills: List<Bill>, session: String? = BillPayWorker.sessionKey(AppGraph.api(context))) {
        if (session == null || BillPayWorker.sessionKey(AppGraph.api(context)) != session) return
        val manager = NotificationManagerCompat.from(context)
        val reminder = BillReminders.plan(bills)
        if (reminder == null) {
            runCatching { manager.cancel(NOTIFICATION_ID) }
            return
        }

        ensureChannel(context)
        if (!manager.areNotificationsEnabled()) return

        val builder =
            base(context, openIntent(context, reminder.openBillId)).setContentTitle(reminder.title)

        if (reminder.lines.isNotEmpty()) {
            builder
                .setContentText(reminder.lines.joinToString(" · "))
                .setStyle(
                    NotificationCompat.InboxStyle().also { style ->
                        for (line in reminder.lines) style.addLine(line)
                    }
                )
        }

        reminder.markPaid?.let { bill ->
            val amount = bill.amountMinor
            val dueOn = bill.nextDueOn
            if (amount != null && dueOn != null) {
                val markPaidIntent =
                    Intent(context, BillPayReceiver::class.java).apply {
                        action = BillPayReceiver.ACTION
                        putExtra(BillPayReceiver.EXTRA_BILL_ID, bill.id)
                        putExtra(BillPayReceiver.EXTRA_DUE_ON, dueOn)
                        putExtra(BillPayReceiver.EXTRA_AMOUNT, amount)
                        putExtra(BillPayReceiver.EXTRA_NAME, bill.name)
                        putExtra(BillPayReceiver.EXTRA_SESSION, session)
                    }
                val pending =
                    PendingIntent.getBroadcast(
                        context,
                        REQUEST_MARK_PAID,
                        markPaidIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                builder.addAction(0, "Mark paid", pending)
            }
        }

        runCatching { manager.notify(NOTIFICATION_ID, builder.build()) }
    }

    /** Replaces the reminder once the Mark paid worker has succeeded. */
    fun markedPaid(context: Context, name: String) = replaceWith(context, "$name marked paid")

    fun couldNotMarkPaid(context: Context, name: String) =
        replaceWith(context, "Couldn't mark $name paid. Open Atria to try again.")

    /** Clear account-specific details when leaving the signed-in app. */
    fun cancel(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }

    private fun replaceWith(context: Context, title: String) {
        val manager = NotificationManagerCompat.from(context)
        ensureChannel(context)
        if (!manager.areNotificationsEnabled()) return
        val builder =
            base(context, openIntent(context, billId = null))
                .setContentTitle(title)
                // An update to a notification already in the shade: no second sound.
                .setOnlyAlertOnce(true)
        runCatching { manager.notify(NOTIFICATION_ID, builder.build()) }
    }

    private fun base(context: Context, content: PendingIntent): NotificationCompat.Builder =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tab_money)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(content)

    /** One bill → its pay dialog; otherwise the Money tab. */
    private fun openIntent(context: Context, billId: String?): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                if (billId != null) putExtra(MainActivity.EXTRA_PAY_BILL, billId)
                else putExtra(MainActivity.EXTRA_OPEN_MONEY, true)
                // As the occasions notification: route through onNewIntent when open.
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        return PendingIntent.getActivity(
            context,
            REQUEST_OPEN,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
