package `in`.binkgo.atria.vault

/** Every string the vault shows about a document, in one place so the screens agree. */
object VaultLabels {
    /** The spec's types, in the order the form offers them. */
    val TYPES =
        listOf("aadhaar", "pan", "passport", "driving_licence", "voter_id", "vehicle_rc", "insurance", "other")

    fun typeLabel(type: String): String =
        when (type) {
            "aadhaar" -> "Aadhaar"
            "pan" -> "PAN card"
            "passport" -> "Passport"
            "driving_licence" -> "Driving licence"
            "voter_id" -> "Voter ID"
            "vehicle_rc" -> "Vehicle RC"
            "insurance" -> "Insurance"
            else -> "Document"
        }

    /** A few letters in a tile where a thumbnail would go, since the core icon set has no ID cards. */
    fun badge(type: String): String =
        when (type) {
            "aadhaar" -> "ID"
            "pan" -> "PAN"
            "passport" -> "PP"
            "driving_licence" -> "DL"
            "voter_id" -> "EPIC"
            "vehicle_rc" -> "RC"
            "insurance" -> "INS"
            else -> "DOC"
        }

    fun title(type: String, title: String?): String =
        title?.trim()?.takeIf { it.isNotEmpty() } ?: typeLabel(type)

    fun withHolder(type: String, title: String?, holderName: String?): String {
        val base = title(type, title)
        return if (holderName.isNullOrBlank()) base else "$base ($holderName)"
    }

    /**
     * The last four characters, and never the whole number. Spaces and dashes
     * are formatting, not characters, so an Aadhaar shows its last four digits
     * however it was typed. A number of four or fewer is hidden entirely,
     * because showing its "last four" would show all of it.
     */
    fun mask(number: String?): String? {
        val compact = number?.filterNot { it.isWhitespace() || it == '-' }?.takeIf { it.isNotEmpty() } ?: return null
        return if (compact.length <= 4) "â€¢".repeat(compact.length) else "â€¢â€¢â€¢â€¢ " + compact.takeLast(4)
    }

    fun expiryPhrase(daysLeft: Int?): String? =
        when {
            daysLeft == null -> null
            daysLeft == 0 -> "expires today"
            daysLeft == 1 -> "expires tomorrow"
            daysLeft > 1 -> "expires in $daysLeft days"
            daysLeft == -1 -> "expired yesterday"
            daysLeft > -7 -> "expired ${-daysLeft} days ago"
            -daysLeft / 7 == 1 -> "expired a week ago"
            else -> "expired ${-daysLeft / 7} weeks ago"
        }

    /** The short chip on a list row: urgent ones say how soon, the rest just the month. */
    fun chip(status: String, daysLeft: Int?, expiresOn: String?): String? =
        when {
            status == "expired" -> "Expired"
            status == "soon" && daysLeft == 0 -> "Today"
            status == "soon" && daysLeft == 1 -> "1 day"
            status == "soon" && daysLeft != null -> "$daysLeft days"
            expiresOn != null && expiresOn.length >= 7 -> expiresOn.substring(5, 7) + "/" + expiresOn.substring(0, 4)
            else -> null
        }

    /** Day first, the way these documents themselves print dates. */
    fun date(iso: String?): String? {
        if (iso == null || iso.length < 10) return null
        return iso.substring(8, 10) + "/" + iso.substring(5, 7) + "/" + iso.substring(0, 4)
    }

    /**
     * The line under "Vault" on the Atria tab. It names the soonest expiry when
     * that is within ninety days (the first reminder), and otherwise just says
     * how many.
     */
    fun entryLine(total: Int?, soonest: ExpiringDocument?): String =
        when {
            total == null -> "Your documents, behind your lock"
            total == 0 -> "Keep your ID cards and policies here"
            soonest != null && soonest.daysLeft <= 90 ->
                withHolder(soonest.type, soonest.title, soonest.holderName) + " " + expiryPhrase(soonest.daysLeft)
            total == 1 -> "1 document"
            else -> "$total documents"
        }
}
