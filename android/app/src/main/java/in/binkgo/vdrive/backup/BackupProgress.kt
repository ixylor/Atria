package `in`.binkgo.vdrive.backup

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The one item going up right now, and how far it has got. */
data class ActiveUpload(val mediaId: Long, val fraction: Float)

/**
 * Live upload progress, held in memory and never written to disk.
 *
 * Deliberately separate from [BackupQueue]. Persisting a 0f..1f fraction would
 * mean a DataStore write per 4 MiB chunk — 256 of them for a 1 GB video — to
 * store a number that is worthless after a restart anyway: a resumed upload
 * learns where it got to from the server's `receivedIndices`, not from anything
 * remembered here.
 *
 * Only one item is ever in flight, so this holds one value rather than a map.
 */
class BackupProgress {
    private val _active = MutableStateFlow<ActiveUpload?>(null)
    val active: StateFlow<ActiveUpload?> = _active.asStateFlow()

    fun publish(mediaId: Long, fraction: Float) {
        _active.value = ActiveUpload(mediaId, fraction.coerceIn(0f, 1f))
    }

    /** Must run when a drain ends, or the UI keeps a phantom progress bar. */
    fun clear() {
        _active.value = null
    }
}
