package `in`.binkgo.atria.ui.calendar

import java.util.Calendar
import java.util.TimeZone

/**
 * A month, as the calendar screen thinks about one.
 *
 * [month] is 1-12 rather than `Calendar`'s 0-11. The off-by-one in that API is
 * the single most reliable source of date bugs in Android code, so it is
 * confined to the three functions below that actually touch `Calendar`, and
 * every other line in this feature counts months the way people do.
 *
 * `java.time` would say all of this in a fraction of the code, and cannot be
 * used: minSdk is 24 with no core library desugaring, exactly as
 * `ui/DaySections.kt` and `contacts/PartialDate.kt` already explain.
 */
data class YearMonth(val year: Int, val month: Int) {
    fun next(): YearMonth = if (month == 12) YearMonth(year + 1, 1) else YearMonth(year, month + 1)

    fun previous(): YearMonth =
        if (month == 1) YearMonth(year - 1, 12) else YearMonth(year, month - 1)

    /** The first day, as `yyyy-mm-dd`. The calendar asks the server in whole months. */
    fun firstDay(): String = isoDate(year, month, 1)

    fun lastDay(): String = isoDate(year, month, daysIn())

    fun daysIn(): Int = calendarAt(year, month).getActualMaximum(Calendar.DAY_OF_MONTH)

    companion object {
        /** The month an `yyyy-mm-dd` falls in, or null if it is not one. */
        fun of(isoDate: String): YearMonth? {
            val year = isoDate.substring(0, 4).toIntOrNull() ?: return null
            val month = isoDate.substring(5, 7).toIntOrNull() ?: return null
            return if (month in 1..12) YearMonth(year, month) else null
        }
    }
}

/**
 * One square of the grid: a real day, or null for the padding before the first
 * and after the last.
 *
 * Nullable rather than spilling into the neighbouring months' dates, because a
 * greyed-out 31st of the previous month is a tappable thing that would have to
 * mean something, and the only honest meaning is "change month" — which the
 * arrows already say more clearly.
 */
data class MonthCell(val date: String?, val dayOfMonth: Int?)

/** Sunday first, which is how a wall calendar reads here. */
val WEEKDAY_INITIALS = listOf("S", "M", "T", "W", "T", "F", "S")

/**
 * The month laid out as whole weeks.
 *
 * Always a multiple of seven, so the grid never has a ragged last row and never
 * has to reason about how many columns are left. The number of rows varies —
 * five for most months, six when a long month starts late, four only for a
 * non-leap February beginning on a Sunday — and padding to a fixed six rows
 * would leave an empty band under most months.
 */
fun monthCells(month: YearMonth): List<MonthCell> {
    val lead = firstWeekdayIndex(month)
    val days = month.daysIn()

    val cells = ArrayList<MonthCell>(lead + days)
    repeat(lead) { cells.add(MonthCell(null, null)) }
    for (day in 1..days) cells.add(MonthCell(isoDate(month.year, month.month, day), day))

    // Pad to a whole week rather than to a fixed height.
    while (cells.size % 7 != 0) cells.add(MonthCell(null, null))
    return cells
}

/** 0 for Sunday through 6 for Saturday — how many blanks precede the 1st. */
fun firstWeekdayIndex(month: YearMonth): Int =
    calendarAt(month.year, month.month).get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY

fun isoDate(year: Int, month: Int, day: Int): String =
    "%04d-%02d-%02d".format(year, month, day)

internal val MONTH_NAMES =
    listOf(
        "January",
        "February",
        "March",
        "April",
        "May",
        "June",
        "July",
        "August",
        "September",
        "October",
        "November",
        "December",
    )

fun monthLabel(month: YearMonth): String =
    "${MONTH_NAMES.getOrNull(month.month - 1) ?: month.month} ${month.year}"

/**
 * "14 March", for a day already known to be in the month on screen.
 *
 * The year is left off deliberately: it is written at the top of the grid the
 * day was tapped on, and repeating it under every heading is noise.
 */
