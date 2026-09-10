package `in`.binkgo.atria.net

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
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

/**
 * A raw answer, for callers that need more than [ApiResult] carries.
 *
 * The chunked uploader is the reason this exists: it has to tell 429 from 503
 * and it has to honour `Retry-After`, and [ApiResult.ServerError] deliberately
 * throws both away because no UI state depends on them.
 */
sealed interface RawResult {
    data class Answered(val status: Int, val body: String, val retryAfterSeconds: Long?) :
        RawResult

    /** The request never got an answer. Worth retrying. */
    data class Failed(val cause: Throwable) : RawResult
}

private val JSON = "application/json; charset=utf-8".toMediaType()
private val OCTET_STREAM = "application/octet-stream".toMediaType()

/**
 * Opts out of ngrok's browser interstitial on every request.
 *
 * A free ngrok tunnel answers the first request from anything it takes for a
 * browser with an HTML "You are about to visit" page — status 200, so nothing
 * downstream treats it as an error. The app then tries to parse that page as
 * JSON, fails, and reports being unable to reach Atria, which sends the user
 * off checking an address that was correct all along.
 *
 * The header costs nothing anywhere else: a server that has never heard of it
 * ignores an unknown request header.
 */
private object SkipTunnelInterstitial : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response =
        chain.proceed(
            chain.request().newBuilder().header("ngrok-skip-browser-warning", "true").build()
        )
}

