package `in`.binkgo.atria.contacts

import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.ApiResult
import java.net.URLEncoder
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/**
 * One dated thing coming up: a birthday, an anniversary, or a custom date
 * field someone saved on a contact.
 *
 * [date] is the *next* occurrence — already projected onto the coming year by
 * the server — while [daysAway] counts from the `today` that was asked for.
 * Both are computed server-side on purpose: rolling a 29 February birthday
 * forward is the kind of arithmetic that has to be done once, not once per
 * client.
 *
 * [turningAge] is null when the year of birth is unknown, which is the common
 * case for a contact typed on a phone. Rendering "turning 26" from a
 * placeholder year would be a confident lie.
 */
@Serializable
data class Occasion(
    val contactId: String,
    val displayName: String,
    val hasPhoto: Boolean = false,
    /** `birthday | anniversary | custom` */
    val kind: String,
    val label: String? = null,
    val date: String,
    val daysAway: Int,
    val turningAge: Int? = null,
)

@Serializable
private data class OccasionsBody(
    val today: String,
    val days: Int = 0,
    val occasions: List<Occasion> = emptyList(),
)

/**
 * Upcoming birthdays and anniversaries.
 *
 * Null on failure rather than an empty list, for the reason the other
 * repositories do it: "nothing coming up" is a real and pleasant answer, and an
 * outage must not be able to impersonate it.
 */
class OccasionsRepository(private val api: ApiClient) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * [today] is passed in rather than read from the server's clock because the
     * server has no idea which timezone the phone is in — and "is that birthday
     * today" is exactly the question a UTC-vs-local mismatch gets wrong, by a
     * whole day, for half of every day.
     */
    suspend fun upcoming(days: Int, today: String): List<Occasion>? {
        val path = "/api/occasions?days=$days&today=" + URLEncoder.encode(today, "UTF-8")
        val body = (api.get(path) as? ApiResult.Ok)?.body ?: return null
        return runCatching { json.decodeFromString<OccasionsBody>(body).occasions }.getOrNull()
    }
}
