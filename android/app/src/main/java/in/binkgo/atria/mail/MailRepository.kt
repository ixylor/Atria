package `in`.binkgo.atria.mail

import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.ApiResult
import java.net.URLEncoder
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One message as a row can show it. */
@Serializable
data class MailSummary(
    val id: String,
    val accountId: String,
    val fromName: String? = null,
    val fromEmail: String,
    val subject: String? = null,
    val snippet: String? = null,
    /** ISO-8601 as the server wrote it. Parsed for display in [MailDates]. */
    val sentAt: String,
    val isRead: Boolean = false,
    val category: String? = null,
    val importance: String? = null,
    val hasAttachments: Boolean = false,
) {
    val sender: String
        get() = fromName ?: fromEmail
}

@Serializable
data class MailRecipients(
    val to: List<String> = emptyList(),
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
)

@Serializable
data class MailAttachment(
    val id: String,
    val filename: String,
    val mimeType: String? = null,
    val size: Long = 0,
)

/** One message opened. */
@Serializable
data class MailDetail(
    val id: String,
    val accountId: String,
    val fromName: String? = null,
    val fromEmail: String,
    val subject: String? = null,
    val snippet: String? = null,
    val sentAt: String,
    val isRead: Boolean = false,
    val category: String? = null,
    val importance: String? = null,
    val recipients: MailRecipients = MailRecipients(),
    val bodyText: String? = null,
    val bodyHtml: String? = null,
    val attachments: List<MailAttachment> = emptyList(),
)

@Serializable
data class MailAccount(
    val id: String,
    val provider: String,
    val email: String,
    val status: String,
    val syncWindowDays: Int? = null,
    val backfillDone: Boolean = false,
)

data class MailPage(val messages: List<MailSummary>, val nextCursor: String?)

/** What one call to the ingest drain did. */
data class SyncOutcome(val ingested: Int, val done: Boolean)

/** What one call to the classification drain did. */
data class ClassifyOutcome(val classified: Int, val remaining: Int, val done: Boolean)

@Serializable private data class MessagesBody(val messages: List<MailSummary>, val nextCursor: String? = null)

@Serializable private data class MessageBody(val message: MailDetail)

@Serializable private data class AccountsBody(val accounts: List<MailAccount>)

@Serializable private data class SyncBody(val ingested: Int = 0, val done: Boolean = true)

@Serializable
private data class ClassifyBody(
    val classified: Int = 0,
    val remaining: Int = 0,
    val done: Boolean = true,
)

/**
 * The mail half of the server, as the phone sees it.
 *
 * Null means "the server did not answer" throughout — offline, or a lapsed
 * session — and never "there is no mail", for the same reason
 * [`in`.binkgo.atria.contacts.ContactsRepository] draws that distinction: an
 * outage that reads as an empty inbox is a worse lie than an error.
 *
 * The smart-inbox default is deliberately not encoded here. Sending no
 * `importance` parameter is what the server reads as High and Medium plus
 * anything not yet classified, so leaving it off means this client and the web
 * one cannot drift apart on what "the inbox" means.
 */
class MailRepository(private val api: ApiClient) {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    suspend fun accounts(): List<MailAccount>? {
        val body = (api.get("/api/mail/accounts") as? ApiResult.Ok)?.body ?: return null
        return runCatching { json.decodeFromString<AccountsBody>(body).accounts }.getOrNull()
    }

    /**
     * A page of the inbox.
     *
     * [importance] is null for the smart default, `"all"` for everything, or
     * one band. [unreadOnly] and [query] narrow it further.
     */
    suspend fun messages(
        importance: String? = null,
        category: String? = null,
        query: String? = null,
        unreadOnly: Boolean = false,
        cursor: String? = null,
    ): MailPage? {
        val params = buildList {
            importance?.let { add("importance=" + encode(it)) }
            category?.let { add("category=" + encode(it)) }
            query?.trim()?.takeIf { it.isNotEmpty() }?.let { add("q=" + encode(it)) }
            if (unreadOnly) add("unread=true")
            cursor?.let { add("cursor=" + encode(it)) }
        }
        val path = "/api/mail/messages" + if (params.isEmpty()) "" else "?" + params.joinToString("&")

        val body = (api.get(path) as? ApiResult.Ok)?.body ?: return null
        val parsed = runCatching { json.decodeFromString<MessagesBody>(body) }.getOrNull() ?: return null
        return MailPage(parsed.messages, parsed.nextCursor)
    }

    /** Drops the connection and its tokens. Synced messages stay. */
    suspend fun disconnect(accountId: String): Boolean =
        api.delete("/api/mail/accounts/$accountId") is ApiResult.Ok

    /**
     * Where a browser is sent to connect a mailbox.
     *
     * The consent flow is a browser round trip and cannot happen inside the
     * app's own HTTP client: the app's session cookie lives in OkHttp's jar,
     * so the browser arrives signed out and the server sends it to the login
     * page first. That is why this is a URL for an Intent rather than a call.
     */
    fun connectUrl(syncWindowDays: Int?): String =
        "${api.baseUrl}/api/mail/connect/gmail?syncWindowDays=" + (syncWindowDays?.toString() ?: "all")

    suspend fun detail(id: String): MailDetail? {
        val body = (api.get("/api/mail/messages/$id") as? ApiResult.Ok)?.body ?: return null
        return runCatching { json.decodeFromString<MessageBody>(body).message }.getOrNull()
    }

    suspend fun setRead(id: String, isRead: Boolean): Boolean =
        api.patchJson("/api/mail/messages/$id", """{"isRead":$isRead}""") is ApiResult.Ok

    /** One page of ingest. Null when the server did not answer. */
    suspend fun sync(): SyncOutcome? {
        val body = (api.postJson("/api/mail/sync") as? ApiResult.Ok)?.body ?: return null
        val parsed = runCatching { json.decodeFromString<SyncBody>(body) }.getOrNull() ?: return null
        return SyncOutcome(parsed.ingested, parsed.done)
    }

    /**
     * One batch of classification.
     *
     * A 503 — the server's answer when Azure is unreachable — arrives here as
     * null, which the worker treats as "stop draining and try next time"
     * rather than as a failure. The mail is already stored either way.
     */
    suspend fun classify(): ClassifyOutcome? {
        val body = (api.postJson("/api/mail/classify") as? ApiResult.Ok)?.body ?: return null
        val parsed = runCatching { json.decodeFromString<ClassifyBody>(body) }.getOrNull() ?: return null
        return ClassifyOutcome(parsed.classified, parsed.remaining, parsed.done)
    }

    /** Absolute, like contact photos, because the server does not know this host. */
    fun attachmentUrl(messageId: String, attachmentId: String): String =
        "${api.baseUrl}/api/mail/messages/$messageId/attachments/$attachmentId"

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