fun dayLabel(isoDate: String): String {
    val month = isoDate.substring(5, 7).toIntOrNull() ?: return isoDate
    val day = isoDate.substring(8, 10).toIntOrNull() ?: return isoDate
    return "$day ${MONTH_NAMES.getOrNull(month - 1) ?: month}"
}

/**
 * "7:30 pm", or null for an all-day event.
 *
 * Minutes past midnight rather than a timestamp, which is what the server
 * stores — see `EventOccurrence`. 12-hour because that is how the time is said
 * out loud here, and a diary is read, not parsed.
 */
fun timeLabel(minutes: Int?): String? {
    if (minutes == null) return null

    val hour24 = (minutes / 60).coerceIn(0, 23)
    val minute = minutes % 60
    val suffix = if (hour24 < 12) "am" else "pm"
    val hour12 = when (hour24 % 12) {
        0 -> 12
        else -> hour24 % 12
    }
    return "$hour12:%02d $suffix".format(minute)
}

/**
 * Whole days from one `yyyy-mm-dd` to another, or null if either is not a date.
 *
 * Negative when [to] is the earlier of the two, which the calendar relies on:
 * it is how a month already past is told apart from one still to come, and only
 * the second kind can have birthdays in it — `/api/occasions` answers forward
 * from today and has nothing to say about last March.
 *
 * Computed in UTC deliberately. The two dates are wall-clock days with no time
 * on them, and doing the subtraction in a zone that observes daylight saving
 * would make some pairs 23 or 25 hours apart and round to the wrong day.
 */
fun daysBetween(from: String, to: String): Int? {
    val start = utcMidnight(from) ?: return null
    val end = utcMidnight(to) ?: return null
    return ((end - start) / MILLIS_PER_DAY).toInt()
}

/**
 * [isoDate] shifted by [days], carrying month and year ends.
 *
 * Through UTC for the reason [daysBetween] is: adding 24 hours in a zone that
 * observes daylight saving lands on the same calendar day twice a year.
 */
fun addDays(isoDate: String, days: Int): String? {
    val start = utcMidnight(isoDate) ?: return null
    return isoFromUtcMillis(start + days * MILLIS_PER_DAY)
}

private const val MILLIS_PER_DAY = 24L * 60 * 60 * 1000

/**
 * The two conversions Material's date picker needs.
 *
 * That picker speaks in epoch milliseconds and is documented as interpreting
 * them in UTC, so both directions go through UTC too. Using the device's zone
 * for either one is how a date picker ends up one day out for everyone east of
 * Greenwich — which is everyone using this app.
 */
fun utcMillisOf(isoDate: String): Long? = utcMidnight(isoDate)

fun isoFromUtcMillis(millis: Long): String {
    val calendar =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }
    return isoDate(
        calendar.get(Calendar.YEAR),
        calendar.get(Calendar.MONTH) + 1,
        calendar.get(Calendar.DAY_OF_MONTH),
    )
}

private fun utcMidnight(isoDate: String): Long? {
    if (isoDate.length < 10) return null
    val year = isoDate.substring(0, 4).toIntOrNull() ?: return null
    val month = isoDate.substring(5, 7).toIntOrNull() ?: return null
    val day = isoDate.substring(8, 10).toIntOrNull() ?: return null

    return Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        .apply {
            clear()
            set(year, month - 1, day)
        }
        .timeInMillis
}

/**
 * A `Calendar` at midnight on the first of a month.
 *
 * `clear()` before `set` is not defensive tidiness: a `Calendar` starts at the
 * current instant, and setting only the date leaves today's hour and minute
 * behind — which is enough to push a day across a boundary when the fields are
 * later read back.
 */
private fun calendarAt(year: Int, month: Int): Calendar =
    Calendar.getInstance().apply {
        clear()
        set(year, month - 1, 1)
    }
