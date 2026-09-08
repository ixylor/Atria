package `in`.binkgo.vdrive.ui

import android.text.format.DateUtils
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Photos-style day sections, shared by the camera roll and the v-drive grid.
 *
 * Extracted so the two grids cannot drift: they sit one tap apart, and "Today"
 * on one next to a raw date on the other reads as a bug in the app rather than
 * a difference between local and remote.
 *
 * The label is produced by a lambda rather than computed here so the grouping
 * stays pure and testable — `DateUtils` needs a device, the ordering rules do
 * not.
 */
fun <T> groupByDay(
    items: List<T>,
    millisOf: (T) -> Long,
    labelOf: (Long) -> String,
): Map<String, List<T>> {
    // LinkedHashMap is load-bearing. Both lists arrive newest-first and a plain
    // map would scatter the sections.
    val sections = LinkedHashMap<String, MutableList<T>>()
    for (item in items) {
        sections.getOrPut(labelOf(millisOf(item))) { mutableListOf() }.add(item)
    }
    return sections
}

/** "Today", "Yesterday", "8 Sept" — whatever the device's locale calls that day. */
fun dayLabel(millis: Long): String =
    DateUtils.getRelativeTimeSpanString(
            millis,
            System.currentTimeMillis(),
            DateUtils.DAY_IN_MILLIS,
            DateUtils.FORMAT_ABBREV_RELATIVE,
        )
        .toString()

/**
 * The exact shape `Date.toISOString()` produces on the server: UTC, always
 * three fractional digits, always a literal `Z`.
 *
 * Hand-rolled rather than `java.time.Instant.parse` because minSdk is 24 and
 * core library desugaring is not enabled — `Instant` arrives at API 26 and
 * would crash on the oldest devices this app supports.
 *
 * The format is pinned to UTC explicitly. Left to the device's zone, the same
 * photo would fall into different day sections on two phones.
 */
fun isoToMillis(iso: String): Long? {
    val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
    format.timeZone = TimeZone.getTimeZone("UTC")
    // Strict, so a partial match like "2026-09-08" is rejected rather than
    // silently read as midnight of a day the server never sent.
    format.isLenient = false

    return try {
        format.parse(iso)?.time
    } catch (_: ParseException) {
        null
    }
}
