package `in`.binkgo.atria.ledger

import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.ApiResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * One loan, in one direction.
 *
 * [direction] is `lent` or `borrowed` and the amount is always positive; the
 * sign lives in the direction rather than in the number so a typo cannot turn
 * one into the other. [amountMinor] is a `Long` of minor units — see [Money]
 * for why nothing here is a `Double`.
 *
 * [occurredOn] is when the money moved and [createdAt] is when it was written
 * down. They differ whenever someone records a loan after the fact, and the
 * list sorts on the former while a stable tiebreak needs the latter.
 */
@Serializable
data class LedgerEntry(
    val id: String,
    val direction: String,
    val amountMinor: Long,
    val currency: String,
    val occurredOn: String,
    val note: String? = null,
    val createdAt: String,
) {
    val isLent: Boolean
        get() = direction == "lent"
}

/** What one contact owes, netted. Positive means they owe you. */
@Serializable
data class ContactBalance(
    val contactId: String,
    val displayName: String,
    val currency: String,
    val balanceMinor: Long,
)

/**
 * The two directions kept apart rather than netted.
 *
 * "You are owed 5,000 and you owe 5,000" and "you are square" are the same net
 * number and completely different situations, and only one of them means there
 * is nothing to settle.
 */
@Serializable
data class BalanceTotal(val currency: String, val owedToYou: Long, val owedByYou: Long)

/** One contact's ledger, with the balance the server computed for it. */
data class LedgerView(val entries: List<LedgerEntry>, val balanceMinor: Long, val currency: String)

/** Every non-zero balance, plus the per-currency totals. */
data class BalancesView(val balances: List<ContactBalance>, val totals: List<BalanceTotal>)

@Serializable
private data class LedgerBody(
    val entries: List<LedgerEntry> = emptyList(),
    val balanceMinor: Long = 0,
    val currency: String = "INR",
)

@Serializable
private data class BalancesBody(
    val balances: List<ContactBalance> = emptyList(),
    val totals: List<BalanceTotal> = emptyList(),
)

@Serializable
private data class NewEntryBody(
    val direction: String,
    val amountMinor: Long,
    val currency: String,
    val occurredOn: String,
    val note: String? = null,
)

/**
 * Who owes whom, over the same endpoints the web uses.
 *
 * The balance is read from the server rather than summed here: it is the
 * server's number that any other client sees, and a client that computed its
 * own would eventually disagree with the web page about how much a friend owes
 * — which is precisely the argument this feature exists to prevent.
 *
 * Null on failure, like the other repositories: a balance of zero is a
 * meaningful answer and an unreachable server must not be able to fake it.
 */
class LedgerRepository(private val api: ApiClient) {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    suspend fun forContact(contactId: String): LedgerView? {
        val body =
            (api.get("/api/contacts/$contactId/ledger") as? ApiResult.Ok)?.body ?: return null
        val parsed =
            runCatching { json.decodeFromString<LedgerBody>(body) }.getOrNull() ?: return null
        return LedgerView(
            entries = parsed.entries,
            balanceMinor = parsed.balanceMinor,
            currency = parsed.currency,
        )
    }

    /**
     * [currency] is fixed at INR here rather than exposed as a parameter: the
     * entry screen has no currency picker yet, and a default that silently
     * differed from what the server assumed would produce two balances that
     * never net against each other.
     */
    suspend fun add(
        contactId: String,
        direction: String,
        amountMinor: Long,
        occurredOn: String,
        note: String?,
    ): Boolean {
        val request =
            NewEntryBody(
                direction = direction,
                amountMinor = amountMinor,
                currency = "INR",
                occurredOn = occurredOn,
                note = note?.trim()?.takeIf { it.isNotEmpty() },
            )
        return api.postJson("/api/contacts/$contactId/ledger", json.encodeToString(request)) is
            ApiResult.Ok
    }

    suspend fun delete(entryId: String): Boolean =
        api.delete("/api/ledger/$entryId") is ApiResult.Ok

    suspend fun balances(): BalancesView? {
        val body = (api.get("/api/ledger/balances") as? ApiResult.Ok)?.body ?: return null
        val parsed =
            runCatching { json.decodeFromString<BalancesBody>(body) }.getOrNull() ?: return null
        return BalancesView(balances = parsed.balances, totals = parsed.totals)
    }
}
