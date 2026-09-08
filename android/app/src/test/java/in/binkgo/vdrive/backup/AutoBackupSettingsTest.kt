package `in`.binkgo.vdrive.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules that decide whether a photo gets backed up on its own.
 *
 * Pure over a settings value so they can be tested without DataStore, a
 * Context or a network — which is what lets every combination be covered
 * rather than the two that happen to be easy to reach by hand.
 */
class AutoBackupSettingsTest {

    private val camera = 101L
    private val screenshots = 202L
    private val downloads = 303L

    private fun settings(
        enabled: Boolean = true,
        wifiOnly: Boolean = true,
        folders: Set<Long> = setOf(camera),
    ) = AutoBackupSettings(enabled = enabled, wifiOnly = wifiOnly, folderIds = folders)

    @Test
    fun `a photo in a chosen folder is picked up`() {
        assertTrue(settings().shouldBackUp(bucketId = camera))
    }

    @Test
    fun `a photo outside the chosen folders is left alone`() {
        assertFalse(settings().shouldBackUp(bucketId = screenshots))
    }

    @Test
    fun `several folders can be chosen at once`() {
        val chosen = settings(folders = setOf(camera, screenshots))

        assertTrue(chosen.shouldBackUp(camera))
        assertTrue(chosen.shouldBackUp(screenshots))
        assertFalse(chosen.shouldBackUp(downloads))
    }

    @Test
    fun `nothing is picked up while auto backup is off`() {
        assertFalse(settings(enabled = false).shouldBackUp(camera))
    }

    /**
     * The dangerous default. An empty folder set must mean "nothing", never
     * "everything" — the other reading would silently upload a user's whole
     * library the moment they flipped the switch on, before choosing a folder.
     */
    @Test
    fun `an empty folder set backs up nothing, even when enabled`() {
        assertFalse(settings(folders = emptySet()).shouldBackUp(camera))
    }

    @Test
    fun `a photo with no folder at all is left alone`() {
        assertFalse(settings().shouldBackUp(bucketId = null))
    }

    @Test
    fun `auto backup is off until the user turns it on`() {
        val fresh = AutoBackupSettings.Default

        assertFalse(fresh.enabled)
        assertTrue(fresh.folderIds.isEmpty())
    }

    /**
     * Wi-Fi only is the safe default: the alternative spends someone's mobile
     * data allowance without them having asked for it.
     */
    @Test
    fun `wifi only is the default when auto backup is first enabled`() {
        assertTrue(AutoBackupSettings.Default.wifiOnly)
    }

    @Test
    fun `the network choice maps to the constraint WorkManager understands`() {
        assertEquals(RequiredNetwork.Unmetered, settings(wifiOnly = true).requiredNetwork)
        assertEquals(RequiredNetwork.Any, settings(wifiOnly = false).requiredNetwork)
    }
}
