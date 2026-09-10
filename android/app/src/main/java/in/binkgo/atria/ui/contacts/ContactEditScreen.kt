package `in`.binkgo.atria.ui.contacts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.contacts.ContactFieldDto
import `in`.binkgo.atria.contacts.ContactInput
import `in`.binkgo.atria.contacts.PartialDate

/**
 * Add or edit a person.
 *
 * Stateless over [draft]: every keystroke goes up through [onChange] and comes
 * back down, so a rotation or a process death mid-form loses nothing. The only
 * local state is which optional sections are open — genuinely presentational,
 * and not worth a round trip.
 *
 * The form is deliberately long rather than paginated. Editing a contact is a
 * task people do once and want to be over; a wizard would turn four fields into
 * four screens.
 */
@Composable
fun ContactEditScreen(
    draft: ContactInput,
    saving: Boolean,
    onChange: (ContactInput) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)

    var moreNames by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onCancel) {
                Icon(Icons.Filled.Close, contentDescription = "Cancel")
            }
            Text(
                if (draft.displayName.isNullOrBlank()) "New contact" else "Edit contact",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 4.dp).weight(1f),
            )
            if (saving) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                TextButton(onClick = onSave) { Text("Save") }
            }
        }

        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Heading("Name")
            Field("Display name", draft.displayName) { onChange(draft.copy(displayName = it)) }
            Field("First name", draft.givenName) { onChange(draft.copy(givenName = it)) }
            Field("Middle name", draft.middleName) { onChange(draft.copy(middleName = it)) }
            Field("Last name", draft.familyName) { onChange(draft.copy(familyName = it)) }

            // Behind an expander because almost nobody has a prefix or a
            // suffix, and four empty boxes at the top of a form make the whole
            // thing look like paperwork.
            TextButton(
                onClick = { moreNames = !moreNames },
                contentPadding = PaddingValues(0.dp),
            ) {
                Text(if (moreNames) "Fewer name fields" else "More name fields")
            }
            if (moreNames) {
                Field("Prefix", draft.prefix) { onChange(draft.copy(prefix = it)) }
                Field("Suffix", draft.suffix) { onChange(draft.copy(suffix = it)) }
                Field("Nickname", draft.nickname) { onChange(draft.copy(nickname = it)) }
            }

            Heading("Work")
            Field("Organization", draft.organization) { onChange(draft.copy(organization = it)) }
            Field("Job title", draft.jobTitle) { onChange(draft.copy(jobTitle = it)) }
            Field("Department", draft.department) { onChange(draft.copy(department = it)) }

            FieldGroup("Phones", "phone", "Phone", "Add phone", draft, onChange)
            FieldGroup("Emails", "email", "Email", "Add email", draft, onChange)
            FieldGroup("Addresses", "address", "Address", "Add address", draft, onChange)
            FieldGroup("Websites", "url", "Website", "Add website", draft, onChange)

            Heading("Dates")
            PartialDateField("Birthday", draft.birthday) { onChange(draft.copy(birthday = it)) }
            PartialDateField("Anniversary", draft.anniversary) {
                onChange(draft.copy(anniversary = it))
            }

            Heading("Notes")
            OutlinedTextField(
                value = draft.notes.orEmpty(),
                onValueChange = { onChange(draft.copy(notes = it.ifBlank { null })) },
                label = { Text("Notes") },
                minLines = 3,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 12.dp),
            ) {
                Button(onClick = onSave, enabled = !saving, shape = MaterialTheme.shapes.small) {
                    Text(if (saving) "Saving…" else "Save")
                }
                OutlinedButton(
                    onClick = onCancel,
                    enabled = !saving,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text("Cancel")
                }
            }
        }
    }
}

/**
 * A repeatable group — every phone, every email — edited in place.
 *
 * [ContactInput.fields] is one flat list of every kind, so each row is edited
 * by its index in that list rather than by its index within the group;
 * rebuilding the list per group would reorder the kinds on every keystroke.
 */
@Composable
private fun FieldGroup(
    title: String,
    kind: String,
    valueLabel: String,
    addLabel: String,
    draft: ContactInput,
    onChange: (ContactInput) -> Unit,
) {
    Heading(title)

    draft.fields.forEachIndexed { index, field ->
        if (field.kind != kind) return@forEachIndexed

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = field.label.orEmpty(),
                onValueChange = { label ->
                    onChange(draft.replaceField(index, field.copy(label = label.ifBlank { null })))
                },
                label = { Text("Label") },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.width(112.dp),
            )
            OutlinedTextField(
                value = field.value,
                onValueChange = { value ->
                    onChange(draft.replaceField(index, field.copy(value = value)))
                },
                label = { Text(valueLabel) },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { onChange(draft.removeField(index)) }) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Remove",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    TextButton(
        onClick = {
            val position = draft.fields.count { it.kind == kind }
            onChange(
                draft.copy(
                    fields =
                        draft.fields +
                            ContactFieldDto(kind = kind, value = "", position = position)
                )
            )
        },
        contentPadding = PaddingValues(0.dp),
    ) {
        Text(addLabel)
    }
}

