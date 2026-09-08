package `in`.binkgo.vdrive.drive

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

private class MemoryStore : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

class OnboardingRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: OnboardingRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repository =
            OnboardingRepository(
                ApiClient(server.url("/").toString().trimEnd('/'), PersistentCookieJar(MemoryStore()))
            )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun reply(code: Int, body: String) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    @Test
    fun `reads the status flag`() = runTest {
        reply(200, """{"needsOnboarding":true}""")

        assertEquals(true, repository.needsOnboarding())
        assertEquals("/api/onboarding/status", server.takeRequest().path)
    }

    // Null, not false: "we could not ask" and "the user is done" are different
    // answers, and the caller treats them differently.
    @Test
    fun `an unreadable status is undecided rather than false`() = runTest {
        reply(500, "")

        assertNull(repository.needsOnboarding())
    }

    @Test
    fun `lists discovered channels`() = runTest {
        reply(
            200,
            """{"channels":[{"id":"c1","chatId":"-1001","title":"Photos","selected":true}]}""",
        )

        val channels = repository.channels()
        assertEquals(1, channels?.size)
        assertEquals("Photos", channels?.first()?.label)
        assertTrue(channels?.first()?.selected == true)
    }

    // An empty list means "the bot is in none of your channels yet", which the
    // screen turns into an instruction. A failure must not be able to say that.
    @Test
    fun `a failed list yields null rather than an empty one`() = runTest {
        reply(502, "")

        assertNull(repository.channels())
    }

    @Test
    fun `an untitled channel falls back to its id for a label`() = runTest {
        reply(200, """{"channels":[{"id":"c1","chatId":"-1001","title":null,"selected":false}]}""")

        assertEquals("-1001", repository.channels()?.first()?.label)
    }

    @Test
    fun `a claim sends what the user typed and returns the channel`() = runTest {
        reply(
            200,
            """{"channel":{"id":"c9","chatId":"@mine","title":"Mine","selected":true}}""",
        )

        val result = repository.claim("  @mine  ")
        assertTrue(result is ClaimResult.Claimed)
        assertEquals("c9", (result as ClaimResult.Claimed).channel.id)

        val request = server.takeRequest()
        assertEquals("/api/onboarding/channels", request.path)
        // Trimmed: a trailing space pasted from a Telegram share sheet would
        // otherwise be a channel name Telegram has never heard of.
        assertEquals("""{"chat":"@mine"}""", request.body.readUtf8())
    }

    // Each slug has to survive as a distinct value, because the screen says
    // something different — and actionable — for every one of them.
    @Test
    fun `every documented claim error maps to its own result`() = runTest {
        reply(400, """{"error":"not-a-channel"}""")
        assertEquals(ClaimResult.NotAChannel, repository.claim("@x"))

        reply(400, """{"error":"bot-not-admin"}""")
        assertEquals(ClaimResult.BotNotAdmin, repository.claim("@x"))

        reply(409, """{"error":"already-claimed"}""")
        assertEquals(ClaimResult.AlreadyClaimed, repository.claim("@x"))

        reply(502, """{"error":"telegram-unreachable"}""")
        assertEquals(ClaimResult.TelegramUnreachable, repository.claim("@x"))
    }

    @Test
    fun `an unrecognised claim failure is reported as unavailable`() = runTest {
        reply(418, """{"error":"something-new"}""")

        assertEquals(ClaimResult.Unavailable, repository.claim("@x"))
    }

    @Test
    fun `selecting a channel reports success`() = runTest {
        reply(200, """{"ok":true}""")

        assertEquals(SelectResult.Selected, repository.select("c1"))

        val request = server.takeRequest()
        assertEquals("/api/onboarding/select", request.path)
        assertEquals("""{"channelId":"c1"}""", request.body.readUtf8())
    }

    @Test
    fun `a missing channel is distinct from any other select failure`() = runTest {
        reply(404, """{"error":"channel-not-found"}""")
        assertEquals(SelectResult.NotFound, repository.select("gone"))

        reply(500, "")
        assertEquals(SelectResult.Unavailable, repository.select("c1"))
    }
}
