package `in`.binkgo.atria.wishes

import java.net.URLEncoder

/**
 * A saved phone number as `wa.me` wants it: digits only, country code
 * first, no `+` and no trunk `0`.
 *
 * India is assumed for a bare ten-digit number because that is how nearly
 * every number in an Indian address book is saved. Anything too short to be
 * a mobile — short codes, extensions — answers null, and the screen offers
 * SMS for it instead.
 */
object WhatsAppNumber {

    fun digits(raw: String): String? {
        val trimmed = raw.trim()
        val hasPlus = trimmed.startsWith("+")
        var digits = trimmed.filter { it.isDigit() }
        if (digits.isEmpty()) return null

        if (hasPlus) return digits.takeIf { it.length in 8..15 }

        if (digits.startsWith("0")) digits = digits.drop(1)
        return when (digits.length) {
            10 -> "91$digits"
            in 11..15 -> digits
            else -> null
        }
    }

    /**
     * `URLEncoder` writes a space as `+`, which is right for forms and wrong
     * here: wa.me shows the `+` literally. Swapping it for `%20` is safe
     * because a real `+` in the message is already `%2B` by then.
     */
    fun url(digits: String, message: String): String =
        "https://wa.me/$digits?text=" + URLEncoder.encode(message, "UTF-8").replace("+", "%20")
}
