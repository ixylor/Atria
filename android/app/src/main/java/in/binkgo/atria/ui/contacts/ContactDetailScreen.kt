package `in`.binkgo.atria.ui.contacts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.contacts.ContactDetail
import `in`.binkgo.atria.contacts.ContactFieldDto
import `in`.binkgo.atria.contacts.PartialDate
import `in`.binkgo.atria.ledger.LedgerEntry
import `in`.binkgo.atria.ledger.Money

/**
 * One person, full screen.
 *
 * A sheet over the shell rather than a route of its own: the tab bar underneath
 * is irrelevant while you are looking at someone, and dismissing has to be a
 * single gesture — system back included, hence [BackHandler].
 *
 * Nothing here starts an Intent. Dialling and mailing are handed out as
 * [onCall] / [onEmail] so the Activity owns every departure from the app; a
 * composable that fires `startActivity` on its own is a composable that fires
 * it again on the next recomposition after the dialler is dismissed.
 */
@Composable
fun ContactDetailScreen(
    state: ContactsUiState,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCall: (String) -> Unit,
    onEmail: (String) -> Unit,
    onAddEntry: (direction: String, amountMinor: Long, occurredOn: String, note: String?) -> Unit,
    onSettleUp: () -> Unit,
    onDeleteEntry: (String) -> Unit,
) {
    BackHandler(onBack = onBack)

    val detail = state.open
    val photoUrl = rememberContactPhotoUrl()
    var confirmingDelete by remember { mutableStateOf(false) }

    if (detail == null) {
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        return
    }

    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.systemBars)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 40.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.Close, contentDescription = "Close")
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onEdit) { Text("Edit") }
            TextButton(
                onClick = { confirmingDelete = true },
                colors =
                    ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
            ) {
                Text("Delete")
            }
        }

        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ContactAvatar(
                name = detail.displayName,
                // The original, not the preview: this is the one place the
                // photo is large enough for the difference to show.
                url = if (detail.hasPhoto) photoUrl(detail.id, "original") else null,
                size = 96.dp,
            )
            Text(
                detail.displayName,
                style = MaterialTheme.typography.headlineSmall,
            )
            subtitleOf(detail)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // The fields the server holds, grouped the way a person thinks about
        // them. `phone`/`email` on the detail are the server's own summary of
        // the same list, so they are only used when there are no fields at all
        // — otherwise every number would appear twice.
        val grouped = detail.fields.groupBy { it.kind }
        val phones = grouped["phone"].orEmpty()
        val emails = grouped["email"].orEmpty()

        if (phones.isEmpty() && detail.phone != null) {
            FieldSection("Phone") {
                ActionRow("phone", detail.phone!!, onTap = { onCall(detail.phone!!) })
            }
        } else {
            FieldSection("Phone", phones) { field ->
                ActionRow(field.label ?: "phone", field.value, onTap = { onCall(field.value) })
            }
        }

        if (emails.isEmpty() && detail.email != null) {
            FieldSection("Email") {
                ActionRow("email", detail.email!!, onTap = { onEmail(detail.email!!) })
            }
        } else {
            FieldSection("Email", emails) { field ->
                ActionRow(field.label ?: "email", field.value, onTap = { onEmail(field.value) })
            }
        }

        FieldSection("Address", grouped["address"].orEmpty()) { field ->
            ActionRow(field.label ?: "address", field.value, onTap = null)
        }
        FieldSection("Website", grouped["url"].orEmpty()) { field ->
            ActionRow(field.label ?: "website", field.value, onTap = null)
        }

        val other =
            detail.fields.filter { it.kind !in setOf("phone", "email", "address", "url") }
        FieldSection("Other", other) { field ->
            ActionRow(field.label ?: field.kind, field.value, onTap = null)
        }

        val birthday = PartialDate.of(detail.birthday, detail.birthdayHasYear)
        val anniversary = PartialDate.of(detail.anniversary, detail.anniversaryHasYear)
        if (birthday != null || anniversary != null) {
            SectionHeading("Dates")
            birthday?.let { ActionRow("birthday", formatPartialDate(it), onTap = null) }
            anniversary?.let { ActionRow("anniversary", formatPartialDate(it), onTap = null) }
        }

        detail.notes?.takeIf { it.isNotBlank() }?.let { notes ->
            SectionHeading("Notes")
            Text(
                notes,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }

        UdharSection(
            state = state,
            onAddEntry = onAddEntry,
            onSettleUp = onSettleUp,
            onDeleteEntry = onDeleteEntry,
        )
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete ${detail.displayName}?") },
            text = {
                Text(
                    "Their details and their udhar history go with them. " +
                        "This cannot be undone."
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
 * Money owed, in either direction.
 *
 * The balance is set in display type because it is the answer to the only
 * question anyone opens this section to ask. The entries below it are evidence,
 * and are sized like evidence.
 */
@Composable
private fun UdharSection(
    state: ContactsUiState,
    onAddEntry: (String, Long, String, String?) -> Unit,
    onSettleUp: () -> Unit,
    onDeleteEntry: (String) -> Unit,
) {
    val ledger = state.ledger
    var adding by remember { mutableStateOf(false) }

    SectionHeading("Udhar")

    if (ledger == null) {
        Text(
            "Loading…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        return
    }

    val balance = ledger.balanceMinor

    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = 14.dp)
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            Money.format(if (balance < 0) -balance else balance, ledger.currency),
            style = MaterialTheme.typography.displaySmall,
            // Taken from the scheme rather than a literal red/green: `tertiary`
            // is this app's "proof / in your favour" colour and `error` its
            // "this is against you" one, and both are already contrast-checked
            // for the light and dark grounds.
            color =
                when {
                    balance > 0 -> MaterialTheme.colorScheme.tertiary
                    balance < 0 -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                },
        )
        Text(
            when {
                balance > 0 -> "owed to you"
                balance < 0 -> "you owe"
                else -> "all square"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 4.dp),
        ) {
            Button(onClick = { adding = !adding }, shape = MaterialTheme.shapes.small) {
                Text(if (adding) "Cancel" else "Add entry")
            }
            // Hidden at zero: there is nothing to settle, and a live button
            // that does nothing is worse than no button.
            if (balance != 0L) {
                OutlinedButton(onClick = onSettleUp, shape = MaterialTheme.shapes.small) {
                    Text("Settle up")
                }
            }
        }

        if (adding) {
            AddEntryForm(
                currency = ledger.currency,
                onSubmit = { direction, amountMinor, occurredOn, note ->
                    adding = false
                    onAddEntry(direction, amountMinor, occurredOn, note)
                },
            )
        }

        if (ledger.entries.isEmpty()) {
            Text(
                "Nothing lent or borrowed yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        } else {
            Spacer(Modifier.height(2.dp))
            ledger.entries.forEach { entry ->
                LedgerRow(entry = entry, onDelete = { onDeleteEntry(entry.id) })
            }
        }
    }
}

@Composable
private fun LedgerRow(entry: LedgerEntry, onDelete: () -> Unit) {
    val lent = entry.direction == "lent"

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (lent) "You lent" else "You borrowed",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                listOfNotNull(entry.occurredOn, entry.note?.takeIf { it.isNotBlank() })
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            Money.format(entry.amountMinor, entry.currency),
            style = MaterialTheme.typography.titleSmall,
            color =
                if (lent) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
        )
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Filled.Close,
                contentDescription = "Delete this entry",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * Amount, direction, date, note.
 *
 * The amount is parsed with [Money.parseMinor] on submit and the error is shown
 * under the field rather than in a dialog: whatever was typed stays on screen
 * next to the complaint about it, which is the only way someone can see what
 * was wrong with it.
 */
@Composable
private fun AddEntryForm(
    currency: String,
    onSubmit: (direction: String, amountMinor: Long, occurredOn: String, note: String?) -> Unit,
) {
    var amount by remember { mutableStateOf("") }
    var lent by remember { mutableStateOf(true) }
    var occurredOn by remember { mutableStateOf(localIsoDate()) }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = amount,
            onValueChange = {
                amount = it
                error = null
            },
            label = { Text("Amount ($currency)") },
            singleLine = true,
            isError = error != null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = lent,
                onClick = { lent = true },
                label = { Text("I lent") },
            )
            FilterChip(
                selected = !lent,
                onClick = { lent = false },
                label = { Text("I borrowed") },
            )
        }

        OutlinedTextField(
            value = occurredOn,
            onValueChange = { occurredOn = it },
            label = { Text("Date") },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text("Note (optional)") },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            onClick = {
                val minor = Money.parseMinor(amount)
                when {
                    minor == null -> error = "That isn't an amount — try 250 or 250.50"
                    minor <= 0L -> error = "An entry needs an amount above zero"
                    else ->
                        onSubmit(
                            if (lent) "lent" else "borrowed",
                            minor,
                            occurredOn,
                            note.trim().ifBlank { null },
                        )
                }
            },
            shape = MaterialTheme.shapes.small,
        ) {
            Text("Save entry")
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 6.dp),
    )
}

