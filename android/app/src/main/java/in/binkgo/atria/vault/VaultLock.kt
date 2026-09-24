package `in`.binkgo.atria.vault

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the vault is open right now, and for how long.
 *
 * In memory only, on purpose: a process death locks it, and nothing on disk
 * can be edited to unlock it. [clock] is injected so the timing can be tested.
 * In the app it is `SystemClock.elapsedRealtime`, which moving the phone's
 * clock does not change.
 *
 * The rules: unlocking opens a [windowMillis] window. Entering the vault after
 * the window asks again. Leaving the vault restarts the window ([touch]).
 * Coming back from the background more than [windowMillis] after [onStop]
 * locks at once. The vault never locks in the owner's hands while they are
 * using it in the foreground.
 */
class VaultLock(
    private val clock: () -> Long,
    private val windowMillis: Long = WINDOW_MILLIS,
) {
    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    private var unlockedUntil = Long.MIN_VALUE
    private var stoppedAt: Long? = null

    /** True when entering the vault now must show the prompt. */
    fun needsAuth(): Boolean = !_unlocked.value || clock() >= unlockedUntil

    fun unlock() {
        unlockedUntil = clock() + windowMillis
        _unlocked.value = true
    }

    /** Restarts the window from now. Called when leaving the vault after using it. */
    fun touch() {
        if (_unlocked.value) unlockedUntil = clock() + windowMillis
    }

    fun onStop() {
        stoppedAt = clock()
    }

    /** @return true when this return from the background locked the vault. */
    fun onStart(): Boolean {
        val stopped = stoppedAt ?: return false
        stoppedAt = null
        if (_unlocked.value && clock() - stopped > windowMillis) {
            lock()
            return true
        }
        return false
    }

    fun lock() {
        unlockedUntil = Long.MIN_VALUE
        _unlocked.value = false
    }

    companion object {
        const val WINDOW_MILLIS = 5 * 60 * 1000L
    }
}
