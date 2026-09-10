package `in`.binkgo.atria.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The only real arithmetic on the ledger side, and the one place a rounding
 * mistake turns into a wrong number about somebody's money.
 *
 * Worth testing without a device precisely because [Money] refuses to touch
 * Android: the failures that matter here are about parsing what a person typed
 * and printing it back, and neither needs a `Context`.
 */
class MoneyTest {

    @Test
    fun `formats a fractional amount`() {
        assertEquals("₹1,250.50", Money.format(125_050))
    }

    @Test
    fun `formats a whole amount with the two decimal places still shown`() {
        assertEquals("₹1,250.00", Money.format(125_000))
    }

    /** Plain thousands, not the Indian lakh grouping — see [Money.format]. */
    @Test
    fun `groups thousands`() {
        assertEquals("₹1,234,567.89", Money.format(123_456_789))
    }

    @Test
    fun `formats small amounts without grouping`() {
        assertEquals("₹5.00", Money.format(500))
        assertEquals("₹0.07", Money.format(7))
    }

    @Test
    fun `formats zero`() {
        assertEquals("₹0.00", Money.format(0))
    }

    @Test
    fun `formats a negative amount with the sign before the symbol`() {
        assertEquals("-₹1,250.50", Money.format(-125_050))
    }

    @Test
    fun `uses the code when the currency has no known symbol`() {
        assertEquals("CHF 12.00", Money.format(1_200, "CHF"))
    }

    @Test
    fun `parses a grouped amount`() {
        assertEquals(125_050L, Money.parseMinor("1,250.50"))
    }

    @Test
    fun `parses one decimal place as tenths of a unit`() {
        assertEquals(125_050L, Money.parseMinor("1250.5"))
    }

    @Test
    fun `parses a whole number`() {
        assertEquals(125_000L, Money.parseMinor("1250"))
    }

    @Test
    fun `parses zero and ignores surrounding space`() {
        assertEquals(0L, Money.parseMinor("0"))
        assertEquals(1_250L, Money.parseMinor("  12.50  "))
    }

    @Test
    fun `rejects junk`() {
        assertNull(Money.parseMinor(""))
        assertNull(Money.parseMinor("abc"))
        assertNull(Money.parseMinor("₹12.50"))
        assertNull(Money.parseMinor("12.5.0"))
        assertNull(Money.parseMinor("1,2500"))
    }

    @Test
    fun `rejects a negative amount, because direction is a choice and not a sign`() {
        assertNull(Money.parseMinor("-12.50"))
    }

    @Test
    fun `rejects more than two decimal places rather than rounding them away`() {
        assertNull(Money.parseMinor("10.005"))
        assertNull(Money.parseMinor("1.234"))
    }

    @Test
    fun `round-trips a typed amount back to the same text`() {
        val typed = "1,250.50"
        val minor = Money.parseMinor(typed)!!
        assertEquals("₹$typed", Money.format(minor))
        assertEquals(minor, Money.parseMinor(Money.format(minor).removePrefix("₹")))
    }
}
