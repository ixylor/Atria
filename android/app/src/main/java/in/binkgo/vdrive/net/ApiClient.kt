package `in`.binkgo.vdrive.net

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The four outcomes the UI has to tell apart. Collapsing them is how an app
 * ends up with one "something went wrong" screen that offers no way forward:
 * [Offline] wants a retry, [Unauthorized] wants a fresh login, and a
 * [ServerError] wants backoff.
 */
sealed interface ApiResult<out T> {
    data class Ok<T>(val body: T) : ApiResult<T>

    data object Unauthorized : ApiResult<Nothing>

    data class ServerError(val status: Int) : ApiResult<Nothing>

    data class Offline(val cause: Throwable) : ApiResult<Nothing>
}

private val JSON = "application/json; charset=utf-8".toMediaType()

class ApiClient(
    val baseUrl: String,
    private val cookieJar: PersistentCookieJar,
) {
    private val http =
        OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

    suspend fun get(path: String): ApiResult<String> =
        execute(Request.Builder().url(baseUrl + path).get().build())

    /**
     * [body] defaults to `{}` rather than being empty because Better Auth
     * requires `content-type: application/json` on every POST as CSRF
     * hardening — the header is what stops the request qualifying as "simple",
     * and a body-less POST carries no content type at all. It answers 415
     * otherwise. `app/login/telegram-login.tsx` carries the same note.
     */
    suspend fun postJson(path: String, body: String = "{}"): ApiResult<String> =
        execute(Request.Builder().url(baseUrl + path).post(body.toRequestBody(JSON)).build())

    private suspend fun execute(request: Request): ApiResult<String> =
        withContext(Dispatchers.IO) {
            try {
                http.newCall(request).execute().use { response ->
                    when {
                        response.isSuccessful -> ApiResult.Ok(response.body?.string().orEmpty())
                        // A rejected cookie that is kept and resent leaves the
                        // app permanently unable to log in again.
                        response.code == 401 -> {
                            cookieJar.clear()
                            ApiResult.Unauthorized
                        }
                        else -> ApiResult.ServerError(response.code)
                    }
                }
            } catch (error: IOException) {
                ApiResult.Offline(error)
            }
        }
}
