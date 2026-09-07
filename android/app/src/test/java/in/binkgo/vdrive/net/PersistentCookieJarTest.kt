package `in`.binkgo.vdrive.net

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stands in for DataStore. Sharing one instance between two jars is the point:
 * it reproduces process death, where the jar's memory is gone but the bytes are
 * not.
 */
private class FakeCookieStore : CookieStore {
    var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

private val URL = "https://drive.example.com/api/files/manifest".toHttpUrl()

private fun sessionCookie(
    name: String = "better-auth.session_token",
    value: String = "abc123",
    expiresAt: Long = Long.MAX_VALUE,
): Cookie =
    Cookie.Builder()
        .name(name)
        .value(value)
        .domain("drive.example.com")
        .path("/")
        .expiresAt(expiresAt)
        .secure()
        .httpOnly()
        .build()

class PersistentCookieJarTest {
    @Test
    fun `returns a cookie it was just given`() {
        val jar = PersistentCookieJar(FakeCookieStore())

        jar.saveFromResponse(URL, listOf(sessionCookie()))

        assertEquals(listOf("better-auth.session_token"), jar.loadForRequest(URL).map { it.name })
    }

    // The process-death case. A jar that passes the test above but fails this
    // one is exactly the in-memory bug this class exists to prevent.
    @Test
    fun `a fresh jar over the same store still has the cookie`() {
        val store = FakeCookieStore()
        PersistentCookieJar(store).saveFromResponse(URL, listOf(sessionCookie()))

        val revived = PersistentCookieJar(store).loadForRequest(URL)

        assertEquals(1, revived.size)
        assertEquals("better-auth.session_token", revived[0].name)
        assertEquals("abc123", revived[0].value)
        assertTrue(revived[0].secure)
        assertTrue(revived[0].httpOnly)
    }

    @Test
    fun `does not return an expired cookie`() {
        val jar = PersistentCookieJar(FakeCookieStore())

        jar.saveFromResponse(URL, listOf(sessionCookie(expiresAt = System.currentTimeMillis() - 1)))

        assertEquals(emptyList<Cookie>(), jar.loadForRequest(URL))
    }

    @Test
    fun `does not return a cookie for a different domain`() {
        val jar = PersistentCookieJar(FakeCookieStore())
        jar.saveFromResponse(URL, listOf(sessionCookie()))

        val other = jar.loadForRequest("https://attacker.example.org/".toHttpUrl())

        assertEquals(emptyList<Cookie>(), other)
    }

    @Test
    fun `replaces a cookie of the same name rather than accumulating`() {
        val jar = PersistentCookieJar(FakeCookieStore())

        jar.saveFromResponse(URL, listOf(sessionCookie(value = "first")))
        jar.saveFromResponse(URL, listOf(sessionCookie(value = "second")))

        val loaded = jar.loadForRequest(URL)
        assertEquals(1, loaded.size)
        assertEquals("second", loaded[0].value)
    }

    // A 401 clears the jar. Without this, a stale rejected cookie is resent
    // forever and the app can never log in again short of clearing app data.
    @Test
    fun `clear empties the jar and the store`() {
        val store = FakeCookieStore()
        val jar = PersistentCookieJar(store)
        jar.saveFromResponse(URL, listOf(sessionCookie()))

        jar.clear()

        assertEquals(emptyList<Cookie>(), jar.loadForRequest(URL))
        assertEquals(emptyList<Cookie>(), PersistentCookieJar(store).loadForRequest(URL))
    }
}
