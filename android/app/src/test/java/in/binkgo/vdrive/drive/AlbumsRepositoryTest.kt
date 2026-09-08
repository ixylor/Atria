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

private class AlbumsCookieStore : CookieStore {
    private var json: String? = null

    override fun load(): String? = json

    override fun save(json: String) {
        this.json = json
    }
}

class AlbumsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: AlbumsRepository
    private lateinit var api: ApiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api =
            ApiClient(
                server.url("/").toString().trimEnd('/'),
                PersistentCookieJar(AlbumsCookieStore()),
            )
        repository = AlbumsRepository(api)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun respond(body: String, code: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    // --- Listing ---------------------------------------------------------

    @Test
    fun `separates albums you own from albums shared with you`() = runTest {
        respond(
            """
            {"mine":[{"id":"a1","name":"Goa","itemCount":3,"coverNodeId":"n1",
            "updatedAt":"2026-09-08T10:00:00.000Z"}],
            "shared":[{"id":"a2","name":"Wedding","itemCount":9,"coverNodeId":null,
            "updatedAt":"2026-09-07T10:00:00.000Z"}]}
            """
                .trimIndent()
        )

        val lists = repository.list()!!

        assertEquals(listOf("Goa"), lists.mine.map { it.name })
        assertEquals(listOf("Wedding"), lists.shared.map { it.name })
        assertNull(lists.shared[0].coverNodeId)
    }

    @Test
    fun `an account with no albums is not a failure`() = runTest {
        respond("""{"mine":[],"shared":[]}""")

        val lists = repository.list()!!

        assertTrue(lists.mine.isEmpty())
        assertTrue(lists.shared.isEmpty())
    }

    /** Null has to stay distinguishable from empty, or an outage reads as data loss. */
    @Test
    fun `answers null when the drive cannot be reached`() = runTest {
        respond("""{"error":"unauthorized"}""", code = 401)

        assertNull(repository.list())
    }

    // --- Detail ----------------------------------------------------------

    @Test
    fun `reads an album you own, with its shares`() = runTest {
        respond(
            """
            {"album":{"id":"a1","name":"Goa"},
            "access":{"as":"owner","view":true,"download":true},
            "photos":[{"id":"n1","name":"IMG.jpg","size":10,
            "createdAt":"2026-09-08T10:00:00.000Z","width":4,"height":3}],
            "shares":[{"id":"s1","kind":"public","token":"tok","allowDownload":true,
            "revokedAt":null,"lastViewedAt":null}]}
            """
                .trimIndent()
        )

        val detail = repository.detail("a1")!!

        assertTrue(detail.isOwner)
        assertEquals(1, detail.photos.size)
        assertTrue(detail.shares.single().isPublic)
        assertFalse(detail.shares.single().isRevoked)
    }

    /**
     * A recipient must not be shown the sharing controls. The server already
     * withholds the share list from them; this pins that the client agrees
     * rather than deciding for itself.
     */
    @Test
    fun `a recipient is not treated as the owner`() = runTest {
        respond(
            """
            {"album":{"id":"a1","name":"Goa"},
            "access":{"as":"recipient","view":true,"download":false},
            "photos":[],"shares":[]}
            """
                .trimIndent()
        )

        val detail = repository.detail("a1")!!

        assertFalse(detail.isOwner)
        assertFalse(detail.canDownload)
    }

    // --- Creating --------------------------------------------------------

    @Test
    fun `creates an album from the chosen photos`() = runTest {
        respond(
            """{"album":{"id":"a1","name":"Goa","itemCount":2,"coverNodeId":"n1",
            "updatedAt":"2026-09-08T10:00:00.000Z"}}"""
                .trimIndent(),
            code = 201,
        )

        val created = repository.create("Goa", listOf("n1", "n2"))

        assertTrue("$created", created is CreateAlbumResult.Created)
        assertEquals("a1", (created as CreateAlbumResult.Created).album.id)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/albums", request.path)
        val body = request.body.readUtf8()
        assertTrue(body, body.contains("\"name\":\"Goa\""))
        assertTrue(body, body.contains("\"n1\""))
    }

    /** The server answers 409 for a name the owner already used. */
    @Test
    fun `reports a name clash as a name clash`() = runTest {
        respond("""{"error":"name-taken"}""", code = 409)

        assertEquals(CreateAlbumResult.NameTaken, repository.create("Goa", listOf("n1")))
    }

    /**
     * The bug this replaced: every failure was folded into one null and the
     * UI called all of them "name taken", so a 500 sent the user off
     * renaming an album that was never going to save.
     */
    @Test
    fun `does not call a server fault a name clash`() = runTest {
        respond("""{"error":"boom"}""", code = 500)

        assertEquals(CreateAlbumResult.Failed(500), repository.create("Goa", listOf("n1")))
    }

    @Test
    fun `does not call an expired session a name clash`() = runTest {
        respond("""{"error":"unauthorized"}""", code = 401)

        assertEquals(CreateAlbumResult.Failed(401), repository.create("Goa", listOf("n1")))
    }

    @Test
    fun `treats a success body it cannot parse as a failure, not a creation`() = runTest {
        respond("not json", code = 201)

        assertEquals(CreateAlbumResult.Failed(201), repository.create("Goa", listOf("n1")))
    }

    // --- Sharing ---------------------------------------------------------

    @Test
    fun `creates a public link`() = runTest {
        respond("""{"share":{"id":"s1","kind":"public","token":"tok","allowDownload":true}}""", 201)

        val share = repository.sharePublicly("a1", allowDownload = true)!!

        assertEquals("tok", share.token)
        val request = server.takeRequest()
        assertEquals("/api/albums/a1/shares", request.path)
        assertTrue(request.body.readUtf8().contains("\"kind\":\"public\""))
    }

    @Test
    fun `creates a view-only link when downloads are withheld`() = runTest {
        respond("""{"share":{"id":"s1","kind":"public","token":"t","allowDownload":false}}""", 201)

        repository.sharePublicly("a1", allowDownload = false)

        assertTrue(server.takeRequest().body.readUtf8().contains("\"allowDownload\":false"))
    }

    @Test
    fun `shares with one Telegram account`() = runTest {
        respond(
            """{"share":{"id":"s1","kind":"telegram","telegramUserId":"4242",
            "allowDownload":true}}"""
                .trimIndent(),
            201,
        )

        val share = repository.shareWithTelegram("a1", "4242", allowDownload = true)!!

        assertEquals("4242", share.telegramUserId)
        assertFalse(share.isPublic)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body, body.contains("\"telegramUserId\":\"4242\""))
    }

    /** A Telegram share carries no token, and the model must not invent one. */
    @Test
    fun `a telegram share has no link to copy`() = runTest {
        respond("""{"share":{"id":"s1","kind":"telegram","telegramUserId":"42"}}""", 201)

        assertNull(repository.shareWithTelegram("a1", "42", allowDownload = true)!!.token)
    }

    @Test
    fun `revokes a share`() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))

        assertTrue(repository.revoke("s1"))

        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/shares/s1", request.path)
    }

    @Test
    fun `reports a failed revoke rather than pretending it worked`() = runTest {
        respond("""{"error":"unauthorized"}""", code = 401)

        assertFalse(repository.revoke("s1"))
    }

    // --- Items and deletion ----------------------------------------------

    @Test
    fun `removes items with the ids in the body`() = runTest {
        respond("""{"removed":1}""")

        assertTrue(repository.removeItems("a1", listOf("n1")))

        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/albums/a1/items", request.path)
        assertTrue(request.body.readUtf8().contains("\"n1\""))
    }

    @Test
    fun `deletes an album`() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))

        assertTrue(repository.delete("a1"))
        assertEquals("/api/albums/a1", server.takeRequest().path)
    }

    // --- Link building ---------------------------------------------------

    /**
     * Built from the client's base URL, so a link copied on a phone pointed at
     * a tunnel is a link that actually opens.
     */
    @Test
    fun `builds the public link against the server this install talks to`() {
        assertEquals("${api.baseUrl}/s/tok", repository.publicUrl("tok"))
    }
}
