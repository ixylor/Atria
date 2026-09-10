package `in`.binkgo.atria.mail

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The date handling, which is the part of the inbox most likely to be quietly
 * wrong: a mis-parse puts every message at the epoch, and nothing on screen
 * says so.
 */
class MailDatesTest {

    private fun at(local: String): java.util.Date =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(local)!!

    @Test
    fun `parses the form the server sends`() {
        val parsed = MailDates.parse("2026-09-10T10:30:00.000Z")

        assertNotNull(parsed)
        val utc = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        utc.timeZone = TimeZone.getTimeZone("UTC")
        assertEquals("2026-09-10 10:30", utc.format(parsed!!))
    }

    @Test
    fun `parses a timestamp with no milliseconds`() {
        // Not hypothetical: a value round-tripped through Postgres can lose
        // them, and without this every such message would sit at the epoch.
        assertNotNull(MailDates.parse("2026-09-10T10:30:00Z"))
    }

    @Test
    fun `returns null for something unparseable rather than the epoch`() {
        assertNull(MailDates.parse("not a date"))
    }

    @Test
    fun `shows a time for a message from today`() {
        val label = MailDates.listLabel(isoOf("2026-09-10 09:15"), at("2026-09-10 18:00"))

        assertTrue(label, label.contains(":"))
    }

    @Test
    fun `shows a weekday earlier in the week`() {
        val label = MailDates.listLabel(isoOf("2026-09-08 09:15"), at("2026-09-10 18:00"))

        // A weekday name, not a time and not a date.
        assertTrue(label, !label.contains(":") && !label.any { it.isDigit() })
    }

    @Test
    fun `shows a date without the year inside this year`() {
        val label = MailDates.listLabel(isoOf("2026-02-03 09:15"), at("2026-09-10 18:00"))

        assertTrue(label, label.contains("Feb"))
        assertTrue(label, !label.contains("2026"))
    }

    @Test
    fun `shows the year for an older message`() {
        // On an archive going back years this is the only thing separating two
        // rows that otherwise read identically.
        val label = MailDates.listLabel(isoOf("2024-02-03 09:15"), at("2026-09-10 18:00"))

        assertTrue(label, label.contains("2024"))
    }

    @Test
    fun `is empty rather than crashing on a bad timestamp`() {
        assertEquals("", MailDates.listLabel("nonsense"))
    }

    @Test
    fun `falls back to the raw value in the detail label`() {
        assertEquals("nonsense", MailDates.detailLabel("nonsense"))
    }

    /** Local wall-clock time expressed as the UTC instant the server would send. */
    private fun isoOf(local: String): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(at(local))
    }
}

class CategoryLabelTest {

    @Test
    fun `renders the enum's underscore as human text`() {
        assertEquals("Spam-ish", categoryLabel("spam_ish"))
    }

    @Test
    fun `capitalises the ordinary ones`() {
        assertEquals("Finance", categoryLabel("finance"))
    }

    @Test
    fun `has nothing to show for an unclassified message`() {
        assertNull(categoryLabel(null))
    }
}
