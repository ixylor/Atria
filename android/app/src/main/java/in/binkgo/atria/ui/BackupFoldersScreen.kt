package `in`.binkgo.atria.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.media.Album

/**
 * Which folders auto backup watches — split out of the settings tab because a
 * device with many albums turned that one screen into mostly this list. Full
 * screen rather than a dialog: a checklist this long wants normal scrolling,
 * not a sheet with its own inner scroll fighting the page behind it.
 */
@Composable
fun BackupFoldersScreen(albums: List<Album>, chosen: Set<Long>, onToggle: (Long) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 20.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Folders to back up", style = MaterialTheme.typography.headlineSmall)
        }

        if (albums.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp)) {
                Text(
                    "No folders found on this device yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }

        // Called out at the top rather than only implied by an empty
        // checklist: nothing being backed up is a state worth naming, not
        // just a list where every row happens to be unticked.
        if (chosen.isEmpty()) {
            Text(
                "Pick at least one folder — nothing is being backed up yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }

        LazyColumn(Modifier.weight(1f).padding(horizontal = 20.dp)) {
            items(albums, key = { it.id }) { album ->
                FolderRow(album, chosen, onToggle)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun FolderRow(album: Album, chosen: Set<Long>, onToggle: (Long) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onToggle(album.id) }.padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(album.name, style = MaterialTheme.typography.bodyMedium)
            Text(
                if (album.count == 1) "1 item" else "${album.count} items",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Checkbox(checked = album.id in chosen, onCheckedChange = { onToggle(album.id) })
    }
}
