package `in`.binkgo.atria.vault

/**
 * What may go into the vault, decided on the phone before a byte is sent.
 *
 * The limits are the server's (`lib/vault/rules.ts`): 4 MiB per file, because
 * a Vercel function will not accept a larger body, and a 100 KB JPEG preview.
 * An image over the limit can be re-encoded here. A PDF cannot, so it is
 * refused with something the owner can act on.
 */
object VaultUploadRules {
    const val MAX_FILE_BYTES = 4 * 1024 * 1024
    const val MAX_PREVIEW_BYTES = 100 * 1024
    const val PREVIEW_EDGE = 512

    val ALLOWED = setOf("image/jpeg", "image/png", "image/webp", "application/pdf")

    sealed interface Decision {
        data object AsIs : Decision

        data object Shrink : Decision

        data class Refuse(val reason: String) : Decision
    }

    /** [sizeBytes] may be -1 when the picker does not say; the bytes are checked again once read. */
    fun decide(mimeType: String?, sizeBytes: Long): Decision =
        when {
            mimeType == null || mimeType !in ALLOWED -> Decision.Refuse("Only photos and PDFs can go in the vault")
            sizeBytes <= MAX_FILE_BYTES -> Decision.AsIs
            mimeType == "application/pdf" ->
                Decision.Refuse("This PDF is over 4 MB. Scan the pages instead, or save a smaller copy.")
            else -> Decision.Shrink
        }
}
