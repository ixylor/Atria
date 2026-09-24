package `in`.binkgo.atria.ui.vault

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.vault.VaultDocumentSummary
import `in`.binkgo.atria.vault.VaultLabels

/**
 * The vault: Expiring soon, Yours, then Family by holder. Rows show a masked
 * number only. The full one is a tap away, on the detail screen.
 */
@Composable
fun VaultListScreen(
    state: VaultUiState,
    /** True when the phone has no screen lock, so the vault opened unprotected. */
    insecure: Boolean,
    preview: suspend (documentId: String, groupId: String) -> ByteArray?,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (String) -> Unit,
    /** Null hides the add button. */
    onAdd: (() -> Unit)?,
) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Vault", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            if (onAdd != null) {
                FilledTonalIconButton(onClick = onAdd, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = "Add document", modifier = Modifier.size(20.dp))
                }
            }
        }

        if (insecure) {
            Text(
                "This phone has no screen lock, so the vault opens without one. " +
                    "Set a PIN or fingerprint in Settings to protect it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }

        when {
            state.loading && !state.loadedOnce ->
                Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            state.error != null && state.documents.isEmpty() ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        state.error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRetry) { Text("Try again") }
                }
            state.loadedOnce && state.documents.isEmpty() ->
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Nothing in the vault yet.", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Add your Aadhaar, PAN or passport. The numbers, the dates and the scans stay together here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (onAdd != null) {
                        Button(onClick = onAdd, shape = MaterialTheme.shapes.small) { Text("Add a document") }
                    }
                }
            else ->
                LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp)) {
                    var familyLabelled = false
                    state.sections.forEach { section ->
                        if (section.family && !familyLabelled) {
                            familyLabelled = true
                            item(key = "family") { Heading("Family") }
                        }
                        item(key = "h:" + section.key) {
                            if (section.family) SubHeading(section.title) else Heading(section.title)
                        }
                        items(section.documents, key = { section.key + ":" + it.id }) { doc ->
                            VaultRow(doc, preview, onClick = { onOpen(doc.id) })
                        }
                    }
                }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))
}

@Composable
private fun SubHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
    )
}

@Composable
private fun VaultRow(
    doc: VaultDocumentSummary,
    preview: suspend (String, String) -> ByteArray?,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            val groupId = doc.previewGroupId
            if (groupId != null) {
                VaultThumbnail(key = groupId, load = { preview(doc.id, groupId) }, modifier = Modifier.fillMaxSize()) {
                    TypeBadge(doc.type)
                }
            } else {
                TypeBadge(doc.type)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                VaultLabels.title(doc.type, doc.title),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val line = listOfNotNull(doc.holderName, VaultLabels.mask(doc.number)).joinToString(" Â· ")
            if (line.isNotEmpty()) {
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        VaultLabels.chip(doc.status, doc.daysLeft, doc.expiresOn)?.let { chip ->
            Spacer(Modifier.width(8.dp))
            ExpiryChip(chip, doc.status)
        }
    }
}
