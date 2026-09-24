package `in`.binkgo.atria.wishes

import `in`.binkgo.atria.contacts.ContactFieldDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WishTemplatesTest {
    @Test fun `given name wins`() = assertEquals("Asha", WishTemplates.firstName("Asha", "Dr Asha Patel"))

    @Test fun `falls back to first word of display name`() =
        assertEquals("Ravi", WishTemplates.firstName(null, "Ravi Kumar"))

    @Test fun `blank given name is ignored`() =
        assertEquals("Ravi", WishTemplates.firstName("  ", "Ravi Kumar"))

    @Test fun `single word name`() = assertEquals("Mom", WishTemplates.firstName(null, "Mom"))

    @Test fun `birthday templates fill the name`() {
        val t = WishTemplates.forKind(WishKind.Birthday, "Asha", null)
        assertEquals(listOf("Warm", "Short", "Formal", "Hinglish"), t.map { it.chip })
        assertEquals("Happy birthday, Asha! 🎂 Wishing you a wonderful year ahead.", t[0].text)
        assertEquals("Janamdin ki dher saari shubhkamnayein, Asha! 🎂", t[3].text)
    }

    @Test fun `anniversary templates`() =
        assertEquals(
            "Happy anniversary, Asha! 💐 Wishing you both many more happy years.",
            WishTemplates.forKind(WishKind.Anniversary, "Asha", null)[0].text,
        )

    @Test fun `custom label is kept exactly as typed`() =
        assertEquals(
            "Happy Work anniversary, Asha! 🎉 Wishing you the very best.",
            WishTemplates.forKind(WishKind.Custom, "Asha", "Work anniversary")[0].text,
        )

    @Test fun `kind parsing`() {
        assertEquals(WishKind.Birthday, WishKind.of("birthday"))
        assertEquals(WishKind.Anniversary, WishKind.of("anniversary"))
        assertEquals(WishKind.Custom, WishKind.of("custom"))
    }

    private fun phone(value: String, label: String? = null) = ContactFieldDto("phone", label, value)

    @Test fun `mobile is preferred`() =
        assertEquals(
            "2",
            WishTemplates.defaultPhone(
                listOf(phone("1", "home"), phone("2", "mobile"), ContactFieldDto("email", null, "a@b")),
            )?.value,
        )

    @Test fun `first phone otherwise`() =
        assertEquals("1", WishTemplates.defaultPhone(listOf(phone("1", "home"), phone("2")))?.value)

    @Test fun `no phone`() =
        assertNull(WishTemplates.defaultPhone(listOf(ContactFieldDto("email", null, "a@b"))))
}
