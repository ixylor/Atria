package `in`.binkgo.atria.events

import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.CookieStore
import `in`.binkgo.atria.net.PersistentCookieJar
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

/**
 * The calendar's reads and writes, against the shapes the server actually
 * sends.
 *
 * The bodies below are copied from the real responses rather than invented,
 * because the bug this file was written for was exactly a body that did not
 * look the way the client assumed: `GET /api/events` returns *occurrences*,
 * which carry the day they fall on, while `POST` and `PATCH` return the
 * *stored row*, which does not. Decoding one as the other threw, and a created
 * event was reported to the user as a failure while sitting in the database.
 */
class EventsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: EventsRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repository =
            EventsRepository(
                ApiClient(
                    server.url("/").toString().trimEnd('/'),
                    PersistentCookieJar(MemoryCookieStore()),
                )
            )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun respond(code: Int, body: String) {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    /** As `GET /api/events` sends it: an occurrence, with `date` and `repeatOccurrence`. */
    private val occurrenceBody =
        """
        {
          "from": "2026-09-01",
          "to": "2026-09-30",
          "events": [
            {
              "id": "8d5335dc-ae43-4767-a39f-58722b4040fa",
              "title": "test",
              "notes": null,
              "startsOn": "2026-09-10",
              "startsAtMinutes": null,
              "endsAtMinutes": null,
              "allDay": true,
              "repeatsYearly": false,
              "location": null,
              "createdAt": "2026-09-10T05:37:28.192Z",
              "updatedAt": "2026-09-10T05:37:28.192Z",
              "date": "2026-09-10",
              "repeatOccurrence": false
            }
          ]
        }
        """
            .trimIndent()

    /**
     * As `POST /api/events` sends it: the stored row, with **no** `date` and no
     * `repeatOccurrence`. This is the body that used to make a successful
     * create look like a failure.
     */
    private val storedBody =
        """
        {
          "event": {
            "id": "8d5335dc-ae43-4767-a39f-58722b4040fa",
            "title": "test",
            "notes": null,
            "startsOn": "2026-09-10",
            "startsAtMinutes": null,
            "endsAtMinutes": null,
            "allDay": true,
            "repeatsYearly": false,
            "location": null,
            "createdAt": "2026-09-10T05:37:28.192Z",
            "updatedAt": "2026-09-10T05:37:28.192Z"
          }
        }
        """
            .trimIndent()

    @Test
    fun `reads the occurrences in a window`() = runTest {
        respond(200, occurrenceBody)

        val events = repository.between("2026-09-01", "2026-09-30")

        assertEquals(1, events?.size)
        assertEquals("test", events?.first()?.title)
        assertEquals("2026-09-10", events?.first()?.date)
        assertTrue(events?.first()?.allDay == true)

        val request = server.takeRequest()
        assertEquals("/api/events?from=2026-09-01&to=2026-09-30", request.path)
    }

    @Test
    fun `a created event is reported as saved, not as a failure`() = runTest {
        respond(201, storedBody)

        val saved = repository.create(EventInput(title = "test", startsOn = "2026-09-10"))

        assertEquals("8d5335dc-ae43-4767-a39f-58722b4040fa", saved?.id)
        assertEquals("2026-09-10", saved?.startsOn)
    }

    @Test
    fun `an edited event is reported as saved`() = runTest {
        respond(200, storedBody)

        val saved =
            repository.update(
                "8d5335dc-ae43-4767-a39f-58722b4040fa",
                EventInput(title = "test", startsOn = "2026-09-10"),
            )

        assertEquals("2026-09-10", saved?.startsOn)
        assertEquals("PATCH", server.takeRequest().method)
    }

    @Test
    fun `an all-day event sends the flag the server checks against the time`() = runTest {
        respond(201, storedBody)
        repository.create(EventInput(title = "test", startsOn = "2026-09-10"))

        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"allDay\":true"))

        respond(201, storedBody)
        repository.create(
            EventInput(title = "test", startsOn = "2026-09-10", startsAtMinutes = 540)
        )

        val timed = server.takeRequest().body.readUtf8()
        assertTrue(timed.contains("\"allDay\":false"))
        assertTrue(timed.contains("\"startsAtMinutes\":540"))
    }

    @Test
    fun `a refused read answers null rather than an empty month`() = runTest {
        respond(500, "")

        // Null, not emptyList: a diary that could not be reached must never
        // render as a diary with nothing in it.
        assertNull(repository.between("2026-09-01", "2026-09-30"))
    }

    @Test
    fun `a refused write answers null and a refused delete answers false`() = runTest {
        respond(500, "")
        assertNull(repository.create(EventInput(title = "test", startsOn = "2026-09-10")))

        respond(500, "")
        assertFalse(repository.delete("8d5335dc-ae43-4767-a39f-58722b4040fa"))
    }
}
