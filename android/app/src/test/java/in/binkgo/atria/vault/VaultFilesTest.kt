package `in`.binkgo.atria.vault

import org.junit.Assert.assertEquals
import org.junit.Test

class VaultFilesTest {
    @Test fun `keeps a real name`() = assertEquals("policy.pdf", VaultFiles.safeName("policy.pdf", "application/pdf"))

    @Test fun `adds the extension the type calls for`() =
        assertEquals("Front page.jpg", VaultFiles.safeName("Front page", "image/jpeg"))

    @Test fun `strips anything that could climb out of the folder`() =
        assertEquals("..secret.pdf", VaultFiles.safeName("../secret.pdf", "application/pdf"))

    @Test fun `falls back to a plain name`() {
        assertEquals("document.pdf", VaultFiles.safeName(null, "application/pdf"))
        assertEquals("document.webp", VaultFiles.safeName("  ", "image/webp"))
    }
}
