package `in`.binkgo.atria.ui.money

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.bills.AmountField
import `in`.binkgo.atria.ui.calendar.isoFromUtcMillis
import `in`.binkgo.atria.ui.calendar.utcMillisOf

/**
 * Marking one occurrence paid: amount (prefilled, editable), paid date (today
 * by default) and a note. Everything is disabled while saving, and the server's
 * 409 shows as "Already marked paid" rather than as a failure.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PayDialog(draft: PayDraft, onChange: (PayDraft) -> Unit, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    var pickingDate by remember { mutableStateOf(false) }
    val invalid = draft.amount.isNotBlank() && draft.amountField !is AmountField.Valid

    AlertDialog(
        onDismissRequest = { if (!draft.saving) onDismiss() },
        title = { Text("Pay ${draft.bill.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "For the one due ${dateLabel(draft.dueOn)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = draft.amount,
                    onValueChange = { onChange(draft.copy(amount = it, error = null)) },
                    label = { Text("Amount paid") },
                    prefix = { Text("₹") },
                    isError = invalid,
                    supportingText = if (invalid) ({ Text("Enter an amount like 1,250 or 1250.50") }) else null,
                    enabled = !draft.saving && !draft.alreadyPaid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                DateRow(
                    label = "Paid on",
                    value = dateLabel(draft.paidOn),
                    onClick = { if (!draft.saving && !draft.alreadyPaid) pickingDate = true },
                )
                OutlinedTextField(
                    value = draft.note,
                    onValueChange = { onChange(draft.copy(note = it)) },
                    label = { Text("Note") },
                    enabled = !draft.saving && !draft.alreadyPaid,
                    isError = draft.note.length > PayDraft.MAX_NOTE,
                    supportingText = if (draft.note.length > PayDraft.MAX_NOTE) ({ Text("Use up to 500 characters") }) else null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                draft.error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = draft.canConfirm) {
                if (draft.saving) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text("Mark paid")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !draft.saving) {
                Text(if (draft.alreadyPaid) "Close" else "Cancel")
            }
        },
    )

    if (pickingDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = utcMillisOf(draft.paidOn))
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let { onChange(draft.copy(paidOn = isoFromUtcMillis(it))) }
                        pickingDate = false
                    }
                ) {
                    Text("Done")
                }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text("Cancel") } },
        ) {
            DatePicker(state = picker)
        }
    }
}