private fun ContactInput.replaceField(index: Int, field: ContactFieldDto): ContactInput =
    copy(fields = fields.toMutableList().also { it[index] = field })

private fun ContactInput.removeField(index: Int): ContactInput =
    copy(fields = fields.filterIndexed { i, _ -> i != index })

/**
 * A day, a month, and an *optional* year.
 *
 * Deliberately not a `DatePicker`. Android's picker — and every calendar
 * control — insists on a year, and a birthday with no year has to be
 * representable: it is the common case for a contact typed on a phone, and
 * forcing one would either invent a birth year or make the field unusable.
 * Three plain inputs are the only shape that can say "14 March, and I don't
 * know the year".
 *
 * Leaving the year blank stores the server's placeholder year (2000, a leap
 * year, so 29 February survives) with the flag cleared — which is exactly what
 * [PartialDate] encodes as `--MM-dd` on the wire.
 *
 * Local state rather than derived from [value]: an in-progress combination such
 * as "31" + "February" is not a real date, so the control has to emit null
 * while still showing what was typed. Reseeding from [value] would erase the
 * user's own keystrokes the moment they made an invalid pair.
 */
@Composable
private fun PartialDateField(
    label: String,
    value: PartialDate?,
    onChange: (PartialDate?) -> Unit,
) {
    var day by remember { mutableStateOf(value?.day?.toString().orEmpty()) }
    var month by remember { mutableStateOf(value?.month ?: 0) }
    var year by remember {
        mutableStateOf(if (value?.hasYear == true) value.date.substring(0, 4) else "")
    }
    var menuOpen by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun emit() {
        val dayNumber = day.trim().toIntOrNull()
        if (dayNumber == null && month == 0 && year.isBlank()) {
            error = null
            onChange(null)
            return
        }

        if (dayNumber == null || month == 0) {
            error = "Pick a day and a month"
            onChange(null)
            return
        }

        val yearText = year.trim()
        // Validation is left to PartialDate.parse, which is the same check the
        // sync path uses — two implementations of "is this a real date" is how
        // 31 February reaches the server from one screen and not the other.
        val parsed =
            if (yearText.isEmpty()) {
                PartialDate.parse("--%02d-%02d".format(month, dayNumber))
            } else {
                val yearNumber = yearText.toIntOrNull()
                if (yearNumber == null || yearText.length != 4) null
                else PartialDate.parse("%04d-%02d-%02d".format(yearNumber, month, dayNumber))
            }

        error = if (parsed == null) "That isn't a real date" else null
        onChange(parsed)
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Three inputs, one control.
        //
        // The three used to size themselves independently — a fixed-width day
        // box, a month button that grew and shrank with the length of the month
        // name, and a year field taking whatever was left — so the row changed
        // shape when the month changed and the button sat visibly shorter than
        // the fields beside it. Sharing one height and splitting the width by
        // weight makes it read as a single date, and keeps it that way on a
        // narrow phone where fixed dp widths would have overflowed.
        val fieldHeight = 56.dp

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = day,
                onValueChange = {
                    day = it.filter { c -> c.isDigit() }.take(2)
                    emit()
                },
                label = { Text("Day") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1f).height(fieldHeight),
            )

            // Widest of the three because it holds the longest content by far:
            // "September" against two digits and four.
            Box(Modifier.weight(2f)) {
                OutlinedButton(
                    onClick = { menuOpen = true },
                    shape = MaterialTheme.shapes.small,
                    // The default button height is shorter than a text field's,
                    // which is exactly what made this row look assembled from
                    // spare parts.
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.fillMaxWidth().height(fieldHeight),
                ) {
                    Text(
                        if (month == 0) "Month" else MONTH_NAMES[month - 1],
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    MONTH_NAMES.forEachIndexed { index, name ->
                        DropdownMenuItem(
                            text = { Text(name) },
                            onClick = {
                                month = index + 1
                                menuOpen = false
                                emit()
                            },
                        )
                    }
                }
            }

            OutlinedTextField(
                value = year,
                onValueChange = {
                    year = it.filter { c -> c.isDigit() }.take(4)
                    emit()
                },
                label = { Text("Year") },
                // "Optional" moved out of the label and into the placeholder,
                // where it is still the first thing seen — a placeholder shows
                // precisely while the field is empty, which is the only moment
                // the word matters — and no longer forces the narrowest column
                // in the row to carry the longest label.
                placeholder = { Text("optional") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1.3f).height(fieldHeight),
            )
        }

        error?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        if (day.isNotBlank() || month != 0 || year.isNotBlank()) {
            TextButton(
                onClick = {
                    day = ""
                    month = 0
                    year = ""
                    error = null
                    onChange(null)
                },
                contentPadding = PaddingValues(0.dp),
            ) {
                Text("Clear")
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Spacer(Modifier.height(6.dp))
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Blank means absent, so an emptied box clears the value rather than storing "". */
@Composable
private fun Field(label: String, value: String?, onChange: (String?) -> Unit) {
    OutlinedTextField(
        value = value.orEmpty(),
        onValueChange = { onChange(it.ifBlank { null }) },
        label = { Text(label) },
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    )
}
