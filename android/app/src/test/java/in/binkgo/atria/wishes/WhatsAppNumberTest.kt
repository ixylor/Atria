package `in`.binkgo.atria.wishes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppNumberTest {
    @Test fun `indian mobile with country code`() =
        assertEquals("919876543210", WhatsAppNumber.digits("+91 98765 43210"))

    @Test fun `leading zero is trunk prefix`() =
        assertEquals("919876543210", WhatsAppNumber.digits("098765 43210"))

    @Test fun `bare ten digits get 91`() =
        assertEquals("919876543210", WhatsAppNumber.digits("9876543210"))

    @Test fun `foreign number with plus is kept`() =
        assertEquals("14155550100", WhatsAppNumber.digits("+1 (415) 555-0100"))

    @Test fun `short codes are not whatsappable`() = assertNull(WhatsAppNumber.digits("100"))

    @Test fun `empty and letters are not whatsappable`() {
        assertNull(WhatsAppNumber.digits(""))
        assertNull(WhatsAppNumber.digits("call me"))
    }

    @Test fun `eleven to fifteen digits without plus are used as is`() =
        assertEquals("447911123456", WhatsAppNumber.digits("447911123456"))

    @Test fun `url encodes the message so symbols and emoji survive`() {
        val url = WhatsAppNumber.url("919876543210", "Happy birthday, A&B #1! 🎂\nLove")
        assertTrue(url.startsWith("https://wa.me/919876543210?text="))
        val encoded = url.substringAfter("text=")
        assertEquals(
            "Happy birthday, A&B #1! 🎂\nLove",
            java.net.URLDecoder.decode(encoded, "UTF-8"),
        )
        // A space must be %20, not '+': wa.me shows '+' literally.
        assertTrue(!encoded.contains("+"))
    }
}
