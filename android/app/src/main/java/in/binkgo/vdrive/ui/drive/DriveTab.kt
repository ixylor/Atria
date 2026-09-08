package `in`.binkgo.vdrive.ui.drive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import `in`.binkgo.vdrive.drive.DriveAlbum
import `in`.binkgo.vdrive.drive.RemoteMedia

/** Which half of the v-drive tab is showing. */
enum class DriveSection {
    Photos,
    Albums,
}

/**
 * The v-drive tab: everything that lives on the server.
 *
 * Photos and Albums are one tab with a switch rather than two bottom tabs,
 * because they are the same content seen two ways and the bottom bar already
 * carries the device/server distinction. Making them siblings of "Albums"
 * (device folders) would put two things called Albums in one bar.
 *
 * This composable owns the header for both halves, the selection bar, and the
 * naming dialog. The grids below it stay ignorant of albums entirely.
 */
@Composable
fun DriveTab(
    gallery: RemoteGalleryState,
    albums: DriveAlbumsState,
    onLoadMore: () -> Unit,
    onOpenPhoto: (RemoteMedia) -> Unit,
    onStartSelecting: () -> Unit,
    onClearSelection: () -> Unit,
    onCreateAlbum: (String) -> Unit,
    onRefreshAlbums: () -> Unit,
    onOpenAlbum: (DriveAlbum) -> Unit,
    onCloseAlbum: () -> Unit,
    onCreateLink: (Boolean) -> Unit,
    onShareTelegram: (String, Boolean) -> Unit,
    onShareExisting: (String) -> Unit,
    onRevoke: (String) -> Unit,
    onDeleteAlbum: () -> Unit,
    padding: PaddingValues,
) {
    // Saveable: a rotation should not throw the user back to Photos.
    var section by rememberSaveable { mutableStateOf(DriveSection.Photos) }
    var naming by remember { mutableStateOf(false) }
    var albumName by remember { mutableStateOf("") }

    // An open album is a screen of its own, header and all.
    albums.open?.let { detail ->
        DriveAlbumDetailScreen(
            detail = detail,
            state = albums,
            onBack = onCloseAlbum,
            onCreateLink = onCreateLink,
            onShareTelegram = onShareTelegram,
            onShareExisting = onShareExisting,
            onRevoke = onRevoke,
            onDeleteAlbum = onDeleteAlbum,
            padding = padding,
        )
        return
    }

    // Leaving selection is what Back should do first — closing the tab out
    // from under a half-made selection loses work the user cannot get back
    // without re-picking every photo.
    BackHandler(enabled = gallery.selecting, onBack = onClearSelection)

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.windowInsetsPadding(WindowInsets.systemBars)) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Your v-drive", style = MaterialTheme.typography.headlineMedium)

                if (gallery.selecting) {
                    SelectionBar(
                        count = gallery.selectedCount,
                        busy = albums.busy,
                        onCancel = onClearSelection,
                        onCreate = {
                            albumName = ""
                            naming = true
                        },
                    )
                } else {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = section == DriveSection.Photos,
                            onClick = { section = DriveSection.Photos },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        ) {
                            Text("Photos")
                        }
                        SegmentedButton(
                            selected = section == DriveSection.Albums,
                            onClick = {
                                section = DriveSection.Albums
                                // Read on first switch rather than at launch:
                                // a user who never opens Albums should not pay
                                // for the request.
                                if (!albums.loadedOnce) onRefreshAlbums()
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        ) {
                            Text("Albums")
                        }
                    }

                    if (section == DriveSection.Photos && gallery.items.isNotEmpty()) {
                        TextButton(onClick = onStartSelecting, contentPadding = PaddingValues(0.dp)) {
                            Text("Select photos to make an album")
                        }
                    }
                }
            }
        }

        when (section) {
            DriveSection.Photos ->
                RemoteGalleryScreen(
                    state = gallery,
                    onLoadMore = onLoadMore,
                    onOpen = onOpenPhoto,
                    padding = padding,
                )
            DriveSection.Albums ->
                DriveAlbumsScreen(
                    state = albums,
                    onOpen = onOpenAlbum,
                    onRetry = onRefreshAlbums,
                    padding = padding,
                )
        }
    }

    if (naming) {
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Name this album") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = albumName,
                        onValueChange = { albumName = it.take(120) },
                        singleLine = true,
                        label = { Text("Album name") },
                    )
                    Text(
                        "${gallery.selectedCount} photo" +
                            (if (gallery.selectedCount == 1) "" else "s") +
                            " will go in.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = albumName.isNotBlank() && !albums.busy,
                    onClick = {
                        naming = false
                        onCreateAlbum(albumName)
                        section = DriveSection.Albums
                    },
                ) {
                    Text("Create")
                }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SelectionBar(count: Int, busy: Boolean, onCancel: () -> Unit, onCreate: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            if (count == 0) "Tap photos to pick them" else "$count selected",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onCancel) { Text("Cancel") }
        Button(onClick = onCreate, enabled = count > 0 && !busy) { Text("Create album") }
    }
}
