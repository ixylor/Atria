package `in`.binkgo.vdrive.backup

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The queue is tested through [QueueStore] rather than DataStore, which is the
 * whole reason that interface exists: the ordering, dedupe and status rules are
 * the part worth testing, and none of them need an Android context.
 *
 * The same reasoning is why [BackupQueue.enqueue] takes primitives rather than
 * a `LocalMedia` — its `uri` field is an `android.net.Uri`, which is a stub
 * that returns null under a JVM test, so depending on it here would make the
 * queue untestable off-device.
 */
class BackupQueueTest {

    private class FakeStore(var json: String? = null) : QueueStore {
        override suspend fun load(): String? = json

        override suspend fun save(json: String) {
            this.json = json
        }
    }

    private suspend fun BackupQueue.enqueue(
        id: Long,
        name: String = "IMG_$id.jpg",
        size: Long = 1_000,
    ) = enqueue(
        mediaId = id,
        uri = "content://media/external/file/$id",
        name = name,
        size = size,
        mimeType = "image/jpeg",
    )

    private fun queue(store: QueueStore = FakeStore()): BackupQueue {
        var now = 0L
        return BackupQueue(store, clock = { ++now })
    }

    @Test
    fun `enqueue preserves tap order`() = runTest {
        val queue = queue()
        queue.hydrate()
        queue.enqueue(3)
        queue.enqueue(1)
        queue.enqueue(2)

        assertEquals(listOf(3L, 1L, 2L), queue.entries.value.map { it.mediaId })
    }

    @Test
    fun `enqueue of a live entry is a no-op`() = runTest {
        val queue = queue()
        queue.hydrate()
        queue.enqueue(1)
        queue.enqueue(1)

        assertEquals(1, queue.entries.value.size)
    }

    @Test
    fun `enqueue revives a terminally failed entry`() = runTest {
        val queue = queue()
        queue.hydrate()
        queue.enqueue(1)
        queue.markUploading(1)
        queue.markFailed(1, "chunk-corrupt")
        queue.enqueue(1)

        val entry = queue.entries.value.single()
        assertEquals(QueueStatus.Queued, entry.status)
        assertNull(entry.failureCode)
    }

    @Test
    fun `survives a serialization round trip`() = runTest {
        val store = FakeStore()
        val first = queue(store)
        first.hydrate()
        first.enqueue(7, name = "VID_7.mp4", size = 42)

        val second = queue(store)
        second.hydrate()

        val restored = second.entries.value.single()
        assertEquals(7L, restored.mediaId)
        assertEquals("VID_7.mp4", restored.name)
        assertEquals(42L, restored.size)
        assertEquals("content://media/external/file/7", restored.uri)
        assertEquals(QueueStatus.Queued, restored.status)
    }

    @Test
    fun `a corrupt blob reads as an empty queue rather than throwing`() = runTest {
        val queue = queue(FakeStore("{not json at all"))
        queue.hydrate()

        assertTrue(queue.entries.value.isEmpty())
    }

    @Test
    fun `nextQueued returns the oldest queued entry and skips live ones`() = runTest {
        val queue = queue()
        queue.hydrate()
        queue.enqueue(1)
        queue.enqueue(2)
        queue.markUploading(1)

        assertEquals(2L, queue.nextQueued()?.mediaId)
    }

    @Test
    fun `markRetryable returns the entry to the queue and counts the attempt`() = runTest {
        val queue = queue()
        queue.hydrate()
        queue.enqueue(1)
        queue.markUploading(1)
        queue.markRetryable(1)

        val entry = queue.entries.value.single()
        assertEquals(QueueStatus.Queued, entry.status)
        assertEquals(1, entry.attempts)
        assertEquals(1L, queue.nextQueued()?.mediaId)
    }

    @Test
    fun `markFailed is terminal and requeueFailed revives it`() = runTest {
        val queue = queue()
        queue.hydrate()
        queue.enqueue(1)
        queue.markUploading(1)
        queue.markFailed(1, "chunk-corrupt")

        assertEquals(QueueStatus.Failed, queue.entries.value.single().status)
        assertNull(queue.nextQueued())

        queue.requeueFailed()
        assertEquals(1L, queue.nextQueued()?.mediaId)
        assertNull(queue.entries.value.single().failureCode)
    }

