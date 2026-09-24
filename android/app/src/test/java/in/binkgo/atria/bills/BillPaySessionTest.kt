package `in`.binkgo.atria.bills

import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.CookieStore
import `in`.binkgo.atria.net.PersistentCookieJar
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BillPaySessionTest {
    private val url = "https://drive.example.com".toHttpUrl()
    private val jar = PersistentCookieJar(object : CookieStore {
        private var value: String? = null
        override fun load(): String? = value
        override fun save(json: String) { value = json }
    })
    private val api = ApiClient(url.toString(), jar)

    private fun cookie(value: String, name: String = "better-auth.session_token") =
        Cookie.Builder().name(name).value(value).domain(url.host).path("/")
            .secure().httpOnly().expiresAt(Long.MAX_VALUE).build()

    @Test
    fun `anonymous session cannot authorize notification payments`() {
        assertNull(BillPayWorker.sessionKey(api))
        jar.saveFromResponse(url, listOf(cookie("cache", "better-auth.session_data")))
        assertNull(BillPayWorker.sessionKey(api))
    }

    @Test
    fun `session cache refresh leaves payment authorization unchanged`() {
        jar.saveFromResponse(url, listOf(cookie("login-a")))
        val before = BillPayWorker.sessionKey(api)
        jar.saveFromResponse(url, listOf(cookie("refreshed", "better-auth.session_data")))
        assertEquals(before, BillPayWorker.sessionKey(api))
        assertEquals(64, before!!.length)
    }

    @Test
    fun `new login and logout invalidate an old payment action`() {
        jar.saveFromResponse(url, listOf(cookie("login-a")))
        val before = BillPayWorker.sessionKey(api)
        jar.saveFromResponse(url, listOf(cookie("login-b")))
        assertNotEquals(before, BillPayWorker.sessionKey(api))
        api.clearCookies()
        assertNull(BillPayWorker.sessionKey(api))
    }

    @Test
    fun `same token on another server cannot reuse payment authorization`() {
        jar.saveFromResponse(url, listOf(cookie("login-a", "__Secure-better-auth.session_token")))
        val before = BillPayWorker.sessionKey(api)
        api.repoint("https://another.example.com")
        val other = "https://another.example.com".toHttpUrl()
        jar.saveFromResponse(other, listOf(Cookie.Builder()
            .name("__Secure-better-auth.session_token").value("login-a")
            .domain(other.host).path("/").secure().build()))
        assertNotEquals(before, BillPayWorker.sessionKey(api))
    }
}
