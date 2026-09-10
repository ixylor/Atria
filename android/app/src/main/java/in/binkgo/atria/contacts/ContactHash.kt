package `in`.binkgo.atria.contacts

import java.security.MessageDigest

/**
 * The change token a sync sends instead of the whole contact.
 *
 * The server stores this and compares it, and never recomputes it — so this is
 * the only place its meaning is defined. It is not an integrity check: the cost
 * of a wrong hash is a missed update rather than corruption, which is what
 * makes "Resync everything" (which ignores hashes entirely) a complete fix.
 *
 * Canonical, or it is worthless: the same contact must hash the same on every
 * run, so the fields are written in a fixed order and the repeated ones are
 * sorted. A `ContentResolver` makes no promise about row order, and hashing
 * them as they arrive would mark half the address book changed on every sync.
 */
object ContactHash {

    /**
     * Separators are control characters, written as `Char(n)` rather than as
     * literals so they stay visible to anyone reading this file.
     *
     * A contact field can contain almost anything a person can type — commas,
     * newlines, quotes — but not a control character, so no two different
     * contacts can spell the same canonical string. [UNIT] divides the fields
     * of one contact; [PART] divides the pieces inside a repeated field, and is
     * a different character so a value containing one cannot forge the other.
     */
    private val UNIT = Char(31).toString()
    private val PART = Char(30).toString()

    fun of(contact: DeviceContact): String {
        val parts = buildList {
            add(contact.displayName)
            add(contact.prefix.orEmpty())
            add(contact.givenName.orEmpty())
            add(contact.middleName.orEmpty())
            add(contact.familyName.orEmpty())
            add(contact.suffix.orEmpty())
            add(contact.nickname.orEmpty())
            add(contact.organization.orEmpty())
            add(contact.jobTitle.orEmpty())
            add(contact.department.orEmpty())
            add(contact.birthday?.toWire().orEmpty())
            add(contact.anniversary?.toWire().orEmpty())
            add(contact.notes.orEmpty())

            // Sorted, because the provider's row order is not stable and an
            // unsorted list would make an unchanged contact look changed.
            contact.fields
                .map { field ->
                    listOf(field.kind, field.label.orEmpty(), field.value).joinToString(PART)
                }
                .sorted()
                .forEach { add(it) }

            // The photo counts: replacing someone's picture and nothing else is
            // a real change, and without this a sync would never notice.
            add(contact.photoFingerprint.orEmpty())
        }

        return sha256(parts.joinToString(UNIT))
    }

    private fun sha256(input: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
}
