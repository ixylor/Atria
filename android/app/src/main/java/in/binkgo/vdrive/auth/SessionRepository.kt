package `in`.binkgo.vdrive.auth

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.ApiResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable private data class SessionUser(val id: String, val name: String? = null)

@Serializable private data class SessionEnvelope(val user: SessionUser? = null)

data class SignedInUser(val id: String, val name: String?)

/**
 * Answers "is this install signed in" by asking the server, rather than by
 * inspecting the cookie jar. The cookie is opaque and can be revoked
 * server-side, so its presence is not the same question.
 */
class SessionRepository(private val api: ApiClient) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Null when there is no session.
     *
     * Better Auth answers **200 with a JSON `null` body** for an anonymous
     * caller rather than 401, so a status-code-only check would report everyone
     * as signed in.
     */
    suspend fun current(): SignedInUser? {
        val body = (api.get("/api/auth/get-session") as? ApiResult.Ok)?.body ?: return null
        if (body.isBlank() || body.trim() == "null") return null

        val user =
            runCatching { json.decodeFromString<SessionEnvelope>(body) }.getOrNull()?.user
                ?: return null
        return SignedInUser(user.id, user.name)
    }
}
