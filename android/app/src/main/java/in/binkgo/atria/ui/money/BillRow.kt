package `in`.binkgo.atria.ui.money

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.bills.Bill
import `in`.binkgo.atria.bills.BillText
import `in`.binkgo.atria.ledger.Money
import `in`.binkgo.atria.ui.calendar.dayLabel

/**
 * One bill in a list: name, when, how much, and — where it can be paid from
 * this list — a Paid button. Shared by the Money tab and Today so the two never
 * word a bill differently.
 */
@Composable
fun BillRow(bill: Bill, onOpen: () -> Unit, onPay: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                bill.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${BillText.whenLine(bill)} · ${amountLabel(bill)}",
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (bill.isOverdue) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onPay != null && !bill.isDone) {
            FilledTonalButton(onClick = onPay, shape = MaterialTheme.shapes.small) { Text("Paid") }
        }
    }
}

/** A label over a value that opens a picker, laid out like a settings row. */
@Composable
internal fun DateRow(label: String, value: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun MoneySectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp, bottom = 2.dp))
}

/** "5 October 2026". */
internal fun dateLabel(iso: String): String = "${dayLabel(iso)} ${iso.take(4)}"

internal fun amountLabel(bill: Bill): String =
    bill.amountMinor?.let { Money.formatShort(it, bill.currency) } ?: "Varies"
