package `in`.binkgo.atria.bills

import org.junit.Assert.assertEquals
import org.junit.Test

class BillTextTest {
    private fun bill(status: String = "due", daysAway: Int? = 3, amountMinor: Long? = 1_500_000) =
        Bill(
            id = "b1",
            name = "Rent",
            amountMinor = amountMinor,
            repeat = "monthly",
            firstDueOn = "2026-09-05",
            status = status,
            nextDueOn = if (status == "done") null else "2026-09-27",
            daysAway = if (status == "done") null else daysAway,
        )

    @Test
    fun `headlines match the spec`() {
        assertEquals("Rent ₹15,000 due in 3 days", BillText.headline(bill(daysAway = 3)))
        assertEquals("Rent ₹15,000 due today", BillText.headline(bill(daysAway = 0)))
        assertEquals("Rent ₹15,000 overdue by 2 days", BillText.headline(bill("overdue", -2)))
    }

    @Test
    fun `singular days and tomorrow read naturally`() {
        assertEquals("Rent ₹15,000 due tomorrow", BillText.headline(bill(daysAway = 1)))
        assertEquals("Rent ₹15,000 overdue by 1 day", BillText.headline(bill("overdue", -1)))
    }

    @Test
    fun `a varying bill has no amount in its headline`() {
        assertEquals("Rent due in 3 days", BillText.headline(bill(amountMinor = null)))
    }

    @Test
    fun `the row line is capitalised`() {
        assertEquals("Due in 3 days", BillText.whenLine(bill()))
        assertEquals("Overdue by 2 days", BillText.whenLine(bill("overdue", -2)))
        assertEquals("Paid", BillText.whenLine(bill("done")))
    }

    @Test
    fun `repeat labels`() {
        assertEquals("Every month", BillText.repeatLabel("monthly"))
        assertEquals("Every year", BillText.repeatLabel("yearly"))
        assertEquals("Once", BillText.repeatLabel("once"))
    }
}
