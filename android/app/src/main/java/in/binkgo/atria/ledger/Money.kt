package `in`.binkgo.atria.ledger

/**
 * Amounts, as integer minor units.
 *
 * Everything in the ledger is a `Long` count of paise (or cents), never a
 * `Double`, because a ledger's whole job is addition: 0.1 + 0.2 is not 0.3 in
 * binary floating point, and a balance built by summing a few dozen entries
 * drifts by amounts a person can see. Integers cannot drift — the rounding
 * happens once, where a human types a number, and never again.
 *
 * No Android imports on purpose: this is the only real logic on the ledger
 * side, so it stays testable on the JVM without a device.
 */
object Money {

    private val SYMBOLS = mapOf("INR" to "₹", "USD" to "$", "EUR" to "€", "GBP" to "£")

    private val ACCEPTED = Regex("""^(\d{1,3}(?:,\d{3})*|\d+)(?:\.(\d{1,2}))?$""")

    /**
     * `125050` becomes `₹1,250.50`.
     *
     * Plain thousands grouping, not the Indian 1,25,050 lakh grouping: the app
     * shows several currencies from the same formatter, and a grouping that is
     * right for one and wrong for the rest is worse than one that is merely
     * unfamiliar. If Indian grouping is wanted later it belongs here, keyed on
     * the currency, rather than at the call sites.
     *
     * An unknown currency code is prefixed verbatim (`CHF 12.00`) rather than
     * dropped — a number with no unit is the one thing a money display must
     * never be.
     */
    fun format(amountMinor: Long, currency: String = "INR"): String {
        val symbol = SYMBOLS[currency.uppercase()]
        val negative = amountMinor < 0

        // Taken on the absolute value so Long.MIN_VALUE cannot overflow the
        // negation; the sign is put back as text at the end.
        val absolute = if (negative) -(amountMinor.toBigInteger()) else amountMinor.toBigInteger()
        val units = absolute / 100.toBigInteger()
        val fraction = (absolute % 100.toBigInteger()).toInt()

        val grouped = group(units.toString())
        val prefix = symbol ?: "${currency.uppercase()} "
        return (if (negative) "-" else "") + prefix + grouped + "." + fraction.toString().padStart(2, '0')
    }

    /** Whole rupees omit `.00` in reminders; actual paise must never be rounded away. */
    fun formatShort(amountMinor: Long, currency: String = "INR"): String {
        val full = format(amountMinor, currency)
        return if (amountMinor % 100 == 0L) full.removeSuffix(".00") else full
    }

    /**
     * The inverse, for what a person types.
     *
     * Deliberately strict. It accepts `1,250.50`, `1250.5` and `1250`, and
     * refuses everything else — junk, a negative, or three decimal places.
     * Silently rounding `10.005` would invent half a paisa the user never
     * agreed to, and accepting a minus sign here would let a "lent" entry be
     * turned into a "borrowed" one by typing rather than by choosing, which is
     * the one thing the direction field exists to make explicit.
     */
    fun parseMinor(input: String): Long? {
        val match = ACCEPTED.find(input.trim()) ?: return null
        val (whole, decimals) = match.destructured

        val units = whole.replace(",", "").toLongOrNull() ?: return null
        // "1250.5" means fifty paise, not five: the digits are left-aligned
        // against the two available places.
        val fraction = decimals.padEnd(2, '0').toInt()

        return runCatching { Math.addExact(Math.multiplyExact(units, 100L), fraction.toLong()) }
            .getOrNull()
    }

    private fun group(digits: String): String =
        digits.reversed().chunked(3).joinToString(",").reversed()
}
