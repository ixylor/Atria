package `in`.binkgo.atria.ui.money

import `in`.binkgo.atria.bills.AmountField
import `in`.binkgo.atria.bills.Bill
import `in`.binkgo.atria.bills.BillInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyStateTest {
    @Test
    fun `invalid dates repeats and overlong text cannot be submitted`() {
        val draft = BillDraft(name = "Rent", firstDueOn = "2026-09-05")
        assertFalse(draft.copy(firstDueOn = "2026-02-30").canSave)
        assertFalse(draft.copy(firstDueOn = "2026/09/05").canSave)
        assertFalse(draft.copy(firstDueOn = "0000-09-05").canSave)
        assertFalse(draft.copy(repeat = "weekly").canSave)
        assertFalse(draft.copy(name = "a".repeat(201)).canSave)
        assertFalse(draft.copy(notes = "a".repeat(10_001)).canSave)
        assertTrue(draft.copy(firstDueOn = "2028-02-29").canSave)
        val pay = PayDraft.start(bill("rent"), "2026-09-24")!!
        assertFalse(pay.copy(paidOn = "2026-02-29").canConfirm)
        assertFalse(pay.copy(note = "a".repeat(501)).canConfirm)
    }

    private fun bill(id: String, status: String = "due", daysAway: Int? = 3, amountMinor: Long? = 100_000) =
        Bill(
            id = id,
            name = id.replaceFirstChar { it.uppercase() },
            amountMinor = amountMinor,
            repeat = if (status == "done") "once" else "monthly",
            firstDueOn = "2026-09-05",
            status = status,
            nextDueOn = if (status == "done") null else "2026-09-27",
            daysAway = if (status == "done") null else daysAway,
        )

    @Test
    fun `due soon is overdue plus the next seven days`() {
        val state =
            MoneyUiState(
                bills = listOf(bill("late", "overdue", -2), bill("week", daysAway = 7), bill("later", daysAway = 8), bill("gone", "done")),
            )
        assertEquals(listOf("late", "week"), state.dueSoon.map { it.id })
    }

    @Test
    fun `all bills leaves out paid one-offs, which are listed under paid`() {
        val state = MoneyUiState(bills = listOf(bill("rent"), bill("laptop", "done"), bill("gym", "overdue", -1)))
        assertEquals(listOf("Gym", "Rent"), state.active.map { it.name })
        assertEquals(listOf("laptop"), state.paid.map { it.id })
    }

    @Test
    fun `empty only once the server has answered`() {
        assertFalse(MoneyUiState().isEmpty)
        assertTrue(MoneyUiState(loadedOnce = true).isEmpty)
        assertFalse(MoneyUiState(loadedOnce = true, error = "Couldn't reach Atria").isEmpty)
    }

    @Test
    fun `a draft needs a name and a readable amount, and may leave the amount blank`() {
        val draft = BillDraft(name = "  Power  ", amount = "", firstDueOn = "2026-10-12", notes = "  ")
        assertTrue(draft.canSave)
        assertEquals(
            BillInput(name = "Power", amountMinor = null, repeat = "monthly", firstDueOn = "2026-10-12", notes = null),
            draft.toInput(),
        )
        assertFalse(draft.copy(name = "   ").canSave)
        assertFalse(draft.copy(amount = "abc").canSave)
        assertNull(draft.copy(amount = "abc").toInput())
        assertEquals(1_500_000L, draft.copy(amount = "15,000").toInput()?.amountMinor)
    }

    @Test
    fun `editing a bill prefills every field`() {
        val draft = BillDraft.from(bill("rent", amountMinor = 1_500_050).copy(notes = "Mr Rao"))
        assertEquals("rent", draft.id)
        assertEquals("15000.50", draft.amount)
        assertEquals("Mr Rao", draft.notes)
        assertFalse(draft.isNew)
    }

    @Test
    fun `paying starts from the expected amount and today, and needs an amount`() {
        val pay = PayDraft.start(bill("rent", amountMinor = 1_500_000), today = "2026-09-24")!!
        assertEquals("15000", pay.amount)
        assertEquals("2026-09-24", pay.paidOn)
        assertEquals("2026-09-27", pay.dueOn)
        assertTrue(pay.canConfirm)
        assertEquals(AmountField.Blank, PayDraft.start(bill("power", amountMinor = null), "2026-09-24")!!.amountField)
        assertFalse(PayDraft.start(bill("power", amountMinor = null), "2026-09-24")!!.canConfirm)
        assertFalse(pay.copy(saving = true).canConfirm)
        assertFalse(pay.copy(error = PayDraft.ALREADY_PAID).canConfirm)
        assertNull(PayDraft.start(bill("laptop", "done"), "2026-09-24"))
    }
}
