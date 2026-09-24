package `in`.binkgo.atria.contacts

import `in`.binkgo.atria.net.ApiClient
import `in`.binkgo.atria.net.ApiResult
import `in`.binkgo.atria.net.RawResult
import java.net.URLEncoder
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One contact as it appears in a list: only what a row can show. */
@Serializable
data class ContactSummary(
    val id: String,
    val displayName: String,
    val organization: String? = null,
    val starred: Boolean = false,
    /** The primary phone, already picked by the server so rows agree with detail. */
    val phone: String? = null,
    val email: String? = null,
    val hasPhoto: Boolean = false,
)

/**
 * One repeated field — a phone, an email, an address, a custom date.
 *
 * [valueDate] and [valueHasYear] are the received pair; on send only
 * [valueDate] travels, carrying the year in the `--MM-dd` form when there is
 * none. See [PartialDate].
 */
@Serializable
data class ContactFieldDto(
    val kind: String,
    val label: String? = null,
    val value: String,
    val valueDate: String? = null,
    val valueHasYear: Boolean = true,
    val position: Int = 0,
)

/** One contact opened: everything the server stores about them. */
@Serializable
data class ContactDetail(
    val id: String,
    val displayName: String,
    val organization: String? = null,
    val starred: Boolean = false,
    val phone: String? = null,
    val email: String? = null,
    val hasPhoto: Boolean = false,
    val prefix: String? = null,
    val givenName: String? = null,
    val middleName: String? = null,
    val familyName: String? = null,
    val suffix: String? = null,
    val nickname: String? = null,
    val jobTitle: String? = null,
    val department: String? = null,
    val notes: String? = null,
    val birthday: String? = null,
    val birthdayHasYear: Boolean = true,
    val anniversary: String? = null,
    val anniversaryHasYear: Boolean = true,
    /** Set when this contact came from a phone's address book rather than the app. */
    val sourceKey: String? = null,
    val fields: List<ContactFieldDto> = emptyList(),
) {
    /**
     * The two halves the server sends rejoined, because every caller wants the
     * pair and none of them should be re-deriving "is the year real" from a
     * placeholder year.
     */
    val birthdayDate: PartialDate?
        get() = PartialDate.of(birthday, birthdayHasYear)

    val anniversaryDate: PartialDate?
        get() = PartialDate.of(anniversary, anniversaryHasYear)
}

/**
 * One page of contacts. [nextCursor] is null on the last page.
 *
 * [total] is only ever present on the first page of a query — see the
 * matching note on the server's `listContacts` — so later pages carry it as
 * null rather than repeating a number the caller already has.
 */
data class ContactPage(val contacts: List<ContactSummary>, val nextCursor: String?, val total: Int? = null)

/**
 * What an edit screen builds, before it becomes a request body.
 *
 * Dates are [PartialDate] rather than strings so the "no year" case cannot be
 * lost on the way down: the wire form is produced in one place, by
 * [PartialDate.toWire], instead of at every call site.
 */
data class ContactInput(
    val displayName: String? = null,
    val prefix: String? = null,
    val givenName: String? = null,
    val middleName: String? = null,
    val familyName: String? = null,
    val suffix: String? = null,
    val nickname: String? = null,
    val organization: String? = null,
    val jobTitle: String? = null,
    val department: String? = null,
    val birthday: PartialDate? = null,
    val anniversary: PartialDate? = null,
    val notes: String? = null,
    val starred: Boolean = false,
    val fields: List<ContactFieldDto> = emptyList(),
)

/** One contact's identity and change token, for the cheap half of a sync. */
data class SyncEntry(val sourceKey: String, val sourceHash: String)

/** What a push actually changed. Shown verbatim, so the counts stay separate. */
data class SyncResult(
    val created: Int,
    val updated: Int,
    val skipped: Int,
    /** Linked to a contact Atria already held rather than stored a second time. */
    val alreadyBackedUp: Int = 0,
)

/**
 * The cheap half of a sync, answered. [adopted] contacts were recognised under
 * a new key — after a reinstall, say — and re-linked instead of re-sent.
 */
data class SyncPlan(val stale: List<String>, val adopted: Int)

/** One copy of a person, as the duplicates preview lists it. */
@Serializable
data class DuplicateContact(val id: String, val displayName: String, val phone: String? = null)

/** One person stored more than once: the copy kept and the copies removed. */
@Serializable
data class DuplicateGroup(val keep: DuplicateContact, val remove: List<DuplicateContact> = emptyList())

@Serializable
data class DuplicateReport(val groups: List<DuplicateGroup> = emptyList(), val removable: Int = 0)

