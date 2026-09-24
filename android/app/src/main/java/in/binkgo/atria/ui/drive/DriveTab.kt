package `in`.binkgo.atria.ui.drive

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.R
import `in`.binkgo.atria.drive.RemoteMedia

/**
 * The Atria tab: everything that lives on the server.
 *
 * Albums used to share this tab behind a segmented switch, along with public
 * links and per-person sharing. That whole feature is gone for now — it was
 * built before the app became a personal space rather than a gallery, and
 * sharing photographs with strangers is not what it is for today. The server
 * endpoints still exist, so bringing it back is a UI question rather than a
 * migration; nothing here has to be undone first.
 *
 * What remains is deliberately one thing: the photos that are safely stored.
 */
@Composable
fun DriveTab(
    gallery: RemoteGalleryState,
    onLoadMore: () -> Unit,
    onOpenPhoto: (RemoteMedia) -> Unit,
    /** Re-reads what is on the server. Passed through to the grid's pull gesture. */
    onRefresh: () -> Unit,
    /**
     * Opens the phone's own photo grid as a picker, or null while the grid is
     * selecting — a second, unrelated action in the corner during a selection
     * is how someone loses the twelve photos they had just ticked.
     */
    onBackUpPhotos: (() -> Unit)?,
    onLongOpenPhoto: (RemoteMedia) -> Unit,
    onClearSelection: () -> Unit,
    onDeleteSelected: () -> Unit,
    padding: PaddingValues,
    /** Drawn under the header, above the photos: the vault's front door. Hidden while selecting. */
    vaultEntry: @Composable () -> Unit = {},
) {
    var confirmingDelete by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.windowInsetsPadding(WindowInsets.systemBars)) {
            if (gallery.selecting) {
                SelectionBar(
                    count = gallery.selectedCount,
                    onClear = onClearSelection,
                    onDelete = { confirmingDelete = true },
                )
            } else {
            Row(
                Modifier.fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("Your Atria", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Everything that made it off this phone.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (onBackUpPhotos != null) {
                    // A filled circle rather than a bare icon: this is the one
                    // thing on the tab that adds something, and at this size an
                    // untinted glyph beside a headline reads as decoration.
                    FilledTonalIconButton(
                        onClick = onBackUpPhotos,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_backup),
                            contentDescription = "Back up photos",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            }
        }

        if (!gallery.selecting) vaultEntry()

        RemoteGalleryScreen(
            state = gallery,
            onLoadMore = onLoadMore,
            onOpen = onOpenPhoto,
            onLongOpen = onLongOpenPhoto,
            onRefresh = onRefresh,
            onClearSelection = onClearSelection,
            padding = padding,
        )
    }

    if (confirmingDelete) {
        val count = gallery.selectedCount
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text(if (count == 1) "Delete this photo?" else "Delete $count photos?") },
            text = {
                Text(
                    "This removes them from your Atria. It cannot be undone from here."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        onDeleteSelected()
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
                TextButton(onClick = { confirmingDelete = false }) { Text("Cancel") }
            },
        )
    }
}

/**
 * Replaces the tab's header while the grid is selecting, the same trade the
 * camera-roll grid makes: the title and the backup button are not useful
 * while picking photos to delete, so the space goes to the count and the
 * action that is.
 */
@Composable
private fun SelectionBar(count: Int, onClear: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onClear) { Text("Cancel") }
        Spacer(Modifier.width(4.dp))
        Text(
            if (count == 1) "1 selected" else "$count selected",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        Button(
            onClick = onDelete,
            shape = MaterialTheme.shapes.small,
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
        ) {
            Text("Delete")
        }
    }
}
