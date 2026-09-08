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

    // --- Outstanding count -----------------------------------------------

    private fun stateWith(vararg entries: QueueEntry, active: ActiveUpload? = null) =
        GalleryState(tiles = tilesFrom(entries.toList(), active), queued = entries.count { it.status == QueueStatus.Queued })

    /**
     * The badge counts each unfinished item once.
     *
     * The regression this pins: [tilesFrom] projects Queued *and* Uploading
     * onto [TileState.Uploading], so adding a separate queued tally on top of
     * the tile count charged every waiting item twice. Five selected photos
     * showed a badge of ten.
     */
    @Test
    fun `queued items are counted once, not once per tally`() {
        val state =
            stateWith(
                entry(1, QueueStatus.Queued),
                entry(2, QueueStatus.Queued),
                entry(3, QueueStatus.Queued),
            )

        assertEquals(3, state.outstandingCount)
    }

    @Test
    fun `the in-flight item counts as outstanding alongside those still waiting`() {
        val state =
            stateWith(
                entry(1, QueueStatus.Uploading),
                entry(2, QueueStatus.Queued),
                active = ActiveUpload(1, 0.5f),
            )

        assertEquals(2, state.outstandingCount)
    }

    /** Finished work must leave the badge, or it never clears. */
    @Test
    fun `done and failed items are not outstanding`() {
        val state = stateWith(entry(1, QueueStatus.Done), entry(2, QueueStatus.Failed))

        assertEquals(0, state.outstandingCount)
    }
}