@Serializable
private data class ContactListBody(
    val contacts: List<ContactSummary> = emptyList(),
    val nextCursor: String? = null,
    val total: Int? = null,
)

@Serializable private data class ContactBody(val contact: ContactDetail)

@Serializable
private data class SyncPlanBody(val stale: List<String> = emptyList(), val adopted: Int = 0)

@Serializable private data class RemovedBody(val removed: Int = 0)

@Serializable
private data class SyncResultBody(
    val created: Int = 0,
    val updated: Int = 0,
    val skipped: Int = 0,
    val alreadyBackedUp: Int = 0,
)

/**
 * Contacts, over the same endpoints the web uses.
 *
 * Every method answers null (or false) on failure rather than throwing, which
 * is the convention across this app's repositories: the screens above have to
 * keep "could not reach your server" distinguishable from "you have no
 * contacts", or an outage reads as an emptied address book.
 */
class ContactsRepository(private val api: ApiClient) {
    private val json = Json {
        ignoreUnknownKeys = true
        // The server omits nulls on some fields; encoding ours the same way
        // keeps request bodies small and matches what the routes expect.
        explicitNulls = false
    }

    suspend fun list(query: String? = null, cursor: String? = null): ContactPage? {
        val params = buildList {
            query?.trim()?.takeIf { it.isNotEmpty() }?.let { add("q=" + encode(it)) }
            cursor?.let { add("cursor=" + encode(it)) }
        }
        val path = "/api/contacts" + if (params.isEmpty()) "" else "?" + params.joinToString("&")

        val body = (api.get(path) as? ApiResult.Ok)?.body ?: return null
        val parsed =
            runCatching { json.decodeFromString<ContactListBody>(body) }.getOrNull() ?: return null
        return ContactPage(contacts = parsed.contacts, nextCursor = parsed.nextCursor, total = parsed.total)
    }

    suspend fun detail(id: String): ContactDetail? = unwrap(api.get("/api/contacts/${encode(id)}"))

    suspend fun create(input: ContactInput): ContactDetail? =
        unwrap(api.postJson("/api/contacts", json.encodeToString(bodyOf(input))))

    suspend fun update(id: String, input: ContactInput): ContactDetail? =
        unwrap(api.patchJson("/api/contacts/$id", json.encodeToString(bodyOf(input))))

    suspend fun delete(id: String): Boolean = api.delete("/api/contacts/$id") is ApiResult.Ok

    /**
     * The URL Coil loads a contact's picture from.
     *
     * Absolute and built from the client's current base URL for the same reason
     * album links are: the server does not know which host this install reaches
     * it on. It carries no cache-busting token — the photo endpoint is behind
     * the session cookie and answers 404 until one is stored, so callers should
     * key their own reloads on [ContactDetail.hasPhoto].
     */
    fun photoUrl(id: String, variant: String = "preview"): String =
        "${api.baseUrl}/api/contacts/$id/photo?variant=" + encode(variant)

    /**
     * Uploads one photo variant.
     *
     * The dimensions and type travel in the query string rather than being
     * sniffed server-side: the bytes are already decoded here, so the sizes are
     * known for free, and a server that had to decode every upload to learn
     * them would be doing image work on the request path for nothing.
     */
    suspend fun uploadPhoto(
        id: String,
        bytes: ByteArray,
        width: Int,
        height: Int,
        mimeType: String,
        variant: String,
        source: String = "manual",
    ): Boolean {
        val path =
            "/api/contacts/$id/photo?variant=${encode(variant)}&w=$width&h=$height" +
                "&type=${encode(mimeType)}&source=${encode(source)}"
        val answer = api.postBytes(path, bytes)
        return answer is RawResult.Answered && answer.status in 200..299
    }

    suspend fun deletePhoto(id: String): Boolean =
        api.delete("/api/contacts/$id/photo") is ApiResult.Ok

    /**
     * Asks which of these contacts the server does not already have unchanged.
     *
     * This is what keeps a sync cheap: the phone sends a key and a hash per
     * contact — a few dozen bytes each — and only uploads the bodies that come
     * back stale. Sending every contact every time would move megabytes to
     * re-store what is already there.
     */
    suspend fun planSync(entries: List<SyncEntry>): SyncPlan? {
        val request = buildJsonObject {
            put(
                "entries",
                buildJsonArray {
                    entries.forEach { entry ->
                        add(
                            buildJsonObject {
                                put("sourceKey", entry.sourceKey)
                                put("sourceHash", entry.sourceHash)
                            }
                        )
                    }
                },
            )
        }

        val body =
            (api.postJson("/api/contacts/sync/plan", request.toString()) as? ApiResult.Ok)?.body
                ?: return null
        val parsed = runCatching { json.decodeFromString<SyncPlanBody>(body) }.getOrNull()
        return parsed?.let { SyncPlan(stale = it.stale, adopted = it.adopted) }
    }

