package `in`.binkgo.atria.wishes

import `in`.binkgo.atria.contacts.ContactFieldDto

/** What the occasion is, from the server's `birthday | anniversary | custom`. */
enum class WishKind {
    Birthday,
    Anniversary,
    Custom;

    companion object {
        fun of(kind: String): WishKind =
            when (kind) {
                "birthday" -> Birthday
                "anniversary" -> Anniversary
                else -> Custom
            }
    }
}

data class WishTemplate(val chip: String, val text: String)

/**
 * The ready-made messages, and the two small choices around them: what to
 * call the person, and which of their numbers to send to.
 *
 * In code rather than configurable, deliberately: four good messages cover
 * the day, and the text box below them covers everything else.
 */
object WishTemplates {

    fun firstName(givenName: String?, displayName: String): String =
        givenName?.trim()?.takeIf { it.isNotEmpty() }
            ?: displayName.trim().substringBefore(' ').ifEmpty { displayName.trim() }

    fun forKind(kind: WishKind, name: String, label: String?): List<WishTemplate> =
        when (kind) {
            WishKind.Birthday ->
                listOf(
                    WishTemplate("Warm", "Happy birthday, $name! 🎂 Wishing you a wonderful year ahead."),
                    WishTemplate("Short", "Happy birthday $name! 🎉"),
                    WishTemplate("Formal", "Wishing you a very happy birthday, $name. Have a great year ahead."),
                    WishTemplate("Hinglish", "Janamdin ki dher saari shubhkamnayein, $name! 🎂"),
                )
            WishKind.Anniversary ->
                listOf(
                    WishTemplate("Warm", "Happy anniversary, $name! 💐 Wishing you both many more happy years."),
                    WishTemplate("Short", "Happy anniversary $name! 🎉"),
                    WishTemplate("Formal", "Warm wishes on your anniversary, $name."),
                    WishTemplate("Hinglish", "Shaadi ki saalgirah mubarak ho, $name! 💐"),
                )
            WishKind.Custom -> {
                val day = label?.trim()?.takeIf { it.isNotEmpty() } ?: "day"
                listOf(
                    WishTemplate("Warm", "Happy $day, $name! 🎉 Wishing you the very best."),
                    WishTemplate("Short", "Happy $day $name! 🎉"),
                    WishTemplate("Formal", "Warm wishes on your $day, $name."),
                    WishTemplate("Hinglish", "$day ki bahut bahut badhai, $name! 🎉"),
                )
            }
        }

    fun phones(fields: List<ContactFieldDto>): List<ContactFieldDto> = fields.filter { it.kind == "phone" }

    /** A mobile first — that is the number with WhatsApp on it — else the first phone. */
    fun defaultPhone(fields: List<ContactFieldDto>): ContactFieldDto? {
        val phones = phones(fields)
        return phones.firstOrNull { it.label.equals("mobile", ignoreCase = true) } ?: phones.firstOrNull()
    }
}
