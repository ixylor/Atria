package `in`.binkgo.atria.ui.vault

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.contacts.ContactSummary
import `in`.binkgo.atria.ui.calendar.isoFromUtcMillis
import `in`.binkgo.atria.ui.calendar.utcMillisOf
import `in`.binkgo.atria.vault.VaultDraft
import `in`.binkgo.atria.vault.VaultLabels
import kotlinx.coroutines.delay

private enum class DateField { Issued, Expires }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultFormScreen(
    draft: VaultDraft,
    saving: Boolean,
    searchContacts: suspend (String) -> List<ContactSummary>?,
    onChange: (VaultDraft) -> Unit,
    onScan: () -> Unit,
    onPickFile: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    var pickingType by remember { mutableStateOf(false) }
    var pickingHolder by remember { mutableStateOf(false) }
    var pickingDate by remember { mutableStateOf<DateField?>(null) }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars).imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onCancel, enabled = !saving) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
            Text(
                if (draft.id == null) "New document" else "Edit document",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onSave, enabled = !saving && draft.problem == null, shape = MaterialTheme.shapes.small) {
                Text(if (saving) "Savingâ€¦" else "Save")
            }
        }

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box {
                PickerRow("Type", VaultLabels.typeLabel(draft.type)) { pickingType = true }
                DropdownMenu(expanded = pickingType, onDismissRequest = { pickingType = false }) {
                    VaultLabels.TYPES.forEach { type ->
                        DropdownMenuItem(
                            text = { Text(VaultLabels.typeLabel(type)) },
                            onClick = {
                                pickingType = false
                                onChange(draft.copy(type = type))
                            },
                        )
                    }
                }
            }

            OutlinedTextField(
                value = draft.title,
                onValueChange = { onChange(draft.copy(title = it)) },
                label = { Text(if (draft.type == "other") "Name" else "Label (optional)") },
                singleLine = true,
                isError = draft.type == "other" && draft.title.isBlank(),
                modifier = Modifier.fillMaxWidth(),
            )

            PickerRow("Whose", draft.holderName ?: "Mine") { pickingHolder = true }

            OutlinedTextField(
                value = draft.number,
                onValueChange = { onChange(draft.copy(number = it)) },
                label = { Text("Number") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            PickerRow("Issued", VaultLabels.date(draft.issuedOn) ?: "Not set") { pickingDate = DateField.Issued }
            PickerRow("Expires", VaultLabels.date(draft.expiresOn) ?: "Not set") { pickingDate = DateField.Expires }

            OutlinedTextField(
                value = draft.notes,
                onValueChange = { onChange(draft.copy(notes = it)) },
                label = { Text("Notes") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )

            draft.problem?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            Text("Files", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))

            draft.existingFiles
                .filterNot { it.groupId in draft.removedGroupIds }
                .forEach { file ->
                    FileLine(file.fileName ?: if (file.isPdf) "PDF" else "Photo") {
                        onChange(draft.copy(removedGroupIds = draft.removedGroupIds + file.groupId))
                    }
                }
            draft.pending.forEach { file ->
                FileLine((file.name ?: if (file.mimeType == "application/pdf") "PDF" else "Scanned page") + " Â· new") {
                    onChange(draft.copy(pending = draft.pending.filterNot { it.id == file.id }))
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onScan, enabled = !saving, shape = MaterialTheme.shapes.small) { Text("Scan") }
                OutlinedButton(onClick = onPickFile, enabled = !saving, shape = MaterialTheme.shapes.small) {
                    Text("Pick file")
                }
            }
            Text(
                "Photos and PDFs up to 4 MB. Large photos are made smaller automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 30.dp),
            )
        }
    }

    if (pickingHolder) {
        HolderPickerDialog(
            search = searchContacts,
            onPick = { id, name ->
                pickingHolder = false
                onChange(draft.copy(holderContactId = id, holderName = name))
            },
            onDismiss = { pickingHolder = false },
        )
    }

    pickingDate?.let { field ->
        val current = if (field == DateField.Issued) draft.issuedOn else draft.expiresOn
        val picker = rememberDatePickerState(initialSelectedDateMillis = current?.let(::utcMillisOf))
        val set = { value: String? ->
            onChange(if (field == DateField.Issued) draft.copy(issuedOn = value) else draft.copy(expiresOn = value))
            pickingDate = null
        }
        DatePickerDialog(
            onDismissRequest = { pickingDate = null },
            confirmButton = {
                TextButton(onClick = { set(picker.selectedDateMillis?.let(::isoFromUtcMillis) ?: current) }) {
                    Text("Done")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { set(null) }) { Text("Clear") }
                    TextButton(onClick = { pickingDate = null }) { Text("Cancel") }
                }
            },
        ) {
            DatePicker(state = picker)
        }
    }
}

@Composable
private fun PickerRow(label: String, value: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun FileLine(name: String, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        TextButton(onClick = onRemove) { Text("Remove") }
    }
}

/** "Mine", or one of the owner's Atria contacts, searched on the server as they type. */
@Composable
private fun HolderPickerDialog(
    search: suspend (String) -> List<ContactSummary>?,
    onPick: (id: String?, name: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ContactSummary>?>(emptyList()) }

    LaunchedEffect(query) {
        delay(250)
        results = search(query)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Whose document?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Mine",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().clickable { onPick(null, null) }.padding(vertical = 10.dp),
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search people") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                when (val list = results) {
                    null -> Text("Couldn't search right now", color = MaterialTheme.colorScheme.error)
                    else ->
                        LazyColumn(Modifier.heightIn(max = 280.dp)) {
                            items(list, key = { it.id }) { contact ->
                                Text(
                                    contact.displayName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier =
                                        Modifier.fillMaxWidth()
                                            .clickable { onPick(contact.id, contact.displayName) }
                                            .padding(vertical = 10.dp),
                                )
                            }
                        }
                }
            }
        },
    )
}
