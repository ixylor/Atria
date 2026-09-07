package `in`.binkgo.vdrive.auth

import app.cash.turbine.test
import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.CookieStore
import `in`.binkgo.vdrive.net.PersistentCookieJar
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeCookieStore : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

private fun status(value: String) =
    MockResponse().setResponseCode(200).setBody("""{"status":"$value"}""")

class TelegramLoginRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: TelegramLoginRepository

    private fun api() =
        ApiClient(server.url("/").toString().trimEnd('/'), PersistentCookieJar(FakeCookieStore()))

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        // 1 ms keeps the test instant; the interval is not what is under test.
        repository = TelegramLoginRepository(api(), pollIntervalMs = 1)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `start returns the nonce and deep link`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """{"nonce":"abc","url":"https://t.me/bot?start=abc","expiresAt":"2026-09-07T00:00:00.000Z"}""",
                ),
        )

        assertEquals(LoginStart("abc", "https://t.me/bot?start=abc"), repository.start())
        assertEquals("/api/auth/telegram/start", server.takeRequest().path)
    }

    @Test
    fun `start returns null when the server is unreachable`() = runTest {
        server.shutdown()

        assertNull(repository.start())
    }

    @Test
    fun `poll emits Pending until the nonce is bound, then Ok`() = runTest {
        server.enqueue(status("pending"))
        server.enqueue(status("pending"))
        server.enqueue(status("ok"))

        repository.poll("abc").test {
            assertEquals(LoginPoll.Pending, awaitItem())
            assertEquals(LoginPoll.Pending, awaitItem())
            assertEquals(LoginPoll.Ok, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `poll carries the nonce as a query parameter`() = runTest {
        server.enqueue(status("ok"))

        repository.poll("abc").test {
            assertEquals(LoginPoll.Ok, awaitItem())
            awaitComplete()
        }

        assertEquals("/api/auth/telegram/status?nonce=abc", server.takeRequest().path)
    }

    // The server answers "expired" for both "timed out" and "never existed",
    // deliberately, so the endpoint cannot be used to probe which nonces are
    // live. The app must not invent a distinction the server refuses to make.
    @Test
    fun `poll emits Expired and completes`() = runTest {
        server.enqueue(status("expired"))

        repository.poll("abc").test {
            assertEquals(LoginPoll.Expired, awaitItem())
            awaitComplete()
        }
    }

    /**
     * The clock is injected rather than waited out. A wall-clock deadline
     * checked under `runTest` is flaky: virtual time skips the delays, so almost
     * no real time passes and a real 5-minute ceiling would never be reached.
     */
    @Test
    fun `poll gives up once the deadline passes`() = runTest {
        server.enqueue(status("pending"))
        server.enqueue(status("pending"))
        var clock = 0L
        val impatient =
            TelegramLoginRepository(
                api(),
                pollIntervalMs = 1,
                timeoutMs = 100,
                now = { clock },
            )

        impatient.poll("abc").test {
            assertEquals(LoginPoll.Pending, awaitItem())
            clock = 500 // well past the 100 ms deadline
            assertEquals(LoginPoll.Expired, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `poll surfaces a server fault as Failed without ending the login`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(status("ok"))

        repository.poll("abc").test {
            assertTrue(awaitItem() is LoginPoll.Failed)
            assertEquals(LoginPoll.Ok, awaitItem())
            awaitComplete()
        }
    }
}
