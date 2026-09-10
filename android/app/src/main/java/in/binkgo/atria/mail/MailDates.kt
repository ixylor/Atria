package `in`.binkgo.atria.mail

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Dates for the inbox.
 *
 * `Calendar` and `SimpleDateFormat`, never `java.time`: minSdk is 24 with no
 * core-library desugaring, so `Instant` and friends do not exist on the oldest
 * phones this app supports. Several other files in this project carry the same
 * note.
 *
 * The server sends ISO-8601 in UTC; everything shown is in the phone's zone,
 * because "yesterday" means yesterday where the reader is standing.
 */
object MailDates {

    /**
     * Parses what the server sent.
     *
     * Two patterns because the fractional-seconds part is not guaranteed:
     * `Date.toISOString()` always writes milliseconds, but a value that has
     * been through Postgres and back may not, and a parse failure here would
     * put every message at the epoch.
     */
    fun parse(iso: String): Date? {
        for (pattern in PATTERNS) {
            val format = SimpleDateFormat(pattern, Locale.US)
            format.timeZone = UTC
            runCatching { format.parse(iso) }.getOrNull()?.let { return it }
        }
        return null
    }

    /**
     * A time today, a weekday this week, a date beyond that — the convention
     * every mail client uses, because the list is scanned rather than read and
     * a full timestamp on every row is noise. The whole date is in the detail
     * view.
     */
    fun listLabel(iso: String, now: Date = Date()): String {
        val sent = parse(iso) ?: return ""

        val sentDay = Calendar.getInstance().apply { time = sent }
        val today = Calendar.getInstance().apply { time = now }

        if (sameDay(sentDay, today)) return timeFormat().format(sent)

        // Within the last six days, so a weekday name is unambiguous — a
        // seventh would repeat today's name and read as "today".
        val sixDaysAgo = Calendar.getInstance().apply {
            time = now
            add(Calendar.DAY_OF_YEAR, -6)
        }
        if (sent.after(sixDaysAgo.time)) return weekdayFormat().format(sent)

        return if (sentDay.get(Calendar.YEAR) == today.get(Calendar.YEAR)) {
            dayMonthFormat().format(sent)
        } else {
            // The year only when it is not this one: on an archive going back
            // years, that is the difference between two rows that look alike.
            dayMonthYearFormat().format(sent)
        }
    }

    /** The unabbreviated form, for a message that is open. */
    fun detailLabel(iso: String): String {
        val sent = parse(iso) ?: return iso
        return SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(sent)
    }

    private fun sameDay(a: Calendar, b: Calendar): Boolean =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

    // Built per call rather than held: SimpleDateFormat is not thread-safe,
    // and a shared instance formatting from two coroutines returns nonsense.
    private fun timeFormat() = SimpleDateFormat("HH:mm", Locale.getDefault())

    private fun weekdayFormat() = SimpleDateFormat("EEE", Locale.getDefault())

    private fun dayMonthFormat() = SimpleDateFormat("d MMM", Locale.getDefault())

    private fun dayMonthYearFormat() = SimpleDateFormat("d MMM yyyy", Locale.getDefault())

    private val UTC = TimeZone.getTimeZone("UTC")

    private val PATTERNS =
        listOf("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ssXXX")
}

/** How a category reads on screen. The enum value `spam_ish` cannot carry a space. */
fun categoryLabel(category: String?): String? =
    when (category) {
        null -> null
        "spam_ish" -> "Spam-ish"
        else -> category.replaceFirstChar { it.uppercase() }
    }
