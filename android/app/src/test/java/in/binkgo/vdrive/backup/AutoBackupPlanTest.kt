package `in`.binkgo.vdrive.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which of the photos on the device an automatic run should queue.
 *
 * Split out from anything that touches MediaStore, WorkManager or the network,
 * because the interesting failures here are all about *over*-queueing: the
 * same photo twice, one already safe on the server, one the user never asked
 * for. None of those need a device to provoke.
 */
class AutoBackupPlanTest {

    private val camera = 101L
    private val screenshots = 202L

    private fun candidate(id: Long, bucketId: Long? = camera, name: String = "IMG_$id.jpg") =
        BackupCandidate(id = id, bucketId = bucketId, name = name, size = 1_000 + id)

    private fun settings(
        enabled: Boolean = true,
        folders: Set<Long> = setOf(camera),
    ) = AutoBackupSettings(enabled = enabled, wifiOnly = true, folderIds = folders)

    @Test
    fun `queues a new photo from a chosen folder`() {
        val plan =
            planAutoBackup(
                candidates = listOf(candidate(1)),
                settings = settings(),
                isBackedUp = { false },
                isQueued = { false },
            )

        assertEquals(listOf(1L), plan.map { it.id })
    }

    @Test
    fun `skips a photo the server already has`() {
        val plan =
            planAutoBackup(
                candidates = listOf(candidate(1)),
                settings = settings(),
                isBackedUp = { true },
                isQueued = { false },
            )

        assertTrue(plan.isEmpty())
    }

    /** Re-queueing what is already waiting would double every badge count. */
    @Test
    fun `skips a photo already in the queue`() {
        val plan =
            planAutoBackup(
                candidates = listOf(candidate(1)),
                settings = settings(),
                isBackedUp = { false },
                isQueued = { true },
            )

        assertTrue(plan.isEmpty())
    }

    @Test
    fun `skips a photo from a folder the user did not choose`() {
        val plan =
            planAutoBackup(
                candidates = listOf(candidate(1, bucketId = screenshots)),
                settings = settings(folders = setOf(camera)),
                isBackedUp = { false },
                isQueued = { false },
            )

        assertTrue(plan.isEmpty())
    }

    @Test
    fun `queues nothing at all while auto backup is switched off`() {
        val plan =
            planAutoBackup(
                candidates = listOf(candidate(1), candidate(2)),
                settings = settings(enabled = false),
                isBackedUp = { false },
                isQueued = { false },
            )

        assertTrue(plan.isEmpty())
    }

    @Test
    fun `sorts oldest first, so a backlog drains in the order it was taken`() {
        val plan =
            planAutoBackup(
                candidates = listOf(candidate(3), candidate(1), candidate(2)),
                settings = settings(),
                isBackedUp = { false },
                isQueued = { false },
            )

        assertEquals(listOf(1L, 2L, 3L), plan.map { it.id })
    }

    @Test
    fun `keeps only one entry when the same photo turns up twice`() {
        val plan =
            planAutoBackup(
                candidates = listOf(candidate(1), candidate(1)),
                settings = settings(),
                isBackedUp = { false },
                isQueued = { false },
            )

        assertEquals(1, plan.size)
    }

    @Test
    fun `mixes the rules correctly across a realistic batch`() {
        val plan =
            planAutoBackup(
                candidates =
                    listOf(
                        candidate(1), // new, chosen folder      -> queue
                        candidate(2), // already on the server   -> skip
                        candidate(3, bucketId = screenshots), // wrong folder -> skip
                        candidate(4), // already queued          -> skip
                        candidate(5), // new, chosen folder      -> queue
                    ),
                settings = settings(),
                isBackedUp = { it.id == 2L },
                isQueued = { it.id == 4L },
            )

        assertEquals(listOf(1L, 5L), plan.map { it.id })
    }
}
