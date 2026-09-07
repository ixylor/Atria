package `in`.binkgo.vdrive.auth

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.ApiResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable private data class StartPayload(val nonce: String, val url: String)

@Serializable private data class StatusPayload(val status: String)

data class LoginStart(val nonce: String, val url: String)

sealed interface LoginPoll {
    /** The nonce exists but nobody has tapped Start in Telegram yet. */
    data object Pending : LoginPoll

    /** Bound and consumed; the session cookie is in the jar. */
    data object Ok : LoginPoll

    /**
     * The nonce is gone. The server answers this for both "timed out" and
     * "never existed", so the endpoint cannot be used to probe which nonces are
     * live — the app keeps that conflation rather than inventing a distinction.
     */
    data object Expired : LoginPoll

    /** A transient fault. Polling continues; this is informational. */
    data class Failed(val reason: String) : LoginPoll
}

/**
 * Drives the Telegram login without knowing anything about Android.
 *
 * The flow is the server's, unchanged: mint a nonce, hand the user a `t.me`
 * deep link, and poll until the webhook has bound that nonce to a Telegram
 * account. Nothing about it needed a browser, which is why the app needs no
 * second auth path.
 */
class TelegramLoginRepository(
    private val api: ApiClient,
    private val pollIntervalMs: Long = 2_000,
    /** Matches NONCE_TTL_MS in lib/auth/telegram-plugin.ts. */
    private val timeoutMs: Long = 5 * 60 * 1_000,
    /** Injected so the deadline is testable without waiting five minutes. */
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Null when the server could not be reached or answered nonsense. */
    suspend fun start(): LoginStart? {
        val body = (api.postJson("/api/auth/telegram/start") as? ApiResult.Ok)?.body ?: return null
        val payload = runCatching { json.decodeFromString<StartPayload>(body) }.getOrNull()
        return payload?.let { LoginStart(it.nonce, it.url) }
    }

    /**
     * Polls until the login resolves, then completes. Collecting on a
     * cancellable scope is the whole cancellation story: abandoning the login
     * cancels the collector and the loop stops, so pressing back cannot leave a
     * coroutine polling forever.
     *
     * 2 s against the endpoint's budget of 120 requests per 60 s leaves an
     * order of magnitude of headroom.
     */
    fun poll(nonce: String): Flow<LoginPoll> = flow {
        val deadline = now() + timeoutMs

        while (true) {
            if (now() >= deadline) {
                emit(LoginPoll.Expired)
                return@flow
            }

            when (val result = api.get("/api/auth/telegram/status?nonce=$nonce")) {
                is ApiResult.Ok -> {
                    val status =
                        runCatching { json.decodeFromString<StatusPayload>(result.body).status }
                            .getOrNull()
                    when (status) {
                        "ok" -> {
                            emit(LoginPoll.Ok)
                            return@flow
                        }
                        "expired" -> {
                            emit(LoginPoll.Expired)
                            return@flow
                        }
                        "pending" -> emit(LoginPoll.Pending)
                        else -> emit(LoginPoll.Failed("unexpected status: $status"))
                    }
                }
                // Nothing here is authenticated yet, so a 401 would be a server
                // bug rather than an expired session; report it and keep trying.
                ApiResult.Unauthorized -> emit(LoginPoll.Failed("unauthorized"))
                is ApiResult.ServerError -> emit(LoginPoll.Failed("http ${result.status}"))
                is ApiResult.Offline -> emit(LoginPoll.Failed("offline"))
            }

            delay(pollIntervalMs)
        }
    }
}
