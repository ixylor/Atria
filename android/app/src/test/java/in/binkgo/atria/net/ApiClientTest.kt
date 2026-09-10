package `in`.binkgo.atria.net

import `in`.binkgo.atria.BuildConfig
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

// Named distinctly from PersistentCookieJarTest's FakeCookieStore: Kotlin
// top-level classes get one JVM class name per package regardless of
// `private` file-scoping, so two files declaring `private class FakeCookieStore`
// in this package collide with "Redeclaration" at compile time.
private class StubCookieStore : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

class ApiClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: ApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client =
            ApiClient(
                server.url("/").toString().trimEnd('/'),
                PersistentCookieJar(StubCookieStore()),
            )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    // Better Auth answers 415 to a POST without this header, as CSRF
    // hardening. The empty body is what carries it.
    @Test
    fun `a POST declares a JSON content type and sends a body`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"nonce":"n"}"""))

        client.postJson("/api/auth/telegram/start")

        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertTrue(recorded.getHeader("content-type")!!.startsWith("application/json"))
        assertEquals("{}", recorded.body.readUtf8())
    }

    @Test
    fun `a successful GET returns the body`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"items":[]}"""))

        assertEquals(ApiResult.Ok("""{"items":[]}"""), client.get("/api/files/manifest"))
    }

    @Test
    fun `a 401 maps to Unauthorized`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"unauthorized"}"""))

        assertEquals(ApiResult.Unauthorized, client.get("/api/files/manifest"))
    }

    @Test
    fun `a 500 maps to ServerError carrying the status`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))

        assertEquals(ApiResult.ServerError(503), client.get("/api/files/manifest"))
    }

    @Test
    fun `an unreachable server maps to Offline rather than throwing`() = runTest {
        server.shutdown()

        val result = client.get("/api/files/manifest")

        assertTrue("expected Offline but got $result", result is ApiResult.Offline)
    }

    @Test
    fun `a cookie set by one response is sent on the next request`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("{}")
                .addHeader("Set-Cookie", "better-auth.session_token=tok; Path=/"),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        client.postJson("/api/auth/telegram/start")
        server.takeRequest()
        client.get("/api/files/manifest")

        val second = server.takeRequest()
        assertTrue(second.getHeader("Cookie")!!.contains("better-auth.session_token=tok"))
    }

    // A 401 must empty the jar, or the rejected cookie is resent forever and
    // the app can never log in again.
    @Test
    fun `a 401 clears the cookie jar`() = runTest {
        val jar = PersistentCookieJar(StubCookieStore())
        val client = ApiClient(server.url("/").toString().trimEnd('/'), jar)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("{}")
                .addHeader("Set-Cookie", "better-auth.session_token=tok; Path=/"),
        )
        server.enqueue(MockResponse().setResponseCode(401))

        client.get("/a")
        client.get("/b")

        assertEquals(emptyList<okhttp3.Cookie>(), jar.loadForRequest(server.url("/")))
    }
}

class ServerUrlTest {
    @Test
    fun `an override wins over the build default`() {
        assertEquals("https://drive.example.com", ServerUrl.resolve("https://drive.example.com"))
    }

    @Test
    fun `a blank or absent override falls back to the build default`() {
        assertEquals(BuildConfig.DEFAULT_SERVER_URL, ServerUrl.resolve("   "))
        assertEquals(BuildConfig.DEFAULT_SERVER_URL, ServerUrl.resolve(null))
    }

    // Every call site builds baseUrl + "/api/…", so a stored trailing slash
    // would produce "//api/…" and a 404 that reads like a routing bug.
    @Test
    fun `a trailing slash is trimmed`() {
        assertEquals("https://drive.example.com", ServerUrl.resolve("https://drive.example.com/"))
    }

    @Test
    fun `the build default is production, not an emulator alias`() {
        // A debug APK on a real phone used to point at 10.0.2.2, which only
        // the emulator can reach.
        assertEquals("https://v-drive-eight.vercel.app", BuildConfig.DEFAULT_SERVER_URL)
    }

    /**
     * A tunnel address used to be discarded on the theory that it could only be
     * stale residue from before there was a deployment. That overruled the
     * person developing against a local server through a tunnel: they typed the
     * address in and the app put the build default back, so the setting looked
     * like it reverted itself for no reason.
     *
     * A tunnel that really is dead surfaces as `AppUiState.Unreachable`, which
     * offers the address as an editable field — telling the user and letting
     * them fix it, rather than silently overruling what they typed.
     */
    @Test
    fun `a tunnel address the user typed is kept`() {
        for (url in
            listOf(
                "https://75ae-2401-4900.ngrok-free.app",
                "https://abc123.ngrok.io",
                "https://xyz.ngrok.app",
                "https://demo.loca.lt",
                "https://foo.trycloudflare.com",
            )) {
            assertEquals(url, ServerUrl.resolve(url))
        }
    }

    @Test
    fun `an ordinary host is left alone`() {
        assertEquals(
            "https://ngrokked.example.com",
            ServerUrl.resolve("https://ngrokked.example.com"),
        )
    }

    /** A LAN address is a deliberate choice, not dead residue. */
    @Test
    fun `a local address is kept`() {
        assertEquals("http://192.168.1.20:3000", ServerUrl.resolve("http://192.168.1.20:3000"))
    }
}
