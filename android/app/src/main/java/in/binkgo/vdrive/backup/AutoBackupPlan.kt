package `in`.binkgo.vdrive.backup

/**
 * The little that an automatic run needs to know about one photo on the
 * device.
 *
 * Narrower than `LocalMedia` on purpose: this is the input to a pure decision,
 * and depending on the full media type would drag a `Uri` — and therefore
 * Android — into a rule that has nothing to do with either.
 */
data class BackupCandidate(
    val id: Long,
    val bucketId: Long?,
    val name: String,
    val size: Long,
)

/**
 * Decides which candidates an automatic run should queue.
 *
 * Every reason to *skip* is checked here rather than left to the queue or the
 * uploader, because the cost of getting it wrong is not a failed upload — it
 * is a user's mobile data spent re-sending photos that were already safe.
 *
 * Oldest first, so a backlog drains in the order the photos were taken rather
 * than newest-first, which would leave the oldest items perpetually last if
 * new photos keep arriving.
 */
fun planAutoBackup(
    candidates: List<BackupCandidate>,
    settings: AutoBackupSettings,
    isBackedUp: (BackupCandidate) -> Boolean,
    isQueued: (BackupCandidate) -> Boolean,
): List<BackupCandidate> {
    if (!settings.enabled) return emptyList()

    return candidates
        .asSequence()
        .filter { settings.shouldBackUp(it.bucketId) }
        .filterNot(isBackedUp)
        .filterNot(isQueued)
        // MediaStore can return the same row twice across page boundaries when
        // the library changes mid-scan; queueing it twice would double-count it
        // in every badge.
        .distinctBy { it.id }
        .sortedBy { it.id }
        .toList()
}
