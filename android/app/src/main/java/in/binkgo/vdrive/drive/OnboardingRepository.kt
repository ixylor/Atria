package `in`.binkgo.vdrive.drive

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.ApiResult
import `in`.binkgo.vdrive.net.RawResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** A Telegram channel the bot has been added to, as the server knows it. */
@Serializable
data class OnboardingChannel(
    val id: String,
    val chatId: String,
    val title: String? = null,
    val selected: Boolean = false,
) {
    /** What to put in front of the user: a title if Telegram gave one, else the id. */
    val label: String
        get() = title?.takeIf { it.isNotBlank() } ?: chatId
}

@Serializable private data class ChannelList(val channels: List<OnboardingChannel> = emptyList())

@Serializable private data class ClaimEnvelope(val channel: OnboardingChannel)

@Serializable private data class StatusEnvelope(val needsOnboarding: Boolean)

@Serializable private data class ClaimBody(val chat: String)

@Serializable private data class SelectBody(val channelId: String)

/**
 * What happened when the user typed a channel in by hand.
 *
 * Every case the server documents gets its own value so the screen can say
 * something a person can act on. A status code or an error slug reaching the
 * UI would be the failure mode this type exists to prevent.
 */
sealed interface ClaimResult {
    data class Claimed(val channel: OnboardingChannel) : ClaimResult

    /** What was typed resolves to a user or a group, not a channel. */
    data object NotAChannel : ClaimResult

    data object BotNotAdmin : ClaimResult

    /** Someone else already backs up to this channel. */
    data object AlreadyClaimed : ClaimResult

    /** The server reached Telegram and Telegram did not answer. */
    data object TelegramUnreachable : ClaimResult

    /** No usable answer at all — no network, or a failure with no slug. */
    data object Unavailable : ClaimResult
}

sealed interface SelectResult {
    data object Selected : SelectResult

    /** The list the user picked from is stale; re-fetching is the way out. */
    data object NotFound : SelectResult

    data object Unavailable : SelectResult
}

/**
 * The four onboarding calls, in the shape the screen needs them.
 *
 * A bot cannot list the channels it belongs to — Telegram only tells it about
 * a channel once it has been added to one. So [channels] is a report of what
 * has been discovered so far rather than a search, and [claim] exists because
 * discovery alone would leave a user with nothing to do but guess.
 */
class OnboardingRepository(private val api: ApiClient) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Whether this account still has to choose a channel. Null when the server
     * did not give a usable answer.
     *
     * Callers should read null as "carry on" rather than "block". Being unable
     * to ask is not evidence that onboarding is owed, and treating it as such
     * would wall off the whole app behind one flaky request; the upload's own
     * `onboarding-required` refusal is the backstop.
     */
    suspend fun needsOnboarding(): Boolean? {
        val body = (api.get("/api/onboarding/status") as? ApiResult.Ok)?.body ?: return null
        return runCatching { json.decodeFromString<StatusEnvelope>(body) }
            .getOrNull()
            ?.needsOnboarding
    }

    /** Null on failure — an empty list would read as "we looked and found none". */
    suspend fun channels(): List<OnboardingChannel>? {
        val body = (api.get("/api/onboarding/channels") as? ApiResult.Ok)?.body ?: return null
        return runCatching { json.decodeFromString<ChannelList>(body) }.getOrNull()?.channels
    }

    /** [chat] is whatever the user typed: an `@username` or a `-100…` id. */
    suspend fun claim(chat: String): ClaimResult {
        val answered =
            api.postJsonRaw(
                "/api/onboarding/channels",
                json.encodeToString(ClaimBody.serializer(), ClaimBody(chat.trim())),
            ) as? RawResult.Answered ?: return ClaimResult.Unavailable

        if (answered.status == 200) {
            val channel =
                runCatching { json.decodeFromString<ClaimEnvelope>(answered.body) }
                    .getOrNull()
                    ?.channel ?: return ClaimResult.Unavailable
            return ClaimResult.Claimed(channel)
        }

        return when (slug(answered.body)) {
            "not-a-channel" -> ClaimResult.NotAChannel
            "bot-not-admin" -> ClaimResult.BotNotAdmin
            "already-claimed" -> ClaimResult.AlreadyClaimed
            "telegram-unreachable" -> ClaimResult.TelegramUnreachable
            else -> ClaimResult.Unavailable
        }
    }

    suspend fun select(channelId: String): SelectResult {
        val answered =
            api.postJsonRaw(
                "/api/onboarding/select",
                json.encodeToString(SelectBody.serializer(), SelectBody(channelId)),
            ) as? RawResult.Answered ?: return SelectResult.Unavailable

        return when {
            answered.status == 200 -> SelectResult.Selected
            slug(answered.body) == "channel-not-found" -> SelectResult.NotFound
            else -> SelectResult.Unavailable
        }
    }

    private fun slug(body: String): String? =
        runCatching { json.decodeFromString<Map<String, String>>(body)["error"] }.getOrNull()
}
