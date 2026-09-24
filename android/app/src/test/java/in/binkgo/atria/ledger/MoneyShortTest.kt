package `in`.binkgo.atria.ledger

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class MoneyShortTest {
    @Test
    fun `headlines retain paise and only omit whole rupee fractions`() {
        assertEquals("₹15,000", Money.formatShort(1_500_000))
        assertEquals("₹1,250.50", Money.formatShort(125_050))
        assertEquals("₹0.07", Money.formatShort(7))
        assertEquals("-₹12", Money.formatShort(-1_200))
        assertEquals("CHF 12", Money.formatShort(1_200, "CHF"))
    }

    @Test
    fun `fraction digits remain consistent with whole digits in every phone locale`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar"))
            assertEquals("₹15,000", Money.formatShort(1_500_000))
            assertEquals("₹1,250.50", Money.formatShort(125_050))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
