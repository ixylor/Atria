package `in`.binkgo.atria.ui.money

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.bills.Bill
import `in`.binkgo.atria.bills.BillPayment
import `in`.binkgo.atria.bills.BillText
import `in`.binkgo.atria.ledger.Money

/**
 * One bill: when it is next due, what state it is in, and what has been paid.
 * Only the latest payment offers Undo — undoing an older one would reopen a
 * month from the middle of the history, which is never what a slip meant.
 */
@Composable
fun BillDetailScreen(
    detail: BillDetail,
    onBack: () -> Unit,
    onPay: (Bill) -> Unit,
    onEdit: (Bill) -> Unit,
    onUndo: (BillPayment) -> Unit,
    onDelete: (Bill) -> Unit,
    saving: Boolean = false,
) {
    BackHandler(onBack = onBack)
    var confirmingDelete by remember { mutableStateOf(false) }
    val bill = detail.bill

    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("Back") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { onEdit(bill) }, enabled = !saving) { Text("Edit") }
        }

        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(bill.name, style = MaterialTheme.typography.headlineMedium)
            Text(
                bill.amountMinor?.let { Money.formatShort(it, bill.currency) } ?: "Amount varies",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                "${BillText.repeatLabel(bill.repeat)} · first due ${dateLabel(bill.firstDueOn)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                bill.nextDueOn?.let { "${BillText.whenLine(bill)} · ${dateLabel(it)}" } ?: "Paid",
                style = MaterialTheme.typography.bodyMedium,
                color = if (bill.isOverdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )

            if (!bill.isDone && bill.nextDueOn != null) {
                Button(
                    onClick = { onPay(bill) },
                    enabled = !saving,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Text("Mark paid")
                }
            }

            bill.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                Text(notes, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            }

            MoneySectionLabel("History")
            val payments = detail.payments
            if (payments != null && detail.error != null) {
                Text(detail.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            when {
                payments == null && detail.loading ->
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                payments == null ->
                    Text(
                        detail.error ?: "Couldn't load history",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                payments.isEmpty() ->
                    Text(
                        "Nothing paid yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                else ->
                    payments.forEachIndexed { index, payment ->
                        PaymentRow(payment, onUndo = if (index == 0 && !saving && !detail.loading) ({ onUndo(payment) }) else null)
                    }
            }

            HorizontalDivider(Modifier.padding(top = 20.dp))
            TextButton(
                onClick = { confirmingDelete = true },
                enabled = !saving,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text("Delete bill")
            }
            Spacer(Modifier.height(30.dp))
        }
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete “${bill.name}”?") },
            text = { Text("Its reminders stop and its payment history goes with it.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        onDelete(bill)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Delete")
                }
            },
            dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text("Keep") } },
        )
    }
}

@Composable
private fun PaymentRow(payment: BillPayment, onUndo: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                "${Money.formatShort(payment.amountMinor, payment.currency)} paid ${dateLabel(payment.paidOn)}",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                listOfNotNull("For ${dateLabel(payment.dueOn)}", payment.note?.takeIf { it.isNotBlank() })
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onUndo != null) TextButton(onClick = onUndo) { Text("Undo") }
    }
}
