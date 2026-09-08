package `in`.binkgo.vdrive.drive

import `in`.binkgo.vdrive.net.ApiClient
import `in`.binkgo.vdrive.net.CookieStore
import `in`.binkgo.vdrive.net.PersistentCookieJar
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class MemoryCookieStore : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

class RemoteMediaRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: RemoteMediaRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repository =
            RemoteMediaRepository(
                ApiClient(server.url("/").toString().trimEnd('/'), PersistentCookieJar(MemoryCookieStore()))
            )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun respond(body: String, code: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    @Test
    fun `reads a page of the drive`() = runTest {
        respond(
            """
            {"items":[{"id":"n1","name":"IMG_1.jpg","size":1024,"mimeType":"image/jpeg",
            "createdAt":"2026-09-08T10:00:00.000Z","width":1600,"height":1200}],
            "nextCursor":null}
            """
                .trimIndent()
        )

        val page = repository.page()

        assertEquals(1, page!!.items.size)
        assertEquals("IMG_1.jpg", page.items[0].name)
        assertEquals(1600, page.items[0].width)
        assertNull(page.nextCursor)
    }

    @Test
    fun `asks for the first page without a cursor`() = runTest {
        respond("""{"items":[],"nextCursor":null}""")

        repository.page()

        assertEquals("/api/files/media", server.takeRequest().path)
    }

    /**
     * The cursor carries `:` from the timestamp and a `|` separator. Sent raw
     * those are URL syntax, and a proxy is entitled to mangle them.
     */
    @Test
    fun `percent-encodes the cursor it echoes back`() = runTest {
        respond("""{"items":[],"nextCursor":null}""")

        repository.page(cursor = "2026-09-08T10:00:00.000Z|abc-123")

        val path = server.takeRequest().path!!
        assertTrue(path, path.startsWith("/api/files/media?cursor="))
        assertFalse("raw pipe survived: $path", path.contains("|"))
    }

    @Test
    fun `carries the cursor through when there is another page`() = runTest {
        respond("""{"items":[],"nextCursor":"2026-09-08T10:00:00.000Z|abc"}""")

        assertEquals("2026-09-08T10:00:00.000Z|abc", repository.page()!!.nextCursor)
    }

    /** Null distinguishes "could not ask" from "the drive is empty". */
    @Test
    fun `answers null when the server refuses`() = runTest {
        respond("""{"error":"unauthorized"}""", code = 401)

        assertNull(repository.page())
    }

    @Test
    fun `answers null rather than throwing on a malformed body`() = runTest {
        respond("not json at all")

        assertNull(repository.page())
    }

    @Test
    fun `tolerates a file with no preview and no mime type`() = runTest {
        respond(
            """{"items":[{"id":"n1","name":"notes.bin","size":5,
            "createdAt":"2026-09-08T10:00:00.000Z"}],"nextCursor":null}"""
                .trimIndent()
        )

        val item = repository.page()!!.items.single()

        assertNull(item.width)
        assertNull(item.mimeType)
        assertFalse(item.isVideo)
    }

    @Test
    fun `recognises a video by its mime type`() = runTest {
        respond(
            """{"items":[{"id":"n1","name":"clip.mp4","size":5,"mimeType":"video/mp4",
            "createdAt":"2026-09-08T10:00:00.000Z"}],"nextCursor":null}"""
                .trimIndent()
        )

        assertTrue(repository.page()!!.items.single().isVideo)
    }
}
