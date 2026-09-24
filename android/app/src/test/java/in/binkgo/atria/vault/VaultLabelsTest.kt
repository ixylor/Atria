package `in`.binkgo.atria.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VaultLabelsTest {
    @Test fun `aadhaar shows only the last four digits`() =
        assertEquals("â€¢â€¢â€¢â€¢ 9012", VaultLabels.mask("1234 5678 9012"))

    @Test fun `pan shows its last four characters`() =
        assertEquals("â€¢â€¢â€¢â€¢ 234F", VaultLabels.mask("ABCDE1234F"))

    @Test fun `dashes and spaces do not count as characters`() =
        assertEquals("â€¢â€¢â€¢â€¢ 5678", VaultLabels.mask("MH-12-2019-0005678"))

    @Test fun `a number of four or fewer is hidden entirely`() {
        assertEquals("â€¢â€¢â€¢â€¢", VaultLabels.mask("1234"))
        assertEquals("â€¢â€¢", VaultLabels.mask("12"))
    }

    @Test fun `no number masks to nothing`() {
        assertNull(VaultLabels.mask(null))
        assertNull(VaultLabels.mask("   "))
    }

    @Test fun `a label wins over the type name`() {
        assertEquals("Old passport", VaultLabels.title("passport", "Old passport"))
        assertEquals("Passport", VaultLabels.title("passport", "  "))
        assertEquals("Driving licence", VaultLabels.title("driving_licence", null))
    }

    @Test fun `the holder is named in brackets`() {
        assertEquals("Passport (Papa)", VaultLabels.withHolder("passport", null, "Papa"))
        assertEquals("Passport", VaultLabels.withHolder("passport", null, null))
    }

    @Test fun `expiry phrases`() {
        assertEquals("expires today", VaultLabels.expiryPhrase(0))
        assertEquals("expires tomorrow", VaultLabels.expiryPhrase(1))
        assertEquals("expires in 24 days", VaultLabels.expiryPhrase(24))
        assertEquals("expired yesterday", VaultLabels.expiryPhrase(-1))
        assertEquals("expired 5 days ago", VaultLabels.expiryPhrase(-5))
        assertEquals("expired a week ago", VaultLabels.expiryPhrase(-7))
        assertEquals("expired 3 weeks ago", VaultLabels.expiryPhrase(-21))
        assertNull(VaultLabels.expiryPhrase(null))
    }

    @Test fun `chips`() {
        assertEquals("Expired", VaultLabels.chip("expired", -3, "2026-09-21"))
        assertEquals("Today", VaultLabels.chip("soon", 0, "2026-09-24"))
        assertEquals("1 day", VaultLabels.chip("soon", 1, "2026-09-25"))
        assertEquals("24 days", VaultLabels.chip("soon", 24, "2026-10-18"))
        assertEquals("03/2031", VaultLabels.chip("ok", 1600, "2031-03-14"))
        assertNull(VaultLabels.chip("none", null, null))
    }

    @Test fun `dates read day first`() {
        assertEquals("14/03/2031", VaultLabels.date("2031-03-14"))
        assertNull(VaultLabels.date(null))
    }

    @Test fun `the atria row names the soonest expiry within ninety days`() {
        val soonest = ExpiringDocument("d1", "passport", null, "Papa", "2026-10-18", 24, "soon", null)
        assertEquals("Passport (Papa) expires in 24 days", VaultLabels.entryLine(4, soonest))
    }

    @Test fun `the atria row falls back to a count`() {
        val far = ExpiringDocument("d1", "passport", null, null, "2027-09-24", 365, "ok", null)
        assertEquals("4 documents", VaultLabels.entryLine(4, far))
        assertEquals("1 document", VaultLabels.entryLine(1, null))
        assertEquals("Keep your ID cards and policies here", VaultLabels.entryLine(0, null))
        assertEquals("Your documents, behind your lock", VaultLabels.entryLine(null, null))
    }
}
