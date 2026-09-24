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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.bills.AmountField
import `in`.binkgo.atria.ui.calendar.dayLabel
import `in`.binkgo.atria.ui.calendar.isoFromUtcMillis
import `in`.binkgo.atria.ui.calendar.utcMillisOf

private val REPEATS = listOf("monthly" to "Monthly", "yearly" to "Yearly", "once" to "Once")

/** Adding or changing a bill. A whole screen, like the event editor next door. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BillFormScreen(
    draft: BillDraft,
    saving: Boolean,
    onChange: (BillDraft) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    /** Null when creating: there is nothing yet to delete. */
    onDelete: (() -> Unit)?,
) {
    BackHandler(onBack = onCancel)

    var pickingDate by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    val amountInvalid = draft.amountField is AmountField.Invalid

    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .imePadding()
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel, enabled = !saving) { Text("Cancel") }
            Text(
                if (draft.isNew) "New bill" else "Edit bill",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (saving) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(12.dp))
            } else {
                TextButton(onClick = onSave, enabled = draft.canSave) { Text("Save") }
            }
        }

        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OutlinedTextField(
                value = draft.name,
                enabled = !saving,
                onValueChange = { onChange(draft.copy(name = it)) },
                label = { Text("Name") },
                placeholder = { Text("Rent, Netflix, car EMI") },
                singleLine = true,
                isError = draft.name.trim().length > BillDraft.MAX_NAME,
                supportingText = if (draft.name.trim().length > BillDraft.MAX_NAME) ({ Text("Use up to 200 characters") }) else null,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = draft.amount,
                enabled = !saving,
                onValueChange = { onChange(draft.copy(amount = it)) },
                label = { Text("Amount") },
                placeholder = { Text("Varies") },
                prefix = { Text("₹") },
                isError = amountInvalid,
                supportingText = {
                    Text(if (amountInvalid) "Enter an amount like 1,250 or 1250.50" else "Leave empty if it varies")
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                "Repeats",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                REPEATS.forEachIndexed { index, (value, label) ->
                    SegmentedButton(
                        selected = draft.repeat == value,
                        enabled = !saving,
                        onClick = { onChange(draft.copy(repeat = value)) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = REPEATS.size),
                    ) {
                        Text(label)
                    }
                }
            }

            DateRow(
                label = if (draft.repeat == "once") "Due on" else "First due",
                value = dateLabel(draft.firstDueOn),
                onClick = { if (!saving) pickingDate = true },
            )
            Text(
                scheduleHint(draft),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = draft.notes,
                enabled = !saving,
                isError = draft.notes.length > BillDraft.MAX_NOTES,
                supportingText = if (draft.notes.length > BillDraft.MAX_NOTES) ({ Text("Use up to 10,000 characters") }) else null,
                onValueChange = { onChange(draft.copy(notes = it)) },
                label = { Text("Notes") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )

            if (onDelete != null) {
                HorizontalDivider(Modifier.padding(top = 10.dp))
                TextButton(
                    onClick = { confirmingDelete = true },
                    enabled = !saving,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Delete bill")
                }
            }

            Spacer(Modifier.height(30.dp))
        }
    }

    if (pickingDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = utcMillisOf(draft.firstDueOn))
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let { onChange(draft.copy(firstDueOn = isoFromUtcMillis(it))) }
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

    if (confirmingDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete “${draft.name.trim()}”?") },
            text = { Text("Its reminders stop and its payment history goes with it.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        onDelete()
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

/** Says out loud what the anchor date means, including the month-end rule. */
private fun scheduleHint(draft: BillDraft): String {
    val day = draft.firstDueOn.takeLast(2).toIntOrNull() ?: return ""
    return when (draft.repeat) {
        "monthly" ->
            if (day > 28) "Every month on day $day, or the last day of shorter months"
            else "Every month on day $day"
        "yearly" -> "Every year on ${dayLabel(draft.firstDueOn)}"
        else -> "Just this once"
    }
}
