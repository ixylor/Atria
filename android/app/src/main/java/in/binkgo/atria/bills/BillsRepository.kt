package `in`.binkgo.atria.bills

import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.ApiResult
import java.net.URLEncoder
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** One occurrence paid. [dueOn] is the occurrence; [paidOn] is when the money left. */
@Serializable
data class BillPayment(
    val id: String,
    val dueOn: String,
    val paidOn: String,
    val amountMinor: Long,
    val currency: String = "INR",
    val note: String? = null,
)

/**
 * A bill with its state for the day that was asked about.
 *
 * [status] is `overdue | due | done`, computed by the server from the anchor
 * and the payments — never here, so the phone and the web cannot disagree about
 * whether rent is late. [amountMinor] is null when the amount varies.
 * [nextDueOn] is the occurrence a payment would pay: the overdue one, or the
 * next due; null only for a paid one-off.
 */
@Serializable
data class Bill(
    val id: String,
    val name: String,
    val amountMinor: Long? = null,
    val currency: String = "INR",
    /** `monthly | yearly | once` */
    val repeat: String,
    val firstDueOn: String,
    val notes: String? = null,
    val status: String,
    val nextDueOn: String? = null,
    val daysAway: Int? = null,
    val lastPayment: BillPayment? = null,
) {
    val isOverdue: Boolean
        get() = status == "overdue"

    val isDone: Boolean
        get() = status == "done"
}

@Serializable
data class MonthSummary(
    val from: String,
    val to: String,
    val currency: String = "INR",
    val dueMinor: Long = 0,
    val paidMinor: Long = 0,
    val unknownCount: Int = 0,
)

data class BillsView(val bills: List<Bill>, val month: MonthSummary)

/** The editable fields. A null [amountMinor] is left out of the JSON: "varies". */
@Serializable
data class BillInput(
    val name: String,
    val amountMinor: Long? = null,
    val repeat: String,
    val firstDueOn: String,
    val notes: String? = null,
)

/** A payment's outcome. [AlreadyPaid] is the server's 409 — not an error to a person. */
sealed interface PayResult {
    data object Paid : PayResult

    data object AlreadyPaid : PayResult

    data object Failed : PayResult
}

@Serializable
private data class BillsBody(val bills: List<Bill>, val month: MonthSummary)

@Serializable
private data class DueBody(val bills: List<Bill>)

@Serializable
private data class PaymentsBody(val payments: List<BillPayment>)

@Serializable
private data class NewPaymentBody(
    val dueOn: String,
    val paidOn: String,
    val amountMinor: Long,
    val note: String? = null,
)

/**
 * Bills over `/api/bills`.
 *
 * Null on failure, like the other repositories: "no bills" is a real answer and
 * an unreachable server must not be able to fake it. Writes answer a Boolean,
 * and the screen re-reads the list rather than decoding the stored row — the
 * row has no status, which is the mistake `EventsRepositoryTest` exists for.
 */
class BillsRepository(private val api: ApiClient) {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    /** [today] is the phone's local date — see `OccasionsRepository.upcoming`. */
    suspend fun list(today: String): BillsView? {
        val body = (api.get("/api/bills?today=" + encode(today)) as? ApiResult.Ok)?.body ?: return null
        val parsed = runCatching { json.decodeFromString<BillsBody>(body) }.getOrNull() ?: return null
        return BillsView(parsed.bills, parsed.month)
    }

    /** Overdue bills plus those due within [within] days — Today and the reminder. */
    suspend fun due(today: String, within: Int): List<Bill>? {
        val path = "/api/bills/due?within=$within&today=" + encode(today)
        val body = (api.get(path) as? ApiResult.Ok)?.body ?: return null
        return runCatching { json.decodeFromString<DueBody>(body).bills }.getOrNull()
    }

    suspend fun create(input: BillInput): Boolean =
        api.postJson("/api/bills", json.encodeToString(input)) is ApiResult.Ok

    suspend fun update(id: String, input: BillInput): Boolean =
        api.patchJson("/api/bills/$id", json.encodeToString(input)) is ApiResult.Ok

    suspend fun delete(id: String): Boolean = api.delete("/api/bills/$id") is ApiResult.Ok

    suspend fun payments(billId: String): List<BillPayment>? {
        val body = (api.get("/api/bills/$billId/payments") as? ApiResult.Ok)?.body ?: return null
        return runCatching { json.decodeFromString<PaymentsBody>(body).payments }.getOrNull()
    }

    suspend fun pay(billId: String, dueOn: String, paidOn: String, amountMinor: Long, note: String?): PayResult {
        val request =
            NewPaymentBody(
                dueOn = dueOn,
                paidOn = paidOn,
                amountMinor = amountMinor,
                note = note?.trim()?.takeIf { it.isNotEmpty() },
            )
        return when (val result = api.postJson("/api/bills/$billId/payments", json.encodeToString(request))) {
            is ApiResult.Ok -> PayResult.Paid
            is ApiResult.ServerError -> if (result.status == 409) PayResult.AlreadyPaid else PayResult.Failed
            else -> PayResult.Failed
        }
    }

    suspend fun undo(billId: String, paymentId: String): Boolean =
        api.delete("/api/bills/$billId/payments/$paymentId") is ApiResult.Ok

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
