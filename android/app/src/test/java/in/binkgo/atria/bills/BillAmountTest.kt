package `in`.binkgo.atria.bills

import org.junit.Assert.assertEquals
import org.junit.Test

/** What a person types in the amount box, read strictly. */
class BillAmountTest {
    @Test
    fun `blank means the amount varies`() {
        assertEquals(AmountField.Blank, BillAmount.parse(""))
        assertEquals(AmountField.Blank, BillAmount.parse("   "))
    }

    @Test
    fun `reads plain, grouped and rupee-prefixed amounts`() {
        assertEquals(AmountField.Valid(1_500_000), BillAmount.parse("15000"))
        assertEquals(AmountField.Valid(1_500_000), BillAmount.parse("15,000"))
        assertEquals(AmountField.Valid(1_500_050), BillAmount.parse("₹15,000.50"))
        assertEquals(AmountField.Valid(49_900), BillAmount.parse(" ₹ 499 "))
        assertEquals(AmountField.Valid(125_050), BillAmount.parse("1250.5"))
    }

    @Test
    fun `refuses zero, negatives, junk and fractions of a paisa`() {
        // A lone ₹ is Invalid, not Blank: the person started typing an amount.
        for (bad in listOf("0", "0.00", "-5", "abc", "1.005", "12.5.0", "₹")) {
            assertEquals(bad, AmountField.Invalid, BillAmount.parse(bad))
        }
    }

    @Test
    fun `accepts up to ten to the twelve paise and no more`() {
        assertEquals(AmountField.Valid(1_000_000_000_000), BillAmount.parse("10000000000"))
        assertEquals(AmountField.Invalid, BillAmount.parse("10000000000.01"))
    }

    @Test
    fun `prefills the field without grouping so it is easy to edit`() {
        assertEquals("", BillAmount.toField(null))
        assertEquals("15000", BillAmount.toField(1_500_000))
        assertEquals("1250.50", BillAmount.toField(125_050))
        assertEquals("0.07", BillAmount.toField(7))
    }

    @Test
    fun `a prefilled amount reads back as the same amount`() {
        for (minor in listOf(1L, 7L, 125_050L, 1_500_000L, 1_000_000_000_000L)) {
            assertEquals(AmountField.Valid(minor), BillAmount.parse(BillAmount.toField(minor)))
        }
    }
}
