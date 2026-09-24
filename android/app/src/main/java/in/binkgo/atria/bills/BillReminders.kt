package `in`.binkgo.atria.bills

/**
 * What the daily bills notification should say — decided here, with no
 * Android in it, so the wording is JVM-tested.
 *
 * [openBillId] is set for a single bill (a tap opens its pay dialog) and null
 * for several (a tap opens the Money tab). [markPaid] is set only for a single
 * bill with an expected amount: "Mark paid" posts that amount without asking,
 * which is only honest when there is an amount to post.
 */
data class BillReminder(
    val title: String,
    val lines: List<String>,
    val openBillId: String?,
    val markPaid: Bill?,
)

object BillReminders {
    fun plan(bills: List<Bill>): BillReminder? {
        // The endpoint also serves Today, which shows the full three-day window.
        // Notifications only interrupt three days before, on the day, and overdue.
        val pending = bills.filter {
            !it.isDone && it.nextDueOn != null &&
                it.daysAway?.let { days -> days <= 0 || days == 3 } == true
        }
        if (pending.isEmpty()) return null

        if (pending.size == 1) {
            val bill = pending.single()
            return BillReminder(
                title = BillText.headline(bill),
                lines = emptyList(),
                openBillId = bill.id,
                markPaid = bill.takeIf { it.amountMinor != null },
            )
        }

        return BillReminder(
            title = "${pending.size} bills need attention",
            lines = pending.map(BillText::headline),
            openBillId = null,
            markPaid = null,
        )
    }
}