class ApiClient(
    baseUrl: String,
    private val cookieJar: PersistentCookieJar,
    /**
     * An on-disk HTTP cache, or null in tests and anywhere without a writable
     * directory of its own.
     *
     * Nullable rather than always-on because a [Cache] needs a `File`, and
     * threading a `Context` through here only to name a directory would drag
     * Android into the one class that is otherwise plain OkHttp, and would
     * make every unit test build a temporary directory it does not want.
     * [`in`.binkgo.atria.AppGraph] supplies the real one.
     *
     * Worth having at all because the server already says these bytes are
     * reusable: contact photos, previews and file chunks all answer
     * `cache-control: private, max-age=3600`. Without a cache the app was
     * re-fetching the same avatar every time a list scrolled past it, and
     * re-downloading a photo's original every time its viewer reopened.
     */
    private val cache: Cache? = null,
) {
    /**
     * Mutable so the server can be repointed without a reinstall.
     *
     * Every request builds its URL from this at call time, so a change takes
     * effect on the next call. Volatile because the setter runs on the main
     * thread while requests are dispatched on IO threads.
     *
     * Switching hosts means the session cookie no longer matches, so callers
     * should expect to sign in again — that is correct rather than a bug: a
     * session on one server says nothing about another.
     */
    @Volatile
    var baseUrl: String = baseUrl
        private set

    /**
     * Forgets the session cookie.
     *
     * Signing out has to work even when the server cannot be reached, so the
     * local half is separate from the server call rather than conditional on
     * it. Otherwise a bad address would leave someone stuck in an account on
     * their own device.
     */
    fun clearCookies() {
        cookieJar.clear()
        // The cache holds someone's photographs. Leaving them on disk after a
        // sign-out would mean the next person to open the app could be shown
        // pictures from an account they are no longer in — the response is
        // private, so evicting it is part of signing out, not housekeeping.
        evictCache()
    }

    /**
     * Empties the HTTP cache, swallowing the IO failure it can throw.
     *
     * A cache that cannot be cleared is not a reason to fail a sign-out or a
     * repoint: the caller is trying to leave, and refusing to let them is a
     * worse outcome than a few stale files on disk.
     */
    private fun evictCache() {
        try {
            cache?.evictAll()
        } catch (_: IOException) {}
    }

    /**
     * Not private, because Coil needs it.
     *
     * Thumbnails from the server sit behind the session, so the image loader
     * has to carry the same cookie jar. Letting Coil build its own client
     * would make every remote tile a silent 401 — and a blank grid that looks
     * like an empty drive rather than a signed-out one.
     */
    val http: OkHttpClient =
        OkHttpClient.Builder()
            .cookieJar(cookieJar)
            // Shared with [upload] and with Coil, both of which derive their
            // client from this one — so a photo Coil has already fetched for a
            // list tile is not fetched again for the profile header.
            .cache(cache)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(SkipTunnelInterstitial)
            .build()

    /**
     * Shares the cookie jar and connection pool with [http], but tolerates a
     * slow uplink. A 4 MiB chunk on a weak connection can outlast a 30-second
     * write timeout, and cutting it off only makes the uploader resend bytes
     * that were arriving.
     */
    private val upload =
        http.newBuilder()
            .writeTimeout(5, TimeUnit.MINUTES)
            .readTimeout(5, TimeUnit.MINUTES)
            .build()

    /**
     * Repoints at another server and drops the cookies for the old one.
     *
     * Clearing is the point: a cookie minted by a different server is useless
     * at best, and at worst leaves the app looking signed in while every
     * request comes back 401.
     */
    fun repoint(url: String) {
        baseUrl = url.trimEnd('/')
        cookieJar.clear()
        // Cache entries are keyed by URL, so entries for the old host could
        // not be served for the new one anyway. They are dropped because they
        // are another server's private data, not to avoid a collision.
        evictCache()
    }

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

    /**
     * PATCH with a JSON body.
     *
     * Editing a contact sends only the fields the form holds, and the routes
     * answer PATCH rather than PUT for exactly that reason — a PUT would mean
     * "this is the whole contact now", and a screen that never loaded a field
     * would silently erase it.
     */
    suspend fun patchJson(path: String, body: String): ApiResult<String> =
        execute(Request.Builder().url(baseUrl + path).patch(body.toRequestBody(JSON)).build())

    /**
     * GETs raw bytes.
     *
     * Separate from [get] because that one decodes to a String, and running
     * image or file bytes through a UTF-8 decode corrupts them silently — the
     * call succeeds and the result is unusable.
     *
     * Uses the long-timeout client: a 4 MiB chunk over a phone's downlink can
     * legitimately outlast the 30-second default.
     */
    suspend fun getBytes(path: String): ByteArray? =
        withContext(Dispatchers.IO) {
            try {
                upload.newCall(Request.Builder().url(baseUrl + path).get().build()).execute().use {
                    response ->
                    if (response.code == 401) cookieJar.clear()
                    if (response.isSuccessful) response.body?.bytes() else null
                }
            } catch (_: IOException) {
                null
            }
        }

    /**
     * DELETE with an optional JSON body.
     *
     * A body on a DELETE is unusual but not wrong, and it is what removing
     * album items needs: the ids being removed are a list, which does not
     * belong in a query string.
     *
     * A 204 arrives here as `Ok("")` — `isSuccessful` covers it, and no caller
     * of a delete reads the body.
     */
    suspend fun delete(path: String, body: String? = null): ApiResult<String> =
        execute(
            Request.Builder()
                .url(baseUrl + path)
                .let { if (body == null) it.delete() else it.delete(body.toRequestBody(JSON)) }
                .build()
        )

    /**
     * Posts raw bytes and reports the status and `Retry-After` verbatim.
     *
     * A longer write timeout than the shared default: a 4 MiB chunk over a
     * phone's uplink can legitimately take a while, and killing it mid-flight
     * would just make the uploader retry bytes that were arriving fine.
     */
    suspend fun postBytes(
        path: String,
        bytes: ByteArray,
        headers: Map<String, String> = emptyMap(),
    ): RawResult =
        withContext(Dispatchers.IO) {
            val builder =
                Request.Builder().url(baseUrl + path).post(bytes.toRequestBody(OCTET_STREAM))
            headers.forEach { (name, value) -> builder.header(name, value) }

            try {
                upload.newCall(builder.build()).execute().use { response ->
                    if (response.code == 401) cookieJar.clear()
                    RawResult.Answered(
                        status = response.code,
                        body = response.body?.string().orEmpty(),
                        // Telegram tells the server exactly how long to wait and
                        // the server passes it on; guessing instead is how one
                        // 429 becomes a cascade of them.
                        retryAfterSeconds = response.header("retry-after")?.toLongOrNull(),
                    )
                }
            } catch (error: IOException) {
                RawResult.Failed(error)
            }
        }

    /** JSON POST that reports the status, for the same reasons as [postBytes]. */
    suspend fun postJsonRaw(path: String, body: String): RawResult =
        withContext(Dispatchers.IO) {
            try {
                upload
                    .newCall(
                        Request.Builder().url(baseUrl + path).post(body.toRequestBody(JSON)).build()
                    )
                    .execute()
                    .use { response ->
                        if (response.code == 401) cookieJar.clear()
                        RawResult.Answered(
                            status = response.code,
                            body = response.body?.string().orEmpty(),
                            retryAfterSeconds = response.header("retry-after")?.toLongOrNull(),
                        )
                    }
            } catch (error: IOException) {
                RawResult.Failed(error)
            }
        }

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
