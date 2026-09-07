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
import org.junit.Before
import org.junit.Test

private class FakeStore : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

private fun entry(id: String, size: Long) =
    """{"id":"$id","name":"IMG.jpg","size":$size,"sha256":"${"a".repeat(64)}"}"""

class ManifestRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: ManifestRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repository =
            ManifestRepository(
                ApiClient(server.url("/").toString().trimEnd('/'), PersistentCookieJar(FakeStore())),
            )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `sums a single page`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"items":[${entry("a", 10)},${entry("b", 32)}],"nextCursor":null}"""),
        )

        assertEquals(ManifestSummary(fileCount = 2, totalBytes = 42), repository.summary())
        assertEquals("/api/files/manifest", server.takeRequest().path)
    }

    // The manifest is paged, so a repository that reads only the first page
    // undercounts every drive with more than a page in it.
    @Test
    fun `follows nextCursor across pages`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"items":[${entry("a", 10)}],"nextCursor":"a"}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"items":[${entry("b", 5)}],"nextCursor":null}"""),
        )

        assertEquals(ManifestSummary(fileCount = 2, totalBytes = 15), repository.summary())
        assertEquals("/api/files/manifest", server.takeRequest().path)
        assertEquals("/api/files/manifest?cursor=a", server.takeRequest().path)
    }

    @Test
    fun `an empty drive summarises as zero`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"items":[],"nextCursor":null}"""),
        )

        assertEquals(ManifestSummary(0, 0), repository.summary())
    }

    @Test
    fun `a failure yields null rather than a partial count`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))

        assertNull(repository.summary())
    }
}
