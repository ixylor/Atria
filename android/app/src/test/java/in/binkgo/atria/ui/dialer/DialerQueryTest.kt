package `in`.binkgo.atria.ui.dialer

import `in`.binkgo.atria.contacts.ContactSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The half of the dialer that can be decided without a server.
 *
 * The search itself is one call to an endpoint that is already tested; what is
 * worth pinning down here is the two judgements this screen makes on its own —
 * whether what has been typed is a number at all, and which of the answers a
 * thumb should land on first.
 */
class DialerQueryTest {

    private fun contact(id: String, name: String, phone: String?) =
        ContactSummary(id = id, displayName = name, phone = phone)

    @Test
    fun `reads a formatted number as dialable`() {
        assertEquals("+91 98765 43210", dialableNumber("  +91 98765 43210  "))
        assertEquals("100", dialableNumber("100"))
    }

    @Test
    fun `refuses a name, and a number with a name in it`() {
        assertNull(dialableNumber("asha"))
        assertNull(dialableNumber("12 Nehru Road"))
    }

    @Test
    fun `refuses fewer digits than anything anyone dials`() {
        assertNull(dialableNumber("1"))
        assertNull(dialableNumber("55"))
    }

    @Test
    fun `matches digits across the punctuation a number is written with`() {
        assertTrue(matchesNumber("+91 98765 43210", "9876543210"))
        assertTrue(matchesNumber("(020) 7946-0018", "79460018"))
        assertFalse(matchesNumber("+91 98765 43210", "12345"))
        assertFalse(matchesNumber(null, "555"))
    }

    @Test
    fun `puts the number that was typed above the names that also matched`() {
        val ranked =
            rankForCalling(
                listOf(
                    contact("a", "Asha", "+91 90000 00001"),
                    contact("b", "Bikram", "+91 98765 43210"),
                ),
                "98765",
            )

        assertEquals(listOf("b", "a"), ranked.map { it.id })
    }

    @Test
    fun `sinks contacts with no number without dropping them`() {
        val ranked =
            rankForCalling(
                listOf(
                    contact("a", "Asha", null),
                    contact("b", "Bikram", "+91 98765 43210"),
                ),
                "as",
            )

        assertEquals(listOf("b", "a"), ranked.map { it.id })
    }

    @Test
    fun `keeps the server's order among equally good matches`() {
        val results =
            listOf(
                contact("a", "Asha", "+91 90000 00001"),
                contact("b", "Bikram", "+91 90000 00002"),
                contact("c", "Chandra", "+91 90000 00003"),
            )

        assertEquals(results, rankForCalling(results, "9000000"))
    }

    @Test
    fun `dials what was typed over what was found`() {
        val results = listOf(contact("a", "Asha", "+91 90000 00001"))

        assertEquals("5550123", callTarget("5550123", results))
        assertEquals("+91 90000 00001", callTarget("asha", results))
        assertNull(callTarget("asha", listOf(contact("a", "Asha", null))))
    }
}
