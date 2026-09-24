package `in`.binkgo.atria.vault

import `in`.binkgo.atria.vault.VaultUploadRules.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultUploadRulesTest {
    private val mb = 1024L * 1024

    @Test fun `small files go as they are`() {
        assertEquals(Decision.AsIs, VaultUploadRules.decide("image/jpeg", 2 * mb))
        assertEquals(Decision.AsIs, VaultUploadRules.decide("application/pdf", 4 * mb))
    }

    @Test fun `an unknown size is sent and checked again once read`() =
        assertEquals(Decision.AsIs, VaultUploadRules.decide("image/png", -1))

    // A 6 MB screenshot of e-Aadhaar is the common case, and it is fixable here.
    @Test fun `a big image is shrunk rather than refused`() {
        assertEquals(Decision.Shrink, VaultUploadRules.decide("image/png", 6 * mb))
        assertEquals(Decision.Shrink, VaultUploadRules.decide("image/jpeg", 4 * mb + 1))
    }

    @Test fun `a big pdf is refused with a sentence the owner can act on`() {
        val decision = VaultUploadRules.decide("application/pdf", 12 * mb)
        assertTrue(decision is Decision.Refuse)
        assertTrue((decision as Decision.Refuse).reason.contains("4 MB"))
    }

    @Test fun `other types are refused`() {
        assertTrue(VaultUploadRules.decide("image/gif", 10) is Decision.Refuse)
        assertTrue(VaultUploadRules.decide(null, 10) is Decision.Refuse)
    }
}
