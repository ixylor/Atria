package `in`.binkgo.atria.ui.money

import `in`.binkgo.atria.bills.AmountField
import `in`.binkgo.atria.bills.Bill
import `in`.binkgo.atria.bills.BillAmount
import `in`.binkgo.atria.bills.BillInput
import `in`.binkgo.atria.bills.BillPayment
import `in`.binkgo.atria.bills.MonthSummary
import `in`.binkgo.atria.ledger.BalanceTotal
import `in`.binkgo.atria.ui.calendar.isoFromUtcMillis
import `in`.binkgo.atria.ui.calendar.utcMillisOf

/** The existing calendar parser is lenient; a round trip rejects impossible dates. */
private fun validBillDate(date: String): Boolean =
    Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(date) &&
        date.take(4) != "0000" &&
        utcMillisOf(date)?.let { isoFromUtcMillis(it) == date } == true

/** The bill form, as typed. Plain data with no Android in it, so it is JVM-tested. */
data class BillDraft(
    val id: String? = null,
    val name: String = "",
    val amount: String = "",
    val repeat: String = "monthly",
    val firstDueOn: String,
    val notes: String = "",
) {
    val isNew: Boolean
        get() = id == null

    val amountField: AmountField
        get() = BillAmount.parse(amount)

    val canSave: Boolean
        get() =
            name.trim().length in 1..MAX_NAME &&
                amountField !is AmountField.Invalid &&
                repeat in setOf("monthly", "yearly", "once") &&
                validBillDate(firstDueOn) &&
                notes.length <= MAX_NOTES

    /** Null while the form cannot be saved. Blank amount → null ("varies"). */
    fun toInput(): BillInput? {
        if (!canSave) return null
        return BillInput(
            name = name.trim(),
            amountMinor = (amountField as? AmountField.Valid)?.minor,
            repeat = repeat,
            firstDueOn = firstDueOn,
            notes = notes.trim().ifEmpty { null },
        )
    }

    companion object {
        const val MAX_NAME = 200
        const val MAX_NOTES = 10_000

        fun from(bill: Bill): BillDraft =
            BillDraft(
                id = bill.id,
                name = bill.name,
                amount = BillAmount.toField(bill.amountMinor),
                repeat = bill.repeat,
                firstDueOn = bill.firstDueOn,
                notes = bill.notes.orEmpty(),
            )
    }
}

/**
 * The pay dialog. [dueOn] is fixed — the occurrence being paid, the bill's
 * `nextDueOn` — while amount, paid date and note are editable.
 */
data class PayDraft(
    val bill: Bill,
    val dueOn: String,
    val amount: String,
    val paidOn: String,
    val note: String = "",
    val saving: Boolean = false,
    val error: String? = null,
) {
    val amountField: AmountField
        get() = BillAmount.parse(amount)

    val alreadyPaid: Boolean
        get() = error == ALREADY_PAID

    /** Disabled while saving, and once the server has said it is already paid. */
    val canConfirm: Boolean
        get() = !saving && !alreadyPaid && amountField is AmountField.Valid &&
            validBillDate(paidOn) && validBillDate(dueOn) && note.length <= MAX_NOTE

    companion object {
        const val MAX_NOTE = 500
        const val ALREADY_PAID = "Already marked paid"

        /** Null for a bill with nothing left to pay (a paid one-off). */
        fun start(bill: Bill, today: String): PayDraft? =
            bill.nextDueOn?.let { dueOn ->
                PayDraft(bill = bill, dueOn = dueOn, amount = BillAmount.toField(bill.amountMinor), paidOn = today)
            }
    }
}

/** One bill opened, with its history. [payments] null until loaded, or on failure. */
data class BillDetail(
    val bill: Bill,
    val payments: List<BillPayment>? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

data class MoneyUiState(
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val error: String? = null,
    val today: String = "",
    val bills: List<Bill> = emptyList(),
    val month: MonthSummary? = null,
    val udhar: List<BalanceTotal> = emptyList(),
    val udharLoaded: Boolean = false,
    val udharError: String? = null,
    val detail: BillDetail? = null,
    val draft: BillDraft? = null,
    val saving: Boolean = false,
    val pay: PayDraft? = null,
    val message: String? = null,
) {
    /** What needs doing: everything overdue and what falls due in the next week. */
    val dueSoon: List<Bill>
        get() = bills.filter { it.isOverdue || (it.status == "due" && (it.daysAway ?: Int.MAX_VALUE) <= DUE_SOON_DAYS) }

    /** Every bill still running, alphabetically — a directory, not a to-do list. */
    val active: List<Bill>
        get() = bills.filter { !it.isDone }.sortedBy { it.name.lowercase() }

    /** Paid one-offs. They stay listed, as the spec asks, under their own heading. */
    val paid: List<Bill>
        get() = bills.filter { it.isDone }

    /** Only once the server has answered — an outage must not look like "no bills". */
    val isEmpty: Boolean
        get() = loadedOnce && error == null && bills.isEmpty()

    private companion object {
        const val DUE_SOON_DAYS = 7
    }
}
