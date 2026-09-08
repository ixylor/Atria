package `in`.binkgo.vdrive.ui

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Day sections, shared by the camera roll and the v-drive grid.
 *
 * The grouping itself is pure and the label is not, so only the grouping is
 * asserted on here — [dayLabel] delegates to `DateUtils`, which needs a device.
 * What matters and is testable is that order survives and that items landing on
 * the same day end up together.
 */
class DaySectionsTest {

    private val day = 24L * 60 * 60 * 1000

    private fun at(millis: Long) = millis

    @Test
    fun `keeps items from one day in a single section`() {
        val sections = groupByDay(listOf(at(1000), at(2000), at(3000)), millisOf = { it }) { "same-day" }

        assertEquals(1, sections.size)
        assertEquals(listOf(1000L, 2000L, 3000L), sections.getValue("same-day"))
    }

    @Test
    fun `keeps sections in the order the items arrived`() {
        var call = 0
        val labels = listOf("Today", "Yesterday", "2 days ago")

        val sections = groupByDay(listOf(at(3), at(2), at(1)), millisOf = { it }) { labels[call++] }

        assertEquals(listOf("Today", "Yesterday", "2 days ago"), sections.keys.toList())
    }

    /**
     * A plain map would scatter the sections. The list arrives newest-first and
     * the grid must render it that way.
     */
    @Test
    fun `regroups items that return to an earlier day without reordering sections`() {
        val labels = listOf("Today", "Yesterday", "Today")
        var call = 0

        val sections = groupByDay(listOf(at(10), at(20), at(30)), millisOf = { it }) { labels[call++] }

        assertEquals(listOf("Today", "Yesterday"), sections.keys.toList())
        assertEquals(listOf(10L, 30L), sections.getValue("Today"))
    }

    @Test
    fun `an empty list has no sections`() {
        assertTrue(groupByDay(emptyList<Long>(), millisOf = { it }) { "x" }.isEmpty())
    }

    // --- ISO parsing -----------------------------------------------------

    /**
     * The server sends `Date.toISOString()`, which is always UTC with exactly
     * three fractional digits. Parsing has to be independent of the device's
     * time zone, or the same photo lands on different days on two phones.
     */
    @Test
    fun `parses the ISO form the server actually sends`() {
        val millis = isoToMillis("2026-09-08T10:00:00.000Z")

        // Cross-checked against Date.parse("2026-09-08T10:00:00.000Z") in Node,
        // which is the very call that produces these strings server-side.
        assertEquals(1788861600000L, millis)
    }

    @Test
    fun `parses independently of the device time zone`() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
            val kolkata = isoToMillis("2026-09-08T10:00:00.000Z")
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val utc = isoToMillis("2026-09-08T10:00:00.000Z")

            assertEquals(utc, kolkata)
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun `midnight and end of day stay one day apart`() {
        val start = isoToMillis("2026-09-08T00:00:00.000Z")!!
        val next = isoToMillis("2026-09-09T00:00:00.000Z")!!

        assertEquals(day, next - start)
    }

    /** A malformed stamp must not crash a grid; the caller falls back. */
    @Test
    fun `answers null rather than throwing on nonsense`() {
        assertNull(isoToMillis("not a date"))
        assertNull(isoToMillis(""))
        assertNull(isoToMillis("2026-09-08"))
    }
}
