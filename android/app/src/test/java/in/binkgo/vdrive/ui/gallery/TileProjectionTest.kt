package `in`.binkgo.vdrive.ui.gallery

import `in`.binkgo.vdrive.backup.ActiveUpload
import `in`.binkgo.vdrive.backup.QueueEntry
import `in`.binkgo.vdrive.backup.QueueStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The projection from durable queue state to what a tile draws.
 *
 * A top-level function rather than a view-model method precisely so it can be
 * tested without an `Application`, which is where the interesting rule lives:
 * a live fraction belongs only to the item actually going up.
 */
class TileProjectionTest {

    private fun entry(id: Long, status: QueueStatus, failureCode: String? = null) =
        QueueEntry(
            mediaId = id,
            uri = "content://media/external/file/$id",
            name = "IMG_$id.jpg",
            size = 1,
            mimeType = "image/jpeg",
            status = status,
            failureCode = failureCode,
            queuedAt = id,
        )

    @Test
    fun `a queued entry reads as an upload that has not started`() {
        val tiles = tilesFrom(listOf(entry(1, QueueStatus.Queued)), active = null)

        assertEquals(TileState.Uploading(0f), tiles[1])
    }

    @Test
    fun `the active entry carries its live fraction`() {
        val tiles =
            tilesFrom(listOf(entry(1, QueueStatus.Uploading)), active = ActiveUpload(1, 0.42f))

        assertEquals(TileState.Uploading(0.42f), tiles[1])
    }

    @Test
    fun `an uploading entry that is not the active one shows no stale fraction`() {
        val tiles =
            tilesFrom(listOf(entry(1, QueueStatus.Uploading)), active = ActiveUpload(2, 0.9f))

        assertEquals(TileState.Uploading(0f), tiles[1])
    }

    @Test
    fun `done and failed project to their tile states`() {
        val tiles =
            tilesFrom(
                listOf(entry(1, QueueStatus.Done), entry(2, QueueStatus.Failed, "chunk-corrupt")),
                active = null,
            )

        assertEquals(TileState.BackedUp, tiles[1])
        assertEquals(TileState.Failed("chunk-corrupt"), tiles[2])
    }

    @Test
    fun `a failed entry with no code still reports something`() {
        val tiles = tilesFrom(listOf(entry(1, QueueStatus.Failed)), active = null)

        assertTrue(tiles[1] is TileState.Failed)
    }

    @Test
    fun `an empty queue projects to no tiles`() {
        assertTrue(tilesFrom(emptyList(), active = null).isEmpty())
    }
}
