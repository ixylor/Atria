package `in`.binkgo.atria.contacts

/**
 * A date that may be missing its year.
 *
 * Every phone lets you save "14 March" with no year, and the server stores that
 * as a real date in year 2000 — a leap year, so a 29 February birthday survives
 * — paired with a flag. This is the client half of `lib/contacts/dates.ts`, and
 * the two must agree on the wire format or a birthday changes meaning as it
 * crosses.
 *
 * [date] is always a full ISO date; [hasYear] says whether the year in it means
 * anything.
 */
data class PartialDate(val date: String, val hasYear: Boolean) {

    /** What goes on the wire: `--MM-dd` when the year is unknown. */
    fun toWire(): String = if (hasYear) date else "--" + date.substring(5)

    val month: Int
        get() = date.substring(5, 7).toInt()

    val day: Int
        get() = date.substring(8, 10).toInt()

    companion object {
        const val PLACEHOLDER_YEAR = 2000

        private val FULL = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")

        /** Android's `Event.START_DATE` form for a date with no year. */
        private val YEARLESS = Regex("""^--(\d{2})-(\d{2})$""")

        fun isLeapYear(year: Int): Boolean =
            (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

        private fun isRealDate(year: Int, month: Int, day: Int): Boolean {
            if (month < 1 || month > 12 || day < 1) return false
            val lengths =
                intArrayOf(31, if (isLeapYear(year)) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
            return day <= lengths[month - 1]
        }

        /**
         * Null for anything that is not one of the two forms, or is not a real
         * date. Contact providers do hold junk — a year of 0000, a 31st of
         * February typed by hand — and storing it would push the problem to the
         * server, which would reject the whole contact.
         */
        fun parse(raw: String?): PartialDate? {
            val value = raw?.trim().orEmpty()

            FULL.find(value)?.let { match ->
                val (year, month, day) = match.destructured
                if (!isRealDate(year.toInt(), month.toInt(), day.toInt())) return null
                return PartialDate("$year-$month-$day", hasYear = true)
            }

            YEARLESS.find(value)?.let { match ->
                val (month, day) = match.destructured
                if (!isRealDate(PLACEHOLDER_YEAR, month.toInt(), day.toInt())) return null
                return PartialDate("$PLACEHOLDER_YEAR-$month-$day", hasYear = false)
            }

            return null
        }

        /** Rebuilds one from the two fields the server sends back. */
        fun of(date: String?, hasYear: Boolean): PartialDate? =
            date?.let { PartialDate(it, hasYear) }
    }
}
