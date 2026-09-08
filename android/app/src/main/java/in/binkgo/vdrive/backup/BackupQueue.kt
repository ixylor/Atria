package `in`.binkgo.vdrive.backup

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Where one queued item has got to. */
@Serializable
enum class QueueStatus {
    Queued,
    Uploading,

    /**
     * Uploaded, but still listed. The entry stays until a manifest read
     * confirms it, at which point the server is the one asserting the file is
     * safe and this record is redundant.
     */
    Done,

    /** Terminally failed. Only a problem with the file itself gets here. */
    Failed,
}

/**
 * One item of outstanding backup work.
 *
 * [name] and [size] are stored rather than re-read from MediaStore because
 * they are what `/api/upload/init` matches on, and a resumed upload has to
 * present the same pair the interrupted one did.
 *
 * There is deliberately no progress field. Persisting a 0f..1f fraction would
 * mean a DataStore write per 4 MiB chunk to store a number that is worthless
 * after a restart anyway — resume is driven by the server's `receivedIndices`,
 * not by anything remembered here. Live progress lives in [BackupProgress].
 */
@Serializable
data class QueueEntry(
    val mediaId: Long,
    /** A `content://` URI as a string; [BackupQueue] stays free of Android types. */
    val uri: String,
    val name: String,
    val size: Long,
    val mimeType: String,
    val status: QueueStatus,
    val attempts: Int = 0,
    /** The server's own error slug, set only when [status] is [QueueStatus.Failed]. */
    val failureCode: String? = null,
    /** Epoch millis. The user's tap order, which is the order they expect. */
    val queuedAt: Long,
)

/**
 * Where the queue's bytes live.
 *
 * An interface for the same reason [`in`.binkgo.vdrive.net.CookieStore] is one:
 * it keeps the ordering, dedupe and status rules testable on the JVM, with no
 * Android context and no DataStore.
 */
interface QueueStore {
    suspend fun load(): String?

    suspend fun save(json: String)
}

/**
 * What actually gets persisted: the queue plus whose it is.
 *
 * The owner is stored with the entries rather than beside them so the two can
 * never disagree — a queue that outlived the account it was built under is
 * exactly the state this exists to make impossible.
 */
@Serializable
private data class QueueDocument(
    val ownerId: String? = null,
    val entries: List<QueueEntry> = emptyList(),
)

private val Context.backupDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "backup_queue")

private val QUEUE_JSON = stringPreferencesKey("queue_json")

class DataStoreQueueStore(private val context: Context) : QueueStore {
    override suspend fun load(): String? = context.backupDataStore.data.first()[QUEUE_JSON]

    override suspend fun save(json: String) {
        context.backupDataStore.edit { it[QUEUE_JSON] = json }
    }
}

/**
 * The list of things still to back up, durable across process death.
 *
 * This is the single source of truth for backup state. It used to be a private
 * `ArrayDeque` inside `GalleryViewModel`, which is exactly why killing the app
 * lost the queue and reverted every in-flight and failed item to "not backed
 * up". Both the worker that drains it and the view model that displays it read
 * this one object — while either keeps its own copy, there are two truths.
 *
 * Every mutation writes through to [store] before republishing [entries], so a
 * process killed immediately after a status change still comes back to the new
 * status rather than the old one.
 */