    /** The same person stored more than once, without changing anything. */
    suspend fun duplicates(): DuplicateReport? {
        val body = (api.get("/api/contacts/duplicates") as? ApiResult.Ok)?.body ?: return null
        return runCatching { json.decodeFromString<DuplicateReport>(body) }.getOrNull()
    }

    /**
     * Removes every duplicate the server finds at the moment of the call — not
     * the ones a preview listed, so a stale preview cannot delete someone who
     * has stopped being a duplicate since. Answers how many went.
     */
    suspend fun removeDuplicates(): Int? {
        val body = (api.postJson("/api/contacts/duplicates") as? ApiResult.Ok)?.body ?: return null
        return runCatching { json.decodeFromString<RemovedBody>(body).removed }.getOrNull()
    }

    /**
     * Uploads the contacts a plan said were stale.
     *
     * [contacts] and [keys] are parallel: `contacts[i]` is identified by
     * `keys[i]`. They are separate lists rather than one pairing type because
     * [ContactInput] is also what the manual editor builds, and that has no
     * source key at all — folding one in would put a device-only concept into
     * every hand-typed contact.
     */
    suspend fun pushSync(contacts: List<ContactInput>, keys: List<SyncEntry>): SyncResult? {
        if (contacts.size != keys.size) return null

        val request = buildJsonObject {
            put(
                "contacts",
                buildJsonArray {
                    contacts.forEachIndexed { index, input ->
                        val entry = keys[index]
                        add(
                            JsonObject(
                                bodyOf(input).toMutableMap().apply {
                                    put("sourceKey", JsonPrimitive(entry.sourceKey))
                                    put("sourceHash", JsonPrimitive(entry.sourceHash))
                                }
                            )
                        )
                    }
                },
            )
        }

        val body =
            (api.postJson("/api/contacts/sync", request.toString()) as? ApiResult.Ok)?.body
                ?: return null
        val parsed =
            runCatching { json.decodeFromString<SyncResultBody>(body) }.getOrNull() ?: return null
        return SyncResult(
            created = parsed.created,
            updated = parsed.updated,
            skipped = parsed.skipped,
            alreadyBackedUp = parsed.alreadyBackedUp,
        )
    }

    private fun unwrap(result: ApiResult<String>): ContactDetail? {
        val body = (result as? ApiResult.Ok)?.body ?: return null
        return runCatching { json.decodeFromString<ContactBody>(body).contact }.getOrNull()
    }

    /**
     * The request body for one contact, built as a [JsonObject] rather than a
     * serializable class so [pushSync] can add `sourceKey` / `sourceHash` to
     * the same shape without a second, near-identical type drifting from it.
     *
     * Absent keys mean "not sent", which is what makes PATCH partial; a key
     * present with null would ask the server to clear the field.
     */
    private fun bodyOf(input: ContactInput): JsonObject = buildJsonObject {
        putIfPresent("displayName", input.displayName)
        putIfPresent("prefix", input.prefix)
        putIfPresent("givenName", input.givenName)
        putIfPresent("middleName", input.middleName)
        putIfPresent("familyName", input.familyName)
        putIfPresent("suffix", input.suffix)
        putIfPresent("nickname", input.nickname)
        putIfPresent("organization", input.organization)
        putIfPresent("jobTitle", input.jobTitle)
        putIfPresent("department", input.department)
        putIfPresent("notes", input.notes)
        // Wire form, so "14 March, year unknown" survives the crossing.
        input.birthday?.let { put("birthday", it.toWire()) }
        input.anniversary?.let { put("anniversary", it.toWire()) }
        put("starred", input.starred)
        put(
            "fields",
            buildJsonArray {
                input.fields.forEach { field ->
                    add(
                        buildJsonObject {
                            put("kind", field.kind)
                            putIfPresent("label", field.label)
                            put("value", field.value)
                            // Already a wire string here: a field's date is
                            // carried as text end to end, and the server pairs
                            // it back with its own hasYear flag on the way out.
                            putIfPresent("valueDate", field.valueDate)
                        }
                    )
                }
            },
        )
    }

    private fun JsonObjectBuilder.putIfPresent(key: String, value: String?) {
        if (value != null) put(key, value)
    }

    /**
     * `URLEncoder` spells a space `+`, which is right for a form body and wrong
     * for a query string only in the sense that servers accept both; Next's
     * `searchParams` decodes it back to a space either way.
     */
    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
