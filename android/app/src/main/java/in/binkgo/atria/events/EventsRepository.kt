package `in`.binkgo.atria.events

import android.util.Log
import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.ApiResult
import java.net.URLEncoder

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * One day an event lands on.
 *
 * A yearly event is one row on the server and many of these, which is why
 * [date] exists alongside [startsOn]: the former is the day being shown, the
 * latter is the day the thing first happened. Editing any occurrence edits the
 * series, and [repeatOccurrence] is how the UI knows to say so.
 *
 * Times are minutes past local midnight rather than a timestamp. The app has no
 * timezone story — a birthday dinner at seven is at seven wherever the phone
 * is — and a real instant would invite exactly the wrong one.
 */
@Serializable
data class EventOccurrence(
    val id: String,
    val title: String,
    val notes: String? = null,
    val startsOn: String,
    val startsAtMinutes: Int? = null,
    val endsAtMinutes: Int? = null,
    val allDay: Boolean = true,
    val repeatsYearly: Boolean = false,
    val location: String? = null,
    /** The `yyyy-mm-dd` this occurrence falls on, which is what the calendar sorts by. */
    val date: String,
    val repeatOccurrence: Boolean = false,
)

/**
 * The row as it is stored, which is what a write answers with.
 *
 * A second type rather than defaults on [EventOccurrence], because the two
 * really are different things and the difference is load-bearing: a read
 * answers with occurrences — a yearly event is one row and many of them, each
 * carrying the day it falls on — while a write answers with the single row that
 * was saved, which falls on no particular day at all.
 *
 * Giving [EventOccurrence.date] a default so that one type could serve both is
 * what makes this class worth its lines: a `date` that quietly defaults is a
 * `date` that can go missing from a *read* without anyone noticing, and the
 * calendar would then file an event under the wrong day rather than fail.
 */
@Serializable
data class StoredEvent(
    val id: String,
    val title: String,
    val notes: String? = null,
    val startsOn: String,
    val startsAtMinutes: Int? = null,
    val endsAtMinutes: Int? = null,
    val allDay: Boolean = true,
    val repeatsYearly: Boolean = false,
    val location: String? = null,
)

/** What a create or an update sends. Both replace the row wholesale. */
@Serializable
data class EventInput(
    val title: String,
    val notes: String? = null,
    val startsOn: String,
    val startsAtMinutes: Int? = null,
    val endsAtMinutes: Int? = null,
    val repeatsYearly: Boolean = false,
    val location: String? = null,
    /**
     * Sent explicitly even though the server derives it too, because the server
     * *checks* that the two agree and refuses a body where they do not.
     * Defaulted from [startsAtMinutes] rather than passed in, so no caller is
     * ever in a position to make them disagree.
     */
    val allDay: Boolean = startsAtMinutes == null,
)

@Serializable private data class EventsPage(val from: String, val to: String, val events: List<EventOccurrence>)

@Serializable private data class EventEnvelope(val event: StoredEvent? = null)

/**
 * The calendar's half of the server.
 *
 * Every read answers null on failure rather than an empty list, for the reason
 * the rest of this app does: a month with nothing in it and a month that could
 * not be fetched look identical otherwise, and the second one rendered as the
 * first tells someone their diary is empty when it is merely unreachable.
 */
class EventsRepository(private val api: ApiClient) {

    // `encodeDefaults` matters: `allDay` is a defaulted field, and the server
    // rejects a body that omits it alongside a start time.
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * Every occurrence between two days, inclusive, repeats already expanded.
     *
     * The expansion is the server's job on purpose: the 29 February rule lives
     * in one place there, next to the same rule for birthdays, and a second
     * implementation of it here would eventually disagree with the first.
     */
    suspend fun between(from: String, to: String): List<EventOccurrence>? {
        val path = "/api/events?from=${encode(from)}&to=${encode(to)}"

        return when (val answer = api.get(path)) {
            is ApiResult.Ok ->
                runCatching { json.decodeFromString<EventsPage>(answer.body).events }
                    .onFailure { Log.w(TAG, "could not read events", it) }
                    .getOrNull()
            else -> null
        }
    }

    suspend fun create(input: EventInput): StoredEvent? =
        write(api.postJson("/api/events", json.encodeToString(input)))

    suspend fun update(id: String, input: EventInput): StoredEvent? =
        write(api.patchJson("/api/events/${encode(id)}", json.encodeToString(input)))

    /** True only when the server confirmed it. A network failure is not a deletion. */
    suspend fun delete(id: String): Boolean =
        api.delete("/api/events/${encode(id)}") is ApiResult.Ok

    private fun write(answer: ApiResult<String>): StoredEvent? =
        when (answer) {
            is ApiResult.Ok ->
                runCatching { json.decodeFromString<EventEnvelope>(answer.body).event }
                    .onFailure { Log.w(TAG, "could not read the saved event", it) }
                    .getOrNull()
            else -> null
        }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private companion object {
        const val TAG = "EventsRepository"
    }
}
