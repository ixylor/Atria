package `in`.binkgo.atria.ui.dialer

import `in`.binkgo.atria.contacts.ContactSummary

/**
 * The punctuation a written phone number is allowed to carry.
 *
 * Everything here survives into the `tel:` URI, because the dialer app knows
 * what to do with it — a stripped-down "digits only" number would lose the `+`
 * that makes an international number dial at all.
 */
private const val NUMBER_PUNCTUATION = "+*#()-. "

/**
 * The fewest digits worth offering to dial.
 *
 * Three, not one: the shortest numbers anyone actually dials are the emergency
 * and service codes (112, 100, 911), and a call button that lights up on the
 * first keypress offers to ring a number the user has not finished thinking of.
 */
private const val MIN_DIALABLE_DIGITS = 3

internal fun digitsOf(value: String): String = value.filter { it.isDigit() }

/**
 * The query as something to dial, or null if it is a name.
 *
 * A dialer's text box holds two different kinds of thing and only one of them
 * can be rung. Deciding by "is every character part of a number" rather than by
 * "does it contain a digit" keeps a house number in a search for `12 Nehru
 * Road` from turning the call button on.
 */
internal fun dialableNumber(query: String): String? {
    val trimmed = query.trim()
    if (trimmed.length < MIN_DIALABLE_DIGITS) return null
    if (digitsOf(trimmed).length < MIN_DIALABLE_DIGITS) return null
    if (!trimmed.all { it.isDigit() || it in NUMBER_PUNCTUATION }) return null
    return trimmed
}

/**
 * Whether a contact's number contains the digits typed.
 *
 * Both sides are reduced to digits first, so `98765` finds a number stored as
 * `+91 98765 43210`. Note this only re-checks what the server already matched
 * — see [DialerViewModel], which explains why a search spanning the spaces in a
 * stored number can still miss.
 */
internal fun matchesNumber(phone: String?, digits: String): Boolean =
    phone != null && digits.isNotEmpty() && digitsOf(phone).contains(digits)

/**
 * Reorders a page of matches for someone who is trying to place a call.
 *
 * The server answers alphabetically, which is right for an address book and
 * wrong here: typing digits means "find me this number", and the person whose
 * number it is can be anywhere in the alphabet. Contacts with no number at all
 * sink to the bottom rather than being dropped — they matched something the
 * user typed, and silently hiding them would look like the search was broken.
 *
 * `sortedBy` is stable, so within each band the server's ordering survives.
 */
internal fun rankForCalling(results: List<ContactSummary>, query: String): List<ContactSummary> {
    val digits = digitsOf(query)
    return results.sortedBy { contact ->
        when {
            digits.isNotEmpty() && matchesNumber(contact.phone, digits) -> 0
            contact.phone != null -> 1
            else -> 2
        }
    }
}

/**
 * What the call button rings.
 *
 * A typed number wins over the list, because someone who has keyed in eleven
 * digits means those digits even if a contact happens to match them. With a
 * name typed there is nothing to dial but a result, and the first callable one
 * is the same row the user's thumb is already next to.
 */
internal fun callTarget(query: String, results: List<ContactSummary>): String? =
    dialableNumber(query) ?: results.firstNotNullOfOrNull { it.phone }
