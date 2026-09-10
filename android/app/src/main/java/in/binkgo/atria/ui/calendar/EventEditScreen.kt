package `in`.binkgo.atria.ui.calendar

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Adding or changing one event.
 *
 * A whole screen rather than a bottom sheet, matching the contact editor next
 * door: there are eight fields here, two of them open pickers of their own, and
 * a sheet that keeps growing until it is a screen may as well have been one.
 *
 * There is no "starts" field until the event stops being all-day, because most
 * of what anyone puts in a personal calendar — a trip, a deadline, an
 * anniversary — has no time attached, and offering a time first invites
 * inventing one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventEditScreen(
    draft: EventDraft,
    saving: Boolean,
    onChange: (EventDraft) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    /** Null when creating: there is nothing yet to delete. */
    onDelete: (() -> Unit)?,
) {
    BackHandler(onBack = onCancel)

    var pickingDate by remember { mutableStateOf(false) }
    var pickingStart by remember { mutableStateOf(false) }
    var pickingEnd by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }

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
            TextButton(onClick = onCancel) { Text("Cancel") }

            Text(
                if (draft.isNew) "New event" else "Event",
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
                value = draft.title,
                onValueChange = { onChange(draft.copy(title = it)) },
                label = { Text("What is it") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            PickerRow(
                label = "Date",
                value = dayLabel(draft.date) + " " + draft.date.take(4),
                onClick = { pickingDate = true },
            )

            SwitchRow(
                label = "All day",
                checked = draft.startsAtMinutes == null,
                onCheckedChange = { allDay ->
                    onChange(
                        if (allDay) {
                            // The end goes with the start. An end time on an
                            // all-day event is a value the server refuses and
                            // that nothing could render.
                            draft.copy(startsAtMinutes = null, endsAtMinutes = null)
                        } else {
                            draft.copy(startsAtMinutes = DEFAULT_START_MINUTES)
                        }
                    )
                },
            )

            if (draft.startsAtMinutes != null) {
                PickerRow(
                    label = "Starts",
                    value = timeLabel(draft.startsAtMinutes) ?: "",
                    onClick = { pickingStart = true },
                )
                PickerRow(
                    label = "Ends",
                    value = timeLabel(draft.endsAtMinutes) ?: "Not set",
                    onClick = { pickingEnd = true },
                )
            }

            SwitchRow(
                label = "Every year",
                checked = draft.repeatsYearly,
                onCheckedChange = { onChange(draft.copy(repeatsYearly = it)) },
            )

            OutlinedTextField(
                value = draft.location,
                onValueChange = { onChange(draft.copy(location = it)) },
                label = { Text("Where") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = draft.notes,
                onValueChange = { onChange(draft.copy(notes = it)) },
                label = { Text("Notes") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )

            if (onDelete != null) {
                HorizontalDivider(Modifier.padding(top = 10.dp))
                TextButton(
                    onClick = { confirmingDelete = true },
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                ) {
                    Text(if (draft.repeatsYearly) "Delete every year" else "Delete event")
                }
            }

            Spacer(Modifier.height(30.dp))
        }
    }

    if (pickingDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = utcMillisOf(draft.date))

        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let {
                            onChange(draft.copy(date = isoFromUtcMillis(it)))
                        }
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

    if (pickingStart) {
        TimeDialog(
            initial = draft.startsAtMinutes ?: DEFAULT_START_MINUTES,
            onDismiss = { pickingStart = false },
            onPick = { minutes ->
                onChange(
                    draft.copy(
                        startsAtMinutes = minutes,
                        // An end before its new start is a negative duration
                        // the server would reject; dropped rather than nudged,
                        // because guessing a new end is worse than asking.
                        endsAtMinutes = draft.endsAtMinutes?.takeIf { it >= minutes },
                    )
                )
                pickingStart = false
            },
        )
    }

    if (pickingEnd) {
        TimeDialog(
            initial = draft.endsAtMinutes ?: (draft.startsAtMinutes ?: DEFAULT_START_MINUTES),
            onDismiss = { pickingEnd = false },
            onPick = { minutes ->
                onChange(
                    draft.copy(
                        endsAtMinutes = minutes.coerceAtLeast(draft.startsAtMinutes ?: 0)
                    )
                )
                pickingEnd = false
            },
        )
    }

    if (confirmingDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete “${draft.title}”?") },
            text = {
                Text(
                    if (draft.repeatsYearly) {
                        "This happens every year, so every year of it goes. " +
                            "This cannot be undone."
                    } else {
                        "This cannot be undone."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        onDelete()
                    },
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text("Keep") }
            },
        )
    }
}

/**
 * The clock, in a dialog.
 *
 * Material's picker holds hour and minute rather than minutes-past-midnight, so
 * the conversion happens here and nowhere else — the draft, the wire format and
 * the server all agree on minutes, and this is the only place that has to know
 * the picker does not.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val picker =
        rememberTimePickerState(
            initialHour = (initial / 60).coerceIn(0, 23),
            initialMinute = initial % 60,
            is24Hour = false,
        )

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onPick(picker.hour * 60 + picker.minute) }) { Text("Done") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        text = { TimePicker(state = picker) },
    )
}

/** A label with a value that opens something, laid out like a settings row. */
@Composable
private fun PickerRow(label: String, value: String, onClick: () -> Unit) {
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
private fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 9am — the hour a day's first arranged thing is most likely to be. */
private const val DEFAULT_START_MINUTES = 9 * 60
