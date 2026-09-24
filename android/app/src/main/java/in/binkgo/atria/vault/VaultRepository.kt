package `in`.binkgo.atria.vault

import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.ApiResult
import `in`.binkgo.atria.net.RawResult
import java.net.URLEncoder
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One row of the vault list. [status] is `expired | soon | ok | none`, from the server. */
@Serializable
data class VaultDocumentSummary(
    val id: String,
    val type: String,
    val title: String? = null,
    val holderContactId: String? = null,
    val holderName: String? = null,
    val number: String? = null,
    val issuedOn: String? = null,
    val expiresOn: String? = null,
    val status: String = "none",
    val daysLeft: Int? = null,
    val fileCount: Int = 0,
    val previewGroupId: String? = null,
)

/** One file of a document: an original, and a small JPEG preview for images. */
@Serializable
data class VaultFile(
    val groupId: String,
    val position: Int = 0,
    val fileName: String? = null,
    val mimeType: String,
    val sizeBytes: Long = 0,
    val width: Int? = null,
    val height: Int? = null,
    val hasOriginal: Boolean = true,
    val hasPreview: Boolean = false,
) {
    val isPdf: Boolean
        get() = mimeType == "application/pdf"

    val isImage: Boolean
        get() = mimeType.startsWith("image/")
}

@Serializable
data class VaultDocument(
    val id: String,
    val type: String,
    val title: String? = null,
    val holderContactId: String? = null,
    val holderName: String? = null,
    val number: String? = null,
    val issuedOn: String? = null,
    val expiresOn: String? = null,
    val notes: String? = null,
    val status: String = "none",
    val daysLeft: Int? = null,
    val files: List<VaultFile> = emptyList(),
)

/** What the reminder, Today and the Atria row read. Carries no number: all three are outside the lock. */
@Serializable
data class ExpiringDocument(
    val id: String,
    val type: String,
    val title: String? = null,
    val holderName: String? = null,
    val expiresOn: String,
    val daysLeft: Int,
    val status: String,
    val milestone: String? = null,
)

data class ExpiringReport(val total: Int, val documents: List<ExpiringDocument>)

/** A whole document as the form submits it. Every field is always sent, because PATCH replaces. */
data class VaultInput(
    val type: String,
    val title: String?,
    val holderContactId: String?,
    val number: String?,
    val issuedOn: String?,
    val expiresOn: String?,
    val notes: String?,
)

/** The upload answers the save loop acts on differently: wait, give up on this file, or retry later. */
sealed interface UploadOutcome {
    data object Stored : UploadOutcome

    data class RateLimited(val retryAfterSeconds: Long) : UploadOutcome

    data object TooLarge : UploadOutcome

    data object Unsupported : UploadOutcome

    data object Failed : UploadOutcome
}

@Serializable
private data class ListBody(val documents: List<VaultDocumentSummary> = emptyList())

@Serializable private data class DocumentBody(val document: VaultDocument)

@Serializable
private data class ExpiringBody(val total: Int = 0, val documents: List<ExpiringDocument> = emptyList())

/**
 * The vault's server calls.
 *
 * Null on failure rather than an empty list, as elsewhere: "no documents" is a
 * real answer, and an outage must never be able to pass for one.
 */
class VaultRepository(private val api: ApiClient) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun list(today: String): List<VaultDocumentSummary>? {
        val body = (api.get("/api/vault?today=" + encode(today)) as? ApiResult.Ok)?.body ?: return null
        return runCatching { json.decodeFromString<ListBody>(body).documents }.getOrNull()
    }

    suspend fun detail(id: String, today: String): VaultDocument? =
        unwrap(api.get("/api/vault/${encode(id)}?today=${encode(today)}"))

    suspend fun create(input: VaultInput, today: String): VaultDocument? =
        unwrap(api.postJson("/api/vault?today=" + encode(today), bodyOf(input)))

    suspend fun update(id: String, input: VaultInput, today: String): VaultDocument? =
        unwrap(api.patchJson("/api/vault/${encode(id)}?today=${encode(today)}", bodyOf(input)))

    suspend fun delete(id: String): Boolean = api.delete("/api/vault/${encode(id)}") is ApiResult.Ok

    suspend fun expiring(today: String, within: Int): ExpiringReport? {
        val path = "/api/vault/expiring?today=${encode(today)}&within=$within"
        val body = (api.get(path) as? ApiResult.Ok)?.body ?: return null
        return runCatching {
                json.decodeFromString<ExpiringBody>(body).let { ExpiringReport(it.total, it.documents) }
            }
            .getOrNull()
    }

    /**
     * One variant of one file. [groupId] is chosen by the caller once per file
     * and reused on every retry, which makes a retry an upsert on the server
     * rather than a second copy.
     */
    suspend fun uploadFile(
        documentId: String,
        groupId: String,
        variant: String,
        mimeType: String,
        bytes: ByteArray,
        fileName: String?,
        width: Int?,
        height: Int?,
    ): UploadOutcome {
        val params = buildList {
            add("variant=" + encode(variant))
            add("group=" + encode(groupId))
            add("type=" + encode(mimeType))
            fileName?.let { add("name=" + encode(it)) }
            width?.let { add("w=$it") }
            height?.let { add("h=$it") }
        }
        val path = "/api/vault/${encode(documentId)}/files?" + params.joinToString("&")
        return when (val answer = api.postBytes(path, bytes)) {
            is RawResult.Answered ->
                when {
                    answer.status in 200..299 -> UploadOutcome.Stored
                    answer.status == 429 -> UploadOutcome.RateLimited(answer.retryAfterSeconds ?: 5)
                    answer.status == 413 -> UploadOutcome.TooLarge
                    answer.status == 415 -> UploadOutcome.Unsupported
                    else -> UploadOutcome.Failed
                }
            is RawResult.Failed -> UploadOutcome.Failed
        }
    }

    /**
     * Bytes of one variant. The server answers `no-store`, so none of this
     * reaches OkHttp's disk cache, and callers must not add a cache of their own
     * beyond memory.
     */
    suspend fun fileBytes(documentId: String, groupId: String, variant: String): ByteArray? =
        api.getBytes(
            "/api/vault/${encode(documentId)}/files/${encode(groupId)}?variant=" + encode(variant)
        )

    suspend fun deleteFile(documentId: String, groupId: String): Boolean =
        api.delete("/api/vault/${encode(documentId)}/files/${encode(groupId)}") is ApiResult.Ok

    private fun unwrap(result: ApiResult<String>): VaultDocument? {
        val body = (result as? ApiResult.Ok)?.body ?: return null
        return runCatching { json.decodeFromString<DocumentBody>(body).document }.getOrNull()
    }

    private fun bodyOf(input: VaultInput): String =
        buildJsonObject {
                put("type", input.type)
                put("title", input.title)
                put("holderContactId", input.holderContactId)
                put("number", input.number)
                put("issuedOn", input.issuedOn)
                put("expiresOn", input.expiresOn)
                put("notes", input.notes)
            }
            .toString()

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