class BackupQueue(
    private val store: QueueStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val entriesSerializer = ListSerializer(QueueEntry.serializer())
    private val mutex = Mutex()
    private var hydrated = false
    private var ownerId: String? = null

    private val _entries = MutableStateFlow<List<QueueEntry>>(emptyList())
    val entries: StateFlow<List<QueueEntry>> = _entries.asStateFlow()

    /**
     * Reads the persisted queue. Safe to call repeatedly; only the first call
     * touches the store.
     */
    suspend fun hydrate() = mutex.withLock { ensureHydrated() }

    /**
     * Binds the queue to the signed-in account, emptying it if it belonged to
     * someone else.
     *
     * This is the whole reason the queue records an owner. Without it, photos
     * queued by one person would be uploaded into the next person's v-drive by
     * a worker that has no idea the account changed — the files would land in
     * the wrong library, under the wrong name, and there is no undo for that.
     *
     * A queue with no owner is adopted rather than discarded: it was written
     * before owners existed, so there is only one account it can belong to, and
     * throwing it away would lose work for no safety gain.
     */
    suspend fun adoptOwner(userId: String) {
        mutex.withLock {
            ensureHydrated()
            if (ownerId == userId) return@withLock

            val foreign = ownerId != null
            ownerId = userId
            val next = if (foreign) emptyList() else _entries.value
            store.save(json.encodeToString(QueueDocument.serializer(), QueueDocument(userId, next)))
            _entries.value = next
        }
    }

    suspend fun enqueue(
        mediaId: Long,
        uri: String,
        name: String,
        size: Long,
        mimeType: String,
    ) = mutate { current ->
        // Already live: re-queueing would either duplicate the work or reset
        // the progress of an upload that is running right now.
        val existing = current.firstOrNull { it.mediaId == mediaId }
        if (existing != null &&
            (existing.status == QueueStatus.Queued || existing.status == QueueStatus.Uploading)
        ) {
            return@mutate current
        }

        val entry =
            QueueEntry(
                mediaId = mediaId,
                uri = uri,
                name = name,
                size = size,
                mimeType = mimeType,
                status = QueueStatus.Queued,
                queuedAt = clock(),
            )
        // A Done or Failed entry is replaced rather than kept alongside, so a
        // retry does not leave a stale red badge next to a live upload.
        current.filterNot { it.mediaId == mediaId } + entry
    }

    /** The oldest thing waiting, or null when there is nothing to do. */
    suspend fun nextQueued(): QueueEntry? = mutex.withLock {
        ensureHydrated()
        _entries.value.filter { it.status == QueueStatus.Queued }.minByOrNull { it.queuedAt }
    }

    suspend fun markUploading(mediaId: Long) = setStatus(mediaId, QueueStatus.Uploading)

    suspend fun markDone(mediaId: Long) = setStatus(mediaId, QueueStatus.Done)

    /**
     * Puts the entry back in the queue and counts the attempt.
     *
     * This is the path for an outage rather than a bad file, so it must not
     * leave a [failureCode] behind — the tile would show an error for something
     * that is merely waiting.
     */
    suspend fun markRetryable(mediaId: Long) = mutate { current ->
        current.map {
            if (it.mediaId == mediaId)
                it.copy(
                    status = QueueStatus.Queued,
                    attempts = it.attempts + 1,
                    failureCode = null,
                )
            else it
        }
    }

    suspend fun markFailed(mediaId: Long, code: String) = mutate { current ->
        current.map {
            if (it.mediaId == mediaId)
                it.copy(status = QueueStatus.Failed, attempts = it.attempts + 1, failureCode = code)
            else it
        }
    }

    /**
     * Returns anything still marked [QueueStatus.Uploading] to the queue.
     *
     * Nothing can legitimately be uploading when a run begins, so an entry in
     * that state is the residue of a process that died mid-transfer — and
     * because [nextQueued] only ever returns `Queued` entries, one of these
     * would be invisible to the worker forever and the queue would stall behind
     * it. Called at the start of every run.
     *
     * The attempt counter is untouched: the upload was interrupted, which is
     * not the same as having failed.
     */
    suspend fun recoverStranded() = mutate { current ->
        current.map {
            if (it.status == QueueStatus.Uploading) it.copy(status = QueueStatus.Queued) else it
        }
    }

    /** Drops one item, whatever state it is in. */
    suspend fun remove(mediaId: Long) = mutate { current ->
        current.filterNot { it.mediaId == mediaId }
    }

    /**
     * Drops everything still outstanding, leaving finished and failed records
     * in place.
     *
     * Keeping the [QueueStatus.Done] entries matters: they are what holds the
     * tick on a tile until the next manifest read confirms it from the server,
     * so removing them would make cancelling look like it had un-backed-up
     * files that are in fact already safe.
     */
    suspend fun clearPending() = mutate { current ->
        current.filterNot {
            it.status == QueueStatus.Queued || it.status == QueueStatus.Uploading
        }
    }

    /** Revives every terminal failure. Reached from the profile tab's retry button. */
    suspend fun requeueFailed() = mutate { current ->
        current.map {
            if (it.status == QueueStatus.Failed)
                it.copy(status = QueueStatus.Queued, failureCode = null)
            else it
        }
    }

    /**
     * Drops [QueueStatus.Done] entries that [confirmed] recognises, called with
     * each entry's name and size.
     *
     * This is what stops the queue growing without bound. It only ever removes
     * `Done` entries: a queued item the server happens to already hold must
     * survive, because noticing that is the upload path's job — `/api/upload/init`
     * answers `name-taken` and the outcome is recorded as a success.
     */
    suspend fun pruneConfirmed(confirmed: (name: String, size: Long) -> Boolean) = mutate { current
        ->
        current.filterNot { it.status == QueueStatus.Done && confirmed(it.name, it.size) }
    }

    private suspend fun setStatus(mediaId: Long, status: QueueStatus) = mutate { current ->
        current.map { if (it.mediaId == mediaId) it.copy(status = status) else it }
    }

    private suspend fun mutate(block: (List<QueueEntry>) -> List<QueueEntry>) {
        mutex.withLock {
            ensureHydrated()
            val next = block(_entries.value)
            if (next == _entries.value) return@withLock
            // Persist before publishing: a process killed between the two must
            // come back to the state the UI last showed, not to one it never did.
            store.save(
                json.encodeToString(QueueDocument.serializer(), QueueDocument(ownerId, next))
            )
            _entries.value = next
        }
    }

    /** Call only while holding [mutex]. */
    private suspend fun ensureHydrated() {
        if (hydrated) return
        hydrated = true
        val raw = store.load() ?: return

        // A queue file that cannot be parsed must not make the app unusable
        // until it is reinstalled. Losing the queue is recoverable; refusing to
        // start is not.
        val document =
            runCatching { json.decodeFromString(QueueDocument.serializer(), raw) }
                .recoverCatching {
                    // The pre-owner format was a bare array. Read it so an
                    // upgrade mid-backup does not silently drop the queue.
                    QueueDocument(null, json.decodeFromString(entriesSerializer, raw))
                }
                .getOrDefault(QueueDocument())

        ownerId = document.ownerId
        _entries.value = document.entries
    }
}
