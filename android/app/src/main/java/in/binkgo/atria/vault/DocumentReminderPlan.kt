package `in`.binkgo.atria.vault

/**
 * Which expiring documents to announce today, and how.
 *
 * The server says which milestone, if any, falls on today. This decides
 * whether this phone has already said so. The key includes `expiresOn`, which
 * is what makes an edited expiry date start its reminders afresh.
 */
object DocumentReminderPlan {
    fun key(doc: ExpiringDocument): String? = doc.milestone?.let { "${doc.id}:${doc.expiresOn}:$it" }

    fun due(documents: List<ExpiringDocument>, sent: Set<String>): List<ExpiringDocument> =
        documents.filter { doc -> key(doc)?.let { it !in sent } == true }

    /**
     * Keeps only the keys of documents still in the window, plus the new ones.
     * Without this the store would grow by one key a week for every expired
     * document, forever.
     */
    fun prune(sent: Set<String>, current: List<ExpiringDocument>, newKeys: Collection<String>): Set<String> {
        val live = current.map { "${it.id}:${it.expiresOn}:" }
        return sent.filter { key -> live.any { key.startsWith(it) } }.toSet() + newKeys
    }

    fun headline(doc: ExpiringDocument): String =
        VaultLabels.withHolder(doc.type, doc.title, doc.holderName) + " " + VaultLabels.expiryPhrase(doc.daysLeft)

    fun summary(count: Int): String = "$count documents need attention"
}
