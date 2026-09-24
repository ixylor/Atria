package `in`.binkgo.atria.ui.contacts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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

/** Which confirmation is open. One at a time, so one state rather than three flags. */
private enum class Confirm { BackUp, Resync, RemoveDuplicates }

/**
 * Contact backup, opened from the settings tab.
 *
 * Its own page because it now answers three questions the settings row had no
 * room for: how much of the phone is already in Atria, what a backup is about
 * to do, and whether anyone is stored twice. Every action that writes asks
 * first and says what it will do in numbers — "12 new, 840 already backed up"
 * is the answer to "will this duplicate everything?" before it is asked.
 */
@Composable
fun ContactBackupScreen(
    state: ContactBackupState,
    granted: Boolean,
    onGrant: () -> Unit,
    onCheck: () -> Unit,
    onBackUp: (force: Boolean) -> Unit,
    onFindDuplicates: () -> Unit,
    onRemoveDuplicates: () -> Unit,
    onBack: () -> Unit,
) {
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 20.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Contact backup", style = MaterialTheme.typography.headlineSmall)
        }

        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            if (!granted) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Atria can keep a copy of your phone's contacts, so they survive a lost " +
                            "phone. It only ever reads them — nothing is written back.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = onGrant, shape = MaterialTheme.shapes.small) {
                        Text("Allow contacts")
                    }
                }
            } else {
                BackupSection(
                    state = state,
                    onCheck = onCheck,
                    onBackUp = { confirm = Confirm.BackUp },
                    onResync = { confirm = Confirm.Resync },
                )
            }

            DuplicatesSection(
                state = state,
                onFind = onFindDuplicates,
                onRemove = { confirm = Confirm.RemoveDuplicates },
            )
        }
    }

    when (confirm) {
        Confirm.BackUp ->
            ConfirmDialog(
                title = "Back up contacts?",
                body =
                    "${state.toUpload ?: 0} new or changed contacts will be uploaded. " +
                        "${state.backedUp ?: 0} are already backed up and won't be added again.",
                action = "Back up",
                onConfirm = { onBackUp(false) },
                onDismiss = { confirm = null },
            )

        Confirm.Resync ->
            ConfirmDialog(
                title = "Resync everything?",
                body =
                    "Sends all ${state.onPhone ?: 0} contacts again, ignoring what is already " +
                        "backed up. Contacts already in Atria are updated in place, not " +
                        "duplicated — but it takes longer. Use it only if something looks wrong.",
                action = "Resync",
                onConfirm = { onBackUp(true) },
                onDismiss = { confirm = null },
            )

        Confirm.RemoveDuplicates -> {
            val count = state.duplicates?.removable ?: 0
            ConfirmDialog(
                title = if (count == 1) "Remove 1 duplicate?" else "Remove $count duplicates?",
                body =
                    "One copy of each person is kept. Udhar entries on a removed copy move to " +
                        "the kept one, and the phone won't bring the removed copies back.",
                action = "Remove",
                destructive = true,
                onConfirm = onRemoveDuplicates,
                onDismiss = { confirm = null },
            )
        }

        null -> Unit
    }
}

@Composable
private fun BackupSection(
    state: ContactBackupState,
    onCheck: () -> Unit,
    onBackUp: () -> Unit,
    onResync: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionHeading(
            "This phone",
            "Backed up once a day on its own. Nothing is ever written back to your phone.",
        )

        Column {
            FactRow("Contacts on this phone", state.onPhone?.toString() ?: "—")
            FactRow("Already backed up", state.backedUp?.toString() ?: "—")
            FactRow("New or changed", state.toUpload?.toString() ?: "—")
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }

        when {
            state.checking -> StatusLine("Checking what's already backed up…", busy = true)
            state.checkFailed ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Couldn't reach Atria to check.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onCheck) { Text("Retry") }
                }
            state.toUpload == 0 && !state.syncing ->
                StatusLine("Everything on this phone is already backed up.")
        }

        if (state.syncing) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.progressOf > 0) {
                    LinearProgressIndicator(
                        progress = { state.progressDone.toFloat() / state.progressOf },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Text(
                    when {
                        state.waitingForNetwork -> "Waiting for a connection…"
                        state.progressOf > 0 ->
                            "Uploading ${state.progressDone} of ${state.progressOf}…"
                        else -> "Backing up…"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Disabled rather than hidden when there is nothing to send, so the
            // reason sits right beside it instead of a button that vanished.
            Button(
                onClick = onBackUp,
                enabled = !state.syncing && !state.checking && (state.toUpload ?: 0) > 0,
                shape = MaterialTheme.shapes.small,
            ) {
                if (state.syncing) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Backing up")
                } else {
                    Text("Back up now")
                }
            }
            OutlinedButton(
                onClick = onResync,
                enabled = !state.syncing && !state.checking && (state.onPhone ?: 0) > 0,
                shape = MaterialTheme.shapes.small,
            ) {
                Text("Resync everything")
            }
        }

        state.lastRun?.let { run ->
            Text(
                "Last backup: ${run.created} added, ${run.updated} updated, " +
                    "${run.alreadyBackedUp} already backed up" +
                    if (run.skipped > 0) ", ${run.skipped} skipped." else ".",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DuplicatesSection(
    state: ContactBackupState,
    onFind: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionHeading(
            "Duplicates",
            "The same person stored more than once — same name and the same numbers.",
        )

        val report = state.duplicates
        when {
            state.findingDuplicates -> StatusLine("Looking for duplicates…", busy = true)
            state.removingDuplicates -> StatusLine("Removing duplicates…", busy = true)
            report == null ->
                OutlinedButton(onClick = onFind, shape = MaterialTheme.shapes.small) {
                    Text("Find duplicates")
                }
            report.removable == 0 -> {
                StatusLine("No duplicates. Everyone is stored once.")
                TextButton(onClick = onFind) { Text("Check again") }
            }
            else -> {
                Column {
                    report.groups.take(MAX_LISTED).forEach { group ->
                        FactRow(
                            group.keep.displayName,
                            "${group.remove.size + 1} copies",
                            detail = group.keep.phone,
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (report.groups.size > MAX_LISTED) {
                        Text(
                            "and ${report.groups.size - MAX_LISTED} more",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
                Button(
                    onClick = onRemove,
                    shape = MaterialTheme.shapes.small,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                ) {
                    Text(
                        if (report.removable == 1) "Remove 1 duplicate"
                        else "Remove ${report.removable} duplicates"
                    )
                }
            }
        }
    }
}

/** Enough to recognise the problem; the rest is a count. */
private const val MAX_LISTED = 20

@Composable
private fun SectionHeading(title: String, subtitle: String) {
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatusLine(text: String, busy: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FactRow(label: String, value: String, detail: String? = null) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    body: String,
    action: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirm()
                },
                colors =
                    if (destructive) {
                        ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    } else {
                        ButtonDefaults.textButtonColors()
                    },
            ) {
                Text(action)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
