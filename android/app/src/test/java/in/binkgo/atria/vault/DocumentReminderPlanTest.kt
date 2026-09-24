package `in`.binkgo.atria.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentReminderPlanTest {
    private fun doc(
        id: String = "d1",
        expiresOn: String = "2026-10-24",
        daysLeft: Int = 30,
        milestone: String? = "30",
        holderName: String? = "Papa",
        status: String = "soon",
    ) = ExpiringDocument(id, "passport", null, holderName, expiresOn, daysLeft, status, milestone)

    @Test fun `the key carries the expiry date, so editing it re-arms the reminders`() {
        assertEquals("d1:2026-10-24:30", DocumentReminderPlan.key(doc()))
        assertEquals("d1:2036-10-24:30", DocumentReminderPlan.key(doc(expiresOn = "2036-10-24")))
    }

    @Test fun `a day that is not a milestone has no key`() = assertNull(DocumentReminderPlan.key(doc(milestone = null)))

    @Test fun `only milestone days not yet announced are due`() {
        val due =
            DocumentReminderPlan.due(
                listOf(doc("a"), doc("b", milestone = null), doc("c")),
                sent = setOf("c:2026-10-24:30"),
            )

        assertEquals(listOf("a"), due.map { it.id })
    }

    // A second run on the same day must not buzz again.
    @Test fun `a second run the same day finds nothing due`() {
        val first = DocumentReminderPlan.due(listOf(doc()), emptySet())
        val sent = first.mapNotNull(DocumentReminderPlan::key).toSet()

        assertTrue(DocumentReminderPlan.due(listOf(doc()), sent).isEmpty())
    }

    @Test fun `prune forgets documents that left the window, keeps the rest`() {
        val kept =
            DocumentReminderPlan.prune(
                sent = setOf("d1:2026-10-24:90", "gone:2026-01-01:expired-3"),
                current = listOf(doc()),
                newKeys = listOf("d1:2026-10-24:30"),
            )

        assertEquals(setOf("d1:2026-10-24:90", "d1:2026-10-24:30"), kept)
    }

    @Test fun `headlines read as sentences`() {
        assertEquals("Passport (Papa) expires in 30 days", DocumentReminderPlan.headline(doc()))
        assertEquals("Passport expires today", DocumentReminderPlan.headline(doc(daysLeft = 0, holderName = null)))
        assertEquals(
            "Passport (Papa) expired 2 weeks ago",
            DocumentReminderPlan.headline(doc(daysLeft = -14, status = "expired")),
        )
        assertEquals("3 documents need attention", DocumentReminderPlan.summary(3))
    }
}
