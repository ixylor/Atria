package `in`.binkgo.atria.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.vault.VaultFile
import `in`.binkgo.atria.vault.VaultLabels

@Composable
fun VaultDetailScreen(
    state: VaultUiState,
    preview: suspend (documentId: String, groupId: String) -> ByteArray?,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    /** An image opens full screen here; a PDF is handed to the phone's viewer. The Activity decides. */
    onOpenFile: (VaultFile) -> Unit,
    onCopyNumber: (String) -> Unit,
    onShare: () -> Unit,
    /** Null hides Edit. */
    onEdit: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    var confirmingDelete by remember { mutableStateOf(false) }
    val doc = state.open

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text(
                doc?.let { VaultLabels.withHolder(it.type, it.title, it.holderName) } ?: "",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        if (doc == null) {
            Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                val error = state.openError
                if (error != null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = onRetry) { Text("Try again") }
                    }
                } else {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
            return@Column
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (doc.files.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    doc.files.forEach { file -> FileTile(doc.id, file, preview, onOpenFile) }
                }
            }

            doc.number?.let { number ->
                Column {
                    Label("Number")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(number, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { onCopyNumber(number) }) { Text("Copy") }
                    }
                }
            }

            VaultLabels.date(doc.issuedOn)?.let { Field("Issued", it) }
            VaultLabels.date(doc.expiresOn)?.let { date ->
                Column {
                    Label("Expires")
                    Text(date, style = MaterialTheme.typography.bodyLarge)
                    VaultLabels.expiryPhrase(doc.daysLeft)?.let { phrase ->
                        Text(
                            phrase.replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.bodySmall,
                            color =
                                if (doc.status == "expired") MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            doc.notes?.let { Field("Notes", it) }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onShare,
                    enabled = !state.busy && doc.files.any { it.hasOriginal },
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(if (state.busy) "Preparingâ€¦" else "Share")
                }
                if (onEdit != null) {
                    OutlinedButton(onClick = onEdit, shape = MaterialTheme.shapes.small) { Text("Edit") }
                }
                OutlinedButton(
                    onClick = { confirmingDelete = true },
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Delete")
                }
            }
        }
    }

    if (confirmingDelete && doc != null) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete ${VaultLabels.title(doc.type, doc.title)}?") },
            text = { Text("It leaves your vault. The scans stay in your Telegram channel.") },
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

@Composable
private fun FileTile(
    documentId: String,
    file: VaultFile,
    preview: suspend (String, String) -> ByteArray?,
    onOpen: (VaultFile) -> Unit,
) {
    Box(
        Modifier.size(96.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable { onOpen(file) },
        contentAlignment = Alignment.Center,
    ) {
        val badge: @Composable () -> Unit = {
            Text(if (file.isPdf) "PDF" else "IMG", style = MaterialTheme.typography.labelLarge)
        }
        if (file.hasPreview) {
            VaultThumbnail(
                key = file.groupId,
                load = { preview(documentId, file.groupId) },
                modifier = Modifier.fillMaxSize(),
                fallback = badge,
            )
        } else {
            badge()
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Field(label: String, value: String) {
    Column {
        Label(label)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
