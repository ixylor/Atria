package `in`.binkgo.atria.bills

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

/** Against the response shapes actually sent by the bills routes. */
class BillsRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var repository: BillsRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        repository =
            BillsRepository(
                ApiClient(server.url("/").toString().trimEnd('/'), PersistentCookieJar(MemoryCookieStore()))
            )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun respond(code: Int, body: String = "{}") {
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))
    }

    private val listBody =
        """
        {
          "today": "2026-09-24",
          "bills": [
            {"id":"b1","name":"Rent","amountMinor":1500000,"currency":"INR","repeat":"monthly",
             "firstDueOn":"2026-09-05","notes":null,"status":"due","nextDueOn":"2026-10-05","daysAway":11,
             "lastPayment":{"id":"p1","dueOn":"2026-09-05","paidOn":"2026-09-05","amountMinor":1500000,"currency":"INR","note":null}},
            {"id":"b2","name":"Power","amountMinor":null,"currency":"INR","repeat":"monthly",
             "firstDueOn":"2026-09-12","notes":null,"status":"overdue","nextDueOn":"2026-09-12","daysAway":-12,"lastPayment":null}
          ],
          "month": {"from":"2026-09-01","to":"2026-09-30","currency":"INR","dueMinor":1500000,"paidMinor":1500000,"unknownCount":1}
        }
        """.trimIndent()

    @Test
    fun `list decodes bills and the month and sends the phone's date`() = runTest {
        respond(200, listBody)

        val view = repository.list("2026-09-24")!!

        assertEquals("/api/bills?today=2026-09-24", server.takeRequest().path)
        assertEquals(listOf("Rent", "Power"), view.bills.map { it.name })
        assertNull(view.bills[1].amountMinor)
        assertTrue(view.bills[1].isOverdue)
        assertEquals("p1", view.bills[0].lastPayment?.id)
        assertEquals(1, view.month.unknownCount)
    }

    @Test
    fun `list is null on failure, never an empty list`() = runTest {
        respond(500)
        assertNull(repository.list("2026-09-24"))
        respond(200, "<html>tunnel page</html>")
        assertNull(repository.list("2026-09-24"))
    }

    @Test
    fun `missing collections are malformed responses rather than empty results`() = runTest {
        respond(200, """{"month":{"from":"2026-09-01","to":"2026-09-30"}}""")
        assertNull(repository.list("2026-09-24"))
        respond(200, "{}")
        assertNull(repository.due("2026-09-24", 3))
        respond(200, "{}")
        assertNull(repository.payments("b1"))
    }

    @Test
    fun `unauthorized and malformed history remain failures`() = runTest {
        respond(401)
        assertNull(repository.list("2026-09-24"))
        respond(200, "<html>offline</html>")
        assertNull(repository.payments("b1"))
        respond(401)
        assertEquals(PayResult.Failed, repository.pay("b1", "2026-09-05", "2026-09-24", 100, null))
    }

    @Test
    fun `due asks for the window and decodes`() = runTest {
        respond(200, """{"today":"2026-09-24","within":3,"bills":[]}""")

        assertEquals(emptyList<Bill>(), repository.due("2026-09-24", within = 3))
        assertEquals("/api/bills/due?within=3&today=2026-09-24", server.takeRequest().path)
    }

    @Test
    fun `create leaves out a varying amount rather than sending zero`() = runTest {
        respond(201, """{"bill":{"id":"b3"}}""")

        assertTrue(repository.create(BillInput(name = "Power", repeat = "monthly", firstDueOn = "2026-10-12")))

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"name\":\"Power\""))
        assertFalse(body.contains("amountMinor"))
    }

    @Test
    fun `update patches the bill`() = runTest {
        respond(200, """{"bill":{"id":"b1"}}""")

        assertTrue(repository.update("b1", BillInput(name = "Rent", amountMinor = 1_600_000, repeat = "monthly", firstDueOn = "2026-09-05")))
        val request = server.takeRequest()
        assertEquals("PATCH", request.method)
        assertEquals("/api/bills/b1", request.path)
    }

    @Test
    fun `pay reports paid, already paid and failed apart`() = runTest {
        respond(201, """{"payment":{"id":"p9"}}""")
        assertEquals(PayResult.Paid, repository.pay("b1", "2026-10-05", "2026-10-04", 1_500_000, "  "))
        val sent = server.takeRequest()
        assertEquals("/api/bills/b1/payments", sent.path)
        val body = sent.body.readUtf8()
        assertTrue(body.contains("\"dueOn\":\"2026-10-05\""))
        assertTrue(body.contains("\"paidOn\":\"2026-10-04\""))
        assertFalse(body.contains("note"))

        respond(409, """{"error":"already-paid"}""")
        assertEquals(PayResult.AlreadyPaid, repository.pay("b1", "2026-10-05", "2026-10-04", 1_500_000, null))

        respond(400, """{"error":"not-an-occurrence"}""")
        assertEquals(PayResult.Failed, repository.pay("b1", "2026-10-06", "2026-10-04", 1_500_000, null))

        respond(500)
        assertEquals(PayResult.Failed, repository.pay("b1", "2026-10-05", "2026-10-04", 1_500_000, null))
    }

    @Test
    fun `payments decodes the history`() = runTest {
        respond(200, """{"payments":[{"id":"p1","dueOn":"2026-09-05","paidOn":"2026-09-06","amountMinor":1500000,"currency":"INR","note":"UPI"}]}""")

        assertEquals("UPI", repository.payments("b1")!!.single().note)
        assertEquals("/api/bills/b1/payments", server.takeRequest().path)
    }

    @Test
    fun `undo and delete use DELETE on the right paths`() = runTest {
        respond(200, """{"deleted":true}""")
        assertTrue(repository.undo("b1", "p1"))
        assertEquals("/api/bills/b1/payments/p1", server.takeRequest().path)

        respond(404, """{"error":"not-found"}""")
        assertFalse(repository.delete("b1"))
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/bills/b1", request.path)
    }
}
