package `in`.binkgo.atria.bills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BillRemindersTest {
    private fun bill(id: String, name: String, daysAway: Int, amountMinor: Long? = 1_500_000, status: String = "due") =
        Bill(
            id = id,
            name = name,
            amountMinor = amountMinor,
            repeat = "monthly",
            firstDueOn = "2026-09-05",
            status = status,
            nextDueOn = if (status == "done") null else "2026-09-27",
            daysAway = if (status == "done") null else daysAway,
        )

    @Test
    fun `nothing due means no notification`() {
        assertNull(BillReminders.plan(emptyList()))
        assertNull(BillReminders.plan(listOf(bill("x", "Laptop", 0, status = "done"))))
    }

    @Test
    fun `only three days before due today and overdue interrupt`() {
        assertNull(BillReminders.plan(listOf(bill("one", "Rent", 1))))
        assertNull(BillReminders.plan(listOf(bill("two", "Rent", 2))))
        assertNull(BillReminders.plan(listOf(bill("later", "Rent", 4))))
        assertEquals("Rent ₹15,000 due today", BillReminders.plan(listOf(bill("now", "Rent", 0)))!!.title)
        assertEquals("Rent ₹15,000 overdue by 1 day", BillReminders.plan(listOf(bill("late", "Rent", -1)))!!.title)
    }

    @Test
    fun `missing due date or distance cannot produce a payment action`() {
        assertNull(BillReminders.plan(listOf(bill("x", "Rent", 0).copy(nextDueOn = null))))
        assertNull(BillReminders.plan(listOf(bill("x", "Rent", 0).copy(daysAway = null))))
    }

    @Test
    fun `one bill with an amount gets its headline and a mark paid action`() {
        val rent = bill("b1", "Rent", 3)
        val plan = BillReminders.plan(listOf(rent))!!
        assertEquals("Rent ₹15,000 due in 3 days", plan.title)
        assertEquals(emptyList<String>(), plan.lines)
        assertEquals("b1", plan.openBillId)
        assertEquals(rent, plan.markPaid)
    }

    @Test
    fun `one bill that varies opens the pay dialog instead of marking paid`() {
        val plan = BillReminders.plan(listOf(bill("b2", "Power", 0, amountMinor = null)))!!
        assertEquals("Power due today", plan.title)
        assertEquals("b2", plan.openBillId)
        assertNull(plan.markPaid)
    }

    @Test
    fun `several bills are one notification with a line each`() {
        val plan =
            BillReminders.plan(
                listOf(bill("a", "Rent", -2, status = "overdue"), bill("b", "Netflix", 0, 64_900), bill("c", "Gym", 3, null))
            )!!
        assertEquals("3 bills need attention", plan.title)
        assertEquals(
            listOf("Rent ₹15,000 overdue by 2 days", "Netflix ₹649 due today", "Gym due in 3 days"),
            plan.lines,
        )
        assertNull(plan.openBillId)
        assertNull(plan.markPaid)
    }
}
