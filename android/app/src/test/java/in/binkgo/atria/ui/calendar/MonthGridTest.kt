package `in`.binkgo.atria.ui.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The month grid, checked against dates a wall calendar can settle.
 *
 * February is over-represented on purpose. Leap years are where every
 * hand-rolled calendar breaks, and this one is hand-rolled because minSdk 24
 * rules out `java.time`.
 */
class MonthGridTest {

    @Test
    fun `a month knows how many days it has`() {
        assertEquals(31, YearMonth(2026, 1).daysIn())
        assertEquals(30, YearMonth(2026, 4).daysIn())
        assertEquals(28, YearMonth(2026, 2).daysIn())
    }

    @Test
    fun `February has 29 days in a leap year and 28 in the century that is not`() {
        assertEquals(29, YearMonth(2024, 2).daysIn())
        assertEquals(29, YearMonth(2000, 2).daysIn())
        // Divisible by four and by a hundred, but not by four hundred.
        assertEquals(28, YearMonth(1900, 2).daysIn())
        assertEquals(28, YearMonth(2100, 2).daysIn())
    }

    @Test
    fun `the grid pads to whole weeks and holds every day exactly once`() {
        val cells = monthCells(YearMonth(2026, 9))

        assertEquals(0, cells.size % 7)

        val days = cells.mapNotNull { it.dayOfMonth }
        assertEquals((1..30).toList(), days)
    }

    @Test
    fun `the first of the month sits under its own weekday`() {
        // 1 September 2026 is a Tuesday, so Sunday and Monday lead it.
        val cells = monthCells(YearMonth(2026, 9))

        assertNull(cells[0].dayOfMonth)
        assertNull(cells[1].dayOfMonth)
        assertEquals(1, cells[2].dayOfMonth)
        assertEquals("2026-09-01", cells[2].date)
    }

    @Test
    fun `a month beginning on a Sunday has no leading blanks`() {
        // 1 February 2026 is a Sunday.
        assertEquals(0, firstWeekdayIndex(YearMonth(2026, 2)))
        assertEquals(1, monthCells(YearMonth(2026, 2))[0].dayOfMonth)
    }

    @Test
    fun `a non-leap February beginning on a Sunday is exactly four rows`() {
        assertEquals(28, monthCells(YearMonth(2026, 2)).size)
    }

    @Test
    fun `a long month starting late needs six rows`() {
        // 1 August 2026 is a Saturday: six leading blanks plus 31 days.
        assertEquals(6, firstWeekdayIndex(YearMonth(2026, 8)))
        assertEquals(42, monthCells(YearMonth(2026, 8)).size)
    }

    @Test
    fun `moving forward and back crosses the year boundary`() {
        assertEquals(YearMonth(2027, 1), YearMonth(2026, 12).next())
        assertEquals(YearMonth(2025, 12), YearMonth(2026, 1).previous())
        assertEquals(YearMonth(2026, 10), YearMonth(2026, 9).next())
    }

    @Test
    fun `a month spans its first day to its last`() {
        assertEquals("2026-02-01", YearMonth(2026, 2).firstDay())
        assertEquals("2026-02-28", YearMonth(2026, 2).lastDay())
        assertEquals("2024-02-29", YearMonth(2024, 2).lastDay())
    }

    @Test
    fun `a date names the month it falls in`() {
        assertEquals(YearMonth(2026, 9), YearMonth.of("2026-09-10"))
        assertNull(YearMonth.of("2026-13-01"))
    }

    @Test
    fun `dates and labels are padded and readable`() {
        assertEquals("2026-01-05", isoDate(2026, 1, 5))
        assertEquals("September 2026", monthLabel(YearMonth(2026, 9)))
        assertEquals("5 January", dayLabel("2026-01-05"))
    }

    @Test
    fun `days between two dates counts forwards and backwards`() {
        assertEquals(0, daysBetween("2026-09-10", "2026-09-10"))
        assertEquals(1, daysBetween("2026-09-10", "2026-09-11"))
        assertEquals(-1, daysBetween("2026-09-11", "2026-09-10"))
        assertEquals(31, daysBetween("2026-12-20", "2027-01-20"))
        // Across 29 February, which a naive 365-day year gets wrong.
        assertEquals(366, daysBetween("2024-01-01", "2025-01-01"))
        assertNull(daysBetween("2026-09-10", "nonsense"))
    }

    @Test
    fun `adding days carries month, year and leap-day ends`() {
        assertEquals("2026-09-24", addDays("2026-09-10", 14))
        assertEquals("2026-10-01", addDays("2026-09-30", 1))
        assertEquals("2027-01-03", addDays("2026-12-31", 3))
        assertEquals("2024-02-29", addDays("2024-02-28", 1))
        assertEquals("2026-03-01", addDays("2026-02-28", 1))
        assertEquals("2026-09-09", addDays("2026-09-10", -1))
        assertNull(addDays("nonsense", 1))
    }

    @Test
    fun `a date survives the round trip through the picker's milliseconds`() {
        listOf("2026-09-10", "2024-02-29", "2026-01-01", "2026-12-31").forEach { date ->
            val millis = utcMillisOf(date)
            assertEquals(date, millis?.let { isoFromUtcMillis(it) })
        }
    }

    @Test
    fun `times read the way they are said`() {
        assertNull(timeLabel(null))
        assertEquals("12:00 am", timeLabel(0))
        assertEquals("9:05 am", timeLabel(9 * 60 + 5))
        assertEquals("12:30 pm", timeLabel(12 * 60 + 30))
        assertEquals("7:30 pm", timeLabel(19 * 60 + 30))
        assertEquals("11:59 pm", timeLabel(23 * 60 + 59))
    }
}
