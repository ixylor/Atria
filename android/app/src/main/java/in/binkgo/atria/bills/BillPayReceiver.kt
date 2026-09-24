package `in`.binkgo.atria.bills

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * The notification's "Mark paid" button.
 *
 * A receiver only hands the work to [BillPayWorker]: `onReceive` must return
 * within seconds on the main thread, and a network call there is exactly what
 * the system kills. Not exported, so only this app's own PendingIntent reaches it.
 */
class BillPayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val billId = intent.getStringExtra(EXTRA_BILL_ID) ?: return
        val dueOn = intent.getStringExtra(EXTRA_DUE_ON) ?: return
        val amount = intent.getLongExtra(EXTRA_AMOUNT, 0L).takeIf { it > 0 } ?: return
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
        val session = intent.getStringExtra(EXTRA_SESSION) ?: return
        BillPayWorker.enqueue(context, billId, dueOn, amount, name, session)
    }

    companion object {
        const val ACTION = "in.binkgo.atria.action.MARK_BILL_PAID"
        const val EXTRA_BILL_ID = "bill_id"
        const val EXTRA_DUE_ON = "due_on"
        const val EXTRA_AMOUNT = "amount_minor"
        const val EXTRA_NAME = "name"
        const val EXTRA_SESSION = "session"
    }
}
