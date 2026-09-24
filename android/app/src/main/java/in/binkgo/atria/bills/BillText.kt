package `in`.binkgo.atria.bills

import `in`.binkgo.atria.ledger.Money

/**
 * The words for a bill's state — one place, so the Money tab, Today and the
 * notification all say "overdue by 2 days" the same way.
 */
object BillText {
    /** Lower-case, for the middle of a sentence: "due in 3 days". */
    fun phrase(bill: Bill): String {
        val away = bill.daysAway
        return when {
            bill.isDone -> "paid"
            away == null -> "due"
            away < 0 -> "overdue by ${days(-away)}"
            away == 0 -> "due today"
            away == 1 -> "due tomorrow"
            else -> "due in ${days(away)}"
        }
    }

    /** For a row's second line: "Due in 3 days". */
    fun whenLine(bill: Bill): String = phrase(bill).replaceFirstChar { it.uppercase() }

    /** "Rent ₹15,000 due in 3 days" — the spec's notification title. */
    fun headline(bill: Bill): String =
        listOfNotNull(bill.name, bill.amountMinor?.let { Money.formatShort(it, bill.currency) }, phrase(bill))
            .joinToString(" ")

    fun repeatLabel(repeat: String): String =
        when (repeat) {
            "monthly" -> "Every month"
            "yearly" -> "Every year"
            else -> "Once"
        }

    private fun days(n: Int): String = if (n == 1) "1 day" else "$n days"
}
