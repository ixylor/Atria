package `in`.binkgo.atria.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultLockTest {
    private var now = 1_000_000L
    private val lock = VaultLock(clock = { now })
    private val minute = 60_000L

    @Test fun `starts locked`() {
        assertFalse(lock.unlocked.value)
        assertTrue(lock.needsAuth())
    }

    @Test fun `unlocking opens a five minute window`() {
        lock.unlock()
        assertTrue(lock.unlocked.value)
        now += 5 * minute - 1
        assertFalse(lock.needsAuth())
        now += 1
        assertTrue(lock.needsAuth())
    }

    @Test fun `touch restarts the window from now`() {
        lock.unlock()
        now += 4 * minute
        lock.touch()
        now += 4 * minute
        assertFalse(lock.needsAuth())
    }

    @Test fun `touch does nothing while locked`() {
        lock.touch()
        assertTrue(lock.needsAuth())
    }

    @Test fun `a short trip to the background keeps it open`() {
        lock.unlock()
        lock.onStop()
        now += 5 * minute
        assertFalse(lock.onStart())
        assertTrue(lock.unlocked.value)
    }

    @Test fun `coming back more than five minutes later locks`() {
        lock.unlock()
        lock.onStop()
        now += 5 * minute + 1
        assertTrue(lock.onStart())
        assertFalse(lock.unlocked.value)
        assertTrue(lock.needsAuth())
    }

    @Test fun `a start with no stop before it changes nothing`() {
        lock.unlock()
        now += 10 * minute
        assertFalse(lock.onStart())
        assertTrue(lock.unlocked.value)
    }

    @Test fun `lock closes it at once`() {
        lock.unlock()
        lock.lock()
        assertFalse(lock.unlocked.value)
        assertTrue(lock.needsAuth())
    }

    // A phone with no screen lock would otherwise keep its owner out of their
    // own documents for good.
    @Test fun `a phone with no screen lock opens without a prompt`() {
        assertEquals(VaultGate.Access.OpenWithoutLock, VaultGate.access(deviceSecure = false))
        assertEquals(VaultGate.Access.Prompt, VaultGate.access(deviceSecure = true))
    }
}