    @Test
    fun `pruneConfirmed removes only confirmed Done entries`() = runTest {
        val queue = queue()
        queue.hydrate()
        queue.enqueue(1, name = "a.jpg", size = 1)
        queue.enqueue(2, name = "b.jpg", size = 2)
        queue.markUploading(1)
        queue.markDone(1)

        // Confirms everything, so only the Done entry is eligible. A queued
        // entry the server happens to already hold must survive: noticing that
        // is the upload path's job, not the pruner's.
        queue.pruneConfirmed { _, _ -> true }

        assertEquals(listOf(2L), queue.entries.value.map { it.mediaId })
    }

    @Test
    fun `an entry left Uploading by a killed process is recovered, not stranded`() = runTest {
        val store = FakeStore()
        val first = queue(store)
        first.hydrate()
        first.enqueue(1)
        first.markUploading(1)

        // The process dies here. Nothing is uploading any more, but the entry
        // still says it is — and nextQueued only ever returns Queued, so
        // without recovery this item is invisible to the worker forever and the
        // whole queue stalls behind it.
        val restarted = queue(store)
        restarted.hydrate()
        restarted.recoverStranded()

        val entry = restarted.entries.value.single()
        assertEquals(QueueStatus.Queued, entry.status)
        // Not a failed attempt: the upload was interrupted, it did not fail.
        assertEquals(0, entry.attempts)
        assertEquals(1L, restarted.nextQueued()?.mediaId)
    }

    @Test
    fun `recoverStranded leaves settled entries alone`() = runTest {
        val queue = queue()
        queue.hydrate()
        queue.enqueue(1)
        queue.enqueue(2)
        queue.markUploading(1)
        queue.markDone(1)
        queue.markUploading(2)
        queue.markFailed(2, "chunk-corrupt")

        queue.recoverStranded()

        assertEquals(QueueStatus.Done, queue.entries.value.first { it.mediaId == 1L }.status)
        assertEquals(QueueStatus.Failed, queue.entries.value.first { it.mediaId == 2L }.status)
    }

    @Test
    fun `a different user gets an empty queue`() = runTest {
        val store = FakeStore()
        val mine = queue(store)
        mine.hydrate()
        mine.adoptOwner("user-a")
        mine.enqueue(1)
        mine.enqueue(2)

        // Someone else signs in on this device. Their worker must not upload
        // photos queued under the previous account into theirs.
        val theirs = queue(store)
        theirs.hydrate()
        theirs.adoptOwner("user-b")

        assertTrue(theirs.entries.value.isEmpty())
    }

    @Test
    fun `the same user keeps their queue across restarts`() = runTest {
        val store = FakeStore()
        val first = queue(store)
        first.hydrate()
        first.adoptOwner("user-a")
        first.enqueue(1)

        val second = queue(store)
        second.hydrate()
        second.adoptOwner("user-a")

        assertEquals(listOf(1L), second.entries.value.map { it.mediaId })
    }

    @Test
    fun `a queue saved before owners existed is adopted rather than thrown away`() = runTest {
        // The old format was a bare array with no owner. On upgrade there is
        // only one user it can belong to, so discarding it would lose work for
        // no safety gain.
        val store = FakeStore("""[{"mediaId":9,"uri":"content://x","name":"a.jpg","size":1,""" +
            """"mimeType":"image/jpeg","status":"Queued","queuedAt":1}]""")
        val queue = queue(store)
        queue.hydrate()
        queue.adoptOwner("user-a")

        assertEquals(listOf(9L), queue.entries.value.map { it.mediaId })
    }

    @Test
    fun `remove takes one item out of the queue`() = runTest {
        val queue = queue()
        queue.hydrate()
        queue.enqueue(1)
        queue.enqueue(2)

        queue.remove(1)

        assertEquals(listOf(2L), queue.entries.value.map { it.mediaId })
    }

    @Test
    fun `clearPending drops waiting and in-flight work but keeps the record of finished work`() =
        runTest {
            val queue = queue()
            queue.hydrate()
            queue.enqueue(1)
            queue.enqueue(2)
            queue.enqueue(3)
            queue.markUploading(1)
            queue.markDone(1)
            queue.markUploading(2)

            queue.clearPending()

            // 1 is already safe on the server and its record is what stops the
            // grid briefly un-ticking it; only outstanding work is cancelled.
            assertEquals(listOf(1L), queue.entries.value.map { it.mediaId })
            assertNull(queue.nextQueued())
        }

    @Test
    fun `pruneConfirmed keeps a Done entry the server has not confirmed`() = runTest {
        val queue = queue()
        queue.hydrate()
        queue.enqueue(1)
        queue.markUploading(1)
        queue.markDone(1)

        queue.pruneConfirmed { _, _ -> false }

        assertEquals(QueueStatus.Done, queue.entries.value.single().status)
    }
}
