package `in`.binkgo.atria.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VaultDraftTest {
    @Test fun `a fresh draft is valid`() = assertNull(VaultDraft().problem)

    @Test fun `other needs a name`() {
        assertEquals("Give this document a name", VaultDraft(type = "other").problem)
        assertEquals("Give this document a name", VaultDraft(type = "other", title = "   ").problem)
        assertNull(VaultDraft(type = "other", title = "Gas connection").problem)
    }

    @Test fun `expiry before issue is caught before the server sees it`() =
        assertEquals(
            "The expiry date is before the issue date",
            VaultDraft(issuedOn = "2026-01-01", expiresOn = "2025-12-31").problem,
        )

    @Test fun `over-long fields are caught`() {
        assertEquals("That number is too long", VaultDraft(number = "9".repeat(101)).problem)
        assertEquals("That name is too long", VaultDraft(title = "x".repeat(101)).problem)
    }

    @Test fun `blank fields travel as null`() {
        val input = VaultDraft(type = "pan", title = "  ", number = " ABCDE1234F ", notes = "").toInput()
        assertEquals(VaultInput("pan", null, null, "ABCDE1234F", null, null, null), input)
    }

    @Test fun `editing starts from the stored document`() {
        val doc =
            VaultDocument(
                id = "d1",
                type = "passport",
                holderContactId = "c1",
                holderName = "Papa",
                number = "P1",
                expiresOn = "2030-01-01",
                files = listOf(VaultFile(groupId = "g1", mimeType = "image/jpeg")),
            )

        val draft = VaultDraft.from(doc)

        assertEquals("d1", draft.id)
        assertEquals("Papa", draft.holderName)
        assertEquals("P1", draft.number)
        assertEquals(1, draft.existingFiles.size)
        assertEquals("", draft.title)
    }
}