@Composable
private fun FieldSection(
    title: String,
    fields: List<ContactFieldDto>,
    row: @Composable (ContactFieldDto) -> Unit,
) {
    if (fields.isEmpty()) return
    SectionHeading(title)
    fields.forEach { row(it) }
}

@Composable
private fun FieldSection(title: String, content: @Composable () -> Unit) {
    SectionHeading(title)
    content()
}

/**
 * Label above, value below, and the whole row is the target when there is
 * something to tap — a small "call" affordance beside a number is a smaller
 * touch target than the number itself, for no gain.
 */
@Composable
private fun ActionRow(label: String, value: String, onTap: (() -> Unit)?) {
    Column(
        Modifier.fillMaxWidth()
            .then(if (onTap != null) Modifier.clickable(onClick = onTap) else Modifier)
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            color =
                if (onTap != null) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun subtitleOf(detail: ContactDetail): String? {
    val role = listOfNotNull(detail.jobTitle, detail.organization).filter { it.isNotBlank() }
    return role.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

internal val MONTH_NAMES =
    listOf(
        "January",
        "February",
        "March",
        "April",
        "May",
        "June",
        "July",
        "August",
        "September",
        "October",
        "November",
        "December",
    )

/**
 * "14 March 1990", or just "14 March".
 *
 * The year is omitted entirely when [PartialDate.hasYear] is false. The stored
 * date really does carry `2000` in that case — the server needs a real date to
 * put in a date column — and printing it would invent a birth year for someone
 * who never gave one.
 */
internal fun formatPartialDate(date: PartialDate): String {
    val month = MONTH_NAMES.getOrNull(date.month - 1) ?: return date.date
    val day = date.day
    return if (date.hasYear) "$day $month ${date.date.substring(0, 4)}" else "$day $month"
}
