package `in`.binkgo.vdrive.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

@Serializable
private data class StoredCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String,
    val expiresAt: Long,
    val secure: Boolean,
    val httpOnly: Boolean,
    val hostOnly: Boolean,
)

private fun Cookie.stored() =
    StoredCookie(name, value, domain, path, expiresAt, secure, httpOnly, hostOnly)

private fun StoredCookie.cookie(): Cookie =
    Cookie.Builder()
        .name(name)
        .value(value)
        .path(path)
        .expiresAt(expiresAt)
        .apply {
            // hostOnly and domain are mutually exclusive in the builder:
            // `domain()` clears hostOnly, `hostOnlyDomain()` sets it. Getting
            // this backwards silently widens or narrows the set of hosts the
            // session cookie is sent to.
            if (hostOnly) hostOnlyDomain(domain) else domain(domain)
            if (secure) secure()
            if (httpOnly) httpOnly()
        }
        .build()

/**
 * The session cookie minted by `/api/auth/telegram/status` is the app's only
 * credential, and it has to outlive the process — OkHttp's default jar is
 * in-memory, so with it every cold launch would be a fresh Telegram login.
 *
 * Cookies are held in memory and mirrored to [store] on every write. Reads
 * hydrate from the store once, lazily, so construction stays cheap.
 */
class PersistentCookieJar(private val store: CookieStore) : CookieJar {
    private val json = Json { ignoreUnknownKeys = true }
    private val cookies = linkedMapOf<String, Cookie>()
    private var hydrated = false

    /** Name plus scope — two cookies differing only in domain are distinct. */
    private fun key(cookie: Cookie) = "${cookie.name} ${cookie.domain} ${cookie.path}"

    private fun hydrate() {
        if (hydrated) return
        hydrated = true
        val raw = store.load() ?: return
        val decoded =
            runCatching { json.decodeFromString<List<StoredCookie>>(raw) }.getOrNull() ?: return
        for (stored in decoded) {
            val cookie = stored.cookie()
            cookies[key(cookie)] = cookie
        }
    }

    private fun persist() {
        store.save(json.encodeToString(cookies.values.map { it.stored() }))
    }

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        hydrate()
        for (cookie in cookies) {
            this.cookies[key(cookie)] = cookie
        }
        persist()
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        hydrate()
        val now = System.currentTimeMillis()

        val expired = cookies.filterValues { it.expiresAt <= now }.keys.toList()
        if (expired.isNotEmpty()) {
            expired.forEach(cookies::remove)
            persist()
        }

        // `matches` is OkHttp's own domain/path/secure check. Reimplementing it
        // is how a jar ends up leaking a session cookie to the wrong host.
        return cookies.values.filter { it.matches(url) }
    }

    /**
     * Drops every cookie. Called when an authenticated request comes back 401:
     * a rejected cookie that is kept and resent leaves the app unable to log in
     * again, with no user-visible way out short of clearing app data.
     */
    @Synchronized
    fun clear() {
        hydrate()
        cookies.clear()
        persist()
    }
}
