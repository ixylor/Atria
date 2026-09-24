package `in`.binkgo.atria.vault

/** A file picked or scanned but not yet uploaded. [id] becomes its server group id, fixed once, so a retry is an upsert. */
data class PendingFile(val id: String, val uri: String, val mimeType: String, val name: String?)

/**
 * What the form holds.
 *
 * [problem] mirrors the server's own refusals (Other without a title, an
 * expiry before the issue date, the length caps), so Save can be disabled
 * with a reason rather than answered with a 400.
 */
data class VaultDraft(
    /** Null until the document exists. Set as soon as a create succeeds, so a retried save edits it rather than making a second one. */
    val id: String? = null,
    val type: String = "aadhaar",
    val title: String = "",
    val holderContactId: String? = null,
    val holderName: String? = null,
    val number: String = "",
    val issuedOn: String? = null,
    val expiresOn: String? = null,
    val notes: String = "",
    val existingFiles: List<VaultFile> = emptyList(),
    val removedGroupIds: Set<String> = emptySet(),
    val pending: List<PendingFile> = emptyList(),
) {
    val problem: String?
        get() =
            when {
                type == "other" && title.isBlank() -> "Give this document a name"
                title.trim().length > MAX_TITLE -> "That name is too long"
                number.trim().length > MAX_NUMBER -> "That number is too long"
                issuedOn != null && expiresOn != null && expiresOn < issuedOn ->
                    "The expiry date is before the issue date"
                else -> null
            }

    fun toInput(): VaultInput =
        VaultInput(
            type = type,
            title = title.trim().ifEmpty { null },
            holderContactId = holderContactId,
            number = number.trim().ifEmpty { null },
            issuedOn = issuedOn,
            expiresOn = expiresOn,
            notes = notes.trim().ifEmpty { null },
        )

    companion object {
        const val MAX_TITLE = 100
        const val MAX_NUMBER = 100

        fun from(doc: VaultDocument): VaultDraft =
            VaultDraft(
                id = doc.id,
                type = doc.type,
                title = doc.title.orEmpty(),
                holderContactId = doc.holderContactId,
                holderName = doc.holderName,
                number = doc.number.orEmpty(),
                issuedOn = doc.issuedOn,
                expiresOn = doc.expiresOn,
                notes = doc.notes.orEmpty(),
                existingFiles = doc.files,
            )
    }
}
