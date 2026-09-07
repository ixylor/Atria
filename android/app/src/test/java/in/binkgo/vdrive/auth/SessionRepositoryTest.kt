package `in`.binkgo.vdrive.auth

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.CookieStore
import `in`.binkgo.vdrive.net.PersistentCookieJar
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

private class FakeStore : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

class SessionRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: SessionRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repository =
            SessionRepository(
                ApiClient(server.url("/").toString().trimEnd('/'), PersistentCookieJar(FakeStore())),
            )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `a session payload yields the user`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """{"session":{"id":"s1"},"user":{"id":"u1","name":"Vikas","email":"x@telegram.local"}}""",
                ),
        )

        assertEquals(SignedInUser("u1", "Vikas"), repository.current())
        assertEquals("/api/auth/get-session", server.takeRequest().path)
    }

    // Better Auth answers 200 with a null body when there is no session — not
    // 401. Reading only the status code would report everyone as signed in.
    @Test
    fun `a null body means no session`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("null"))

        assertNull(repository.current())
    }

    @Test
    fun `an empty body means no session`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody(""))

        assertNull(repository.current())
    }

    @Test
    fun `a 401 means no session`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))

        assertNull(repository.current())
    }

    @Test
    fun `an unreachable server means no session rather than a crash`() = runTest {
        server.shutdown()

        assertNull(repository.current())
    }
}
