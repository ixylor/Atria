package `in`.binkgo.atria.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultSectionsTest {
    private fun doc(
        id: String,
        status: String = "ok",
        daysLeft: Int? = 400,
        holderId: String? = null,
        holderName: String? = null,
    ) =
        VaultDocumentSummary(
            id = id,
            type = "passport",
            holderContactId = holderId,
            holderName = holderName,
            status = status,
            daysLeft = daysLeft,
        )

    @Test fun `expiring soon comes first, soonest first, and only once`() {
        val sections =
            VaultSections.of(
                listOf(
                    doc("mine"),
                    doc("papa-soon", "soon", 20, "c1", "Papa"),
                    doc("mine-expired", "expired", -3),
                )
            )

        assertEquals("Expiring soon", sections[0].title)
        assertEquals(listOf("mine-expired", "papa-soon"), sections[0].documents.map { it.id })
        assertEquals(listOf("mine"), sections[1].documents.map { it.id })
        assertEquals(2, sections.size)
    }

    @Test fun `yours holds the owner's own documents`() {
        val sections = VaultSections.of(listOf(doc("a"), doc("b", status = "none", daysLeft = null)))

        assertEquals(listOf("Yours"), sections.map { it.title })
    }

    @Test fun `family is grouped by holder and sorted by name`() {
        val sections =
            VaultSections.of(
                listOf(
                    doc("p1", holderId = "c2", holderName = "Papa"),
                    doc("m1", holderId = "c1", holderName = "Maa"),
                    doc("p2", holderId = "c2", holderName = "Papa"),
                )
            )

        assertEquals(listOf("Maa", "Papa"), sections.map { it.title })
        assertTrue(sections.all { it.family })
        assertEquals(listOf("p1", "p2"), sections[1].documents.map { it.id })
    }

    // Two contacts may share a name. Grouping by name would pour one person's
    // passport into the other's section.
    @Test fun `two holders with the same name stay apart`() {
        val sections =
            VaultSections.of(
                listOf(doc("a", holderId = "c1", holderName = "Ravi"), doc("b", holderId = "c2", holderName = "Ravi"))
            )

        assertEquals(2, sections.size)
    }

    @Test fun `an empty vault has no sections`() = assertEquals(emptyList<VaultSection>(), VaultSections.of(emptyList()))
}
