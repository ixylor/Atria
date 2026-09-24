package `in`.binkgo.atria.vault

/** One heading of the vault list. [family] sections are drawn under a single "Family" label. */
data class VaultSection(
    val key: String,
    val title: String,
    val documents: List<VaultDocumentSummary>,
    val family: Boolean = false,
)

/**
 * Expiring soon, then Yours, then one section per family member.
 *
 * Every document appears exactly once. An expiring one belongs in the section
 * that asks for action, and showing it twice would make the list look longer
 * than the drawer it describes. Family is grouped by contact id rather than by
 * name, because two different people can both be called Ravi.
 */
object VaultSections {
    fun of(documents: List<VaultDocumentSummary>): List<VaultSection> {
        val expiring =
            documents
                .filter { it.status == "expired" || it.status == "soon" }
                .sortedBy { it.daysLeft ?: Int.MAX_VALUE }
        val expiringIds = expiring.map { it.id }.toSet()
        val rest = documents.filterNot { it.id in expiringIds }

        val yours = rest.filter { it.holderContactId == null }
        val family =
            rest
                .filter { it.holderContactId != null }
                .groupBy { it.holderContactId!! }
                .map { (holderId, docs) ->
                    VaultSection(
                        key = "holder:$holderId",
                        title = docs.first().holderName ?: "Someone",
                        documents = docs,
                        family = true,
                    )
                }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })

        return buildList {
            if (expiring.isNotEmpty()) add(VaultSection("expiring", "Expiring soon", expiring))
            if (yours.isNotEmpty()) add(VaultSection("yours", "Yours", yours))
            addAll(family)
        }
    }
}
