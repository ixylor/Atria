package `in`.binkgo.atria.bills

import `in`.binkgo.atria.ledger.Money
import java.util.Locale

/** What the amount box currently says. */
sealed interface AmountField {
    /** Empty: the amount varies. Allowed on a bill, not on a payment. */
    data object Blank : AmountField

    data class Valid(val minor: Long) : AmountField

    data object Invalid : AmountField
}

/**
 * The amount box, read strictly.
 *
 * Built on [Money.parseMinor] so the rules are the ledger's — no rounding away
 * a third decimal, no minus sign. A leading `₹` is forgiven because people type
 * it; the bounds are the server's (1 … 10¹² paise), checked here so the Save
 * button can say no before a round trip does.
 */
object BillAmount {
    const val MAX_MINOR = 1_000_000_000_000L

    fun parse(text: String): AmountField {
        val trimmed = text.trim().removePrefix("₹").trim()
        if (trimmed.isEmpty()) return if (text.trim().isEmpty()) AmountField.Blank else AmountField.Invalid
        val minor = Money.parseMinor(trimmed) ?: return AmountField.Invalid
        return if (minor in 1..MAX_MINOR) AmountField.Valid(minor) else AmountField.Invalid
    }

    /** For prefilling: ungrouped, so editing never has to step around commas. */
    fun toField(minor: Long?): String {
        if (minor == null) return ""
        val units = minor / 100
        val fraction = minor % 100
        return if (fraction == 0L) units.toString() else "$units.${"%02d".format(Locale.US, fraction)}"
    }
}
