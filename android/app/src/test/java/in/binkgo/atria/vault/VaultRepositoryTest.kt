package `in`.binkgo.atria.vault

import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.CookieStore
import `in`.binkgo.atria.net.PersistentCookieJar
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class MemoryCookies : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

class VaultRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: VaultRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repository =
            VaultRepository(
                ApiClient(server.url("/").toString().trimEnd('/'), PersistentCookieJar(MemoryCookies()))
            )
    }

    @After fun tearDown() = server.shutdown()

    private fun respond(code: Int, body: String = "{}", retryAfter: String? = null) {
        val response = MockResponse().setResponseCode(code).setBody(body)
        if (retryAfter != null) response.setHeader("retry-after", retryAfter)
        server.enqueue(response)
    }

    @Test fun `list sends today and parses the server's shape`() = runTest {
        respond(
            200,
            """
            {"today":"2026-09-24","documents":[{"id":"d1","type":"passport","title":null,
             "holderContactId":"c1","holderName":"Papa","number":"P1234567","issuedOn":null,
             "expiresOn":"2026-10-18","status":"soon","daysLeft":24,"fileCount":2,
             "previewGroupId":"g1"}]}
            """.trimIndent(),
        )

        val documents = repository.list("2026-09-24")!!

        assertEquals("/api/vault?today=2026-09-24", server.takeRequest().path)
        assertEquals(1, documents.size)
        assertEquals("Papa", documents[0].holderName)
        assertEquals(24, documents[0].daysLeft)
        assertEquals("g1", documents[0].previewGroupId)
    }

    @Test fun `list is null on failure, never empty`() = runTest {
        respond(500)
        assertNull(repository.list("2026-09-24"))
    }

    @Test fun `detail parses files`() = runTest {
        respond(
            200,
            """
            {"document":{"id":"d1","type":"insurance","title":"Car","holderContactId":null,
             "holderName":null,"number":null,"issuedOn":null,"expiresOn":null,"notes":"n",
             "status":"none","daysLeft":null,"files":[{"groupId":"g1","position":0,
             "fileName":"policy.pdf","mimeType":"application/pdf","sizeBytes":1000,
             "width":null,"height":null,"hasOriginal":true,"hasPreview":false}]}}
            """.trimIndent(),
        )

        val document = repository.detail("d1", "2026-09-24")!!

        assertTrue(document.files[0].isPdf)
        assertEquals("n", document.notes)
    }

    // PATCH replaces the row, so an emptied field must travel as null rather
    // than being left out and kept.
    @Test fun `create sends every field, nulls included`() = runTest {
        respond(201, """{"document":{"id":"d1","type":"pan","status":"none"}}""")

        repository.create(VaultInput("pan", null, null, "ABCDE1234F", null, null, null), "2026-09-24")

        val request = server.takeRequest()
        assertEquals("/api/vault?today=2026-09-24", request.path)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"title\":null"))
        assertTrue(body.contains("\"number\":\"ABCDE1234F\""))
    }

    @Test fun `expiring parses the total and milestones`() = runTest {
        respond(
            200,
            """
            {"today":"2026-09-24","within":90,"total":4,"documents":[{"id":"d1","type":"passport",
             "title":null,"holderName":"Papa","expiresOn":"2026-10-24","daysLeft":30,
             "status":"soon","milestone":"30"}]}
            """.trimIndent(),
        )

        val report = repository.expiring("2026-09-24", within = 90)!!

        assertEquals("/api/vault/expiring?today=2026-09-24&within=90", server.takeRequest().path)
        assertEquals(4, report.total)
        assertEquals("30", report.documents[0].milestone)
    }

    @Test fun `upload builds the query and reports success`() = runTest {
        respond(200, """{"stored":true}""")

        val outcome =
            repository.uploadFile("d1", "g1", "original", "image/jpeg", byteArrayOf(1, 2), "Front page.jpg", 1200, 800)

        assertEquals(UploadOutcome.Stored, outcome)
        val path = server.takeRequest().path!!
        assertTrue(path.startsWith("/api/vault/d1/files?variant=original&group=g1&type=image%2Fjpeg"))
        assertTrue(path.contains("name=Front+page.jpg"))
        assertTrue(path.contains("&w=1200&h=800"))
    }

    @Test fun `a rate limit carries telegram's wait`() = runTest {
        respond(429, """{"error":"rate-limited","retryAfter":7}""", retryAfter = "7")

        val outcome = repository.uploadFile("d1", "g1", "original", "image/jpeg", byteArrayOf(1), null, null, null)

        assertEquals(UploadOutcome.RateLimited(7), outcome)
    }

    @Test fun `413 and 415 are told apart from failure`() = runTest {
        respond(413)
        respond(415)
        respond(502)

        assertEquals(UploadOutcome.TooLarge, repository.uploadFile("d", "g", "original", "application/pdf", byteArrayOf(1), null, null, null))
        assertEquals(UploadOutcome.Unsupported, repository.uploadFile("d", "g", "original", "image/gif", byteArrayOf(1), null, null, null))
        assertEquals(UploadOutcome.Failed, repository.uploadFile("d", "g", "original", "image/jpeg", byteArrayOf(1), null, null, null))
    }
}
