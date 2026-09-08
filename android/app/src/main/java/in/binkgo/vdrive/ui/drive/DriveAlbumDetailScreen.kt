package `in`.binkgo.vdrive.ui.drive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import `in`.binkgo.vdrive.drive.AlbumDetail
import `in`.binkgo.vdrive.drive.DriveShare

/**
 * One album, and — if it is yours — who can see it.
 *
 * The sharing controls are drawn only for the owner. A recipient gets the
 * photos and nothing else: the server already withholds the share list from
 * them, and showing an empty "Sharing" section would imply they could add to
 * it.
 */
@Composable
fun DriveAlbumDetailScreen(
    detail: AlbumDetail,
    state: DriveAlbumsState,
    onBack: () -> Unit,
    onCreateLink: (Boolean) -> Unit,
    onShareTelegram: (String, Boolean) -> Unit,
    onShareExisting: (String) -> Unit,
    onRevoke: (String) -> Unit,
    onDeleteAlbum: () -> Unit,
    padding: PaddingValues,
) {
    BackHandler(onBack = onBack)

    var allowDownload by remember { mutableStateOf(true) }
    var telegramId by remember { mutableStateOf("") }
    var confirmingDelete by remember { mutableStateOf(false) }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 108.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        contentPadding = PaddingValues(bottom = 24.dp + padding.calculateBottomPadding()),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp)) {
                    Text("← All albums")
                }
                Text(detail.name, style = MaterialTheme.typography.headlineMedium)
                Text(
                    if (detail.photos.size == 1) "1 photo" else "${detail.photos.size} photos",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        items(detail.photos, key = { it.id }) { photo ->
            Box(
                Modifier.aspectRatio(1f)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                AsyncImage(
                    model =
                        ImageRequest.Builder(LocalContext.current)
                            .data(state.photoUrl(detail.id, photo.id))
                            .size(384)
                            .scale(Scale.FILL)
                            .crossfade(false)
                            .build(),
                    contentDescription = photo.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        if (detail.photos.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    "This album is empty.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp),
                )
            }
        }

        if (detail.isOwner) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    Modifier.fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Sharing", style = MaterialTheme.typography.titleMedium)

                    Row(
                        Modifier.fillMaxWidth().clickable { allowDownload = !allowDownload },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Allow downloads",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                if (allowDownload)
                                    "Viewers can save the original files"
                                else "Viewers can look but not save",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = allowDownload, onCheckedChange = { allowDownload = it })
                    }
                    // Said plainly, because it is the part people get wrong:
                    // the switch describes the *next* grant, not the ones
                    // already listed below.
                    Text(
                        "Applies to the next link or person you add.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Button(
                        onClick = { onCreateLink(allowDownload) },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Create a link and share it")
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = telegramId,
                            onValueChange = { entered ->
                                // Digits only, filtered on the way in rather
                                // than validated on submit: a Telegram id is
                                // numeric, and rejecting after the fact makes
                                // the user delete what they typed.
                                telegramId = entered.filter(Char::isDigit).take(20)
                            },
                            label = { Text("Telegram user id") },
                            singleLine = true,
                            keyboardOptions =
                                KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = {
                                onShareTelegram(telegramId, allowDownload)
                                telegramId = ""
                            },
                            enabled = !state.busy && telegramId.isNotEmpty(),
                            modifier = Modifier.width(96.dp),
                        ) {
                            Text("Share")
                        }
                    }

                    if (detail.shares.isEmpty()) {
                        Text(
                            "Not shared with anyone yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        detail.shares.forEach { share ->
                            ShareRow(
                                share = share,
                                busy = state.busy,
                                onShareExisting = onShareExisting,
                                onRevoke = onRevoke,
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { confirmingDelete = true },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    ) {
                        Text("Delete this album")
                    }
                }
            }
        }
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete this album?") },
            // Both halves matter and people assume the wrong one: the photos
            // survive, and every link dies.
            text = {
                Text(
                    "The photos stay in your v-drive. Every link and person you " +
                        "shared this album with loses access immediately."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        onDeleteAlbum()
                    }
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

@Composable
private fun ShareRow(
    share: DriveShare,
    busy: Boolean,
    onShareExisting: (String) -> Unit,
    onRevoke: (String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (share.isPublic) "Anyone with the link"
                else "Telegram ${share.telegramUserId}",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append(if (share.allowDownload) "View and download" else "View only")
                    if (share.isRevoked) append(" · revoked")
                    else if (share.lastViewedAt != null) append(" · opened")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // A revoked share keeps its row as a record but offers nothing to act
        // on: its link is already dead.
        if (!share.isRevoked) {
            if (share.token != null) {
                TextButton(onClick = { onShareExisting(share.token) }, enabled = !busy) {
                    Text("Send")
                }
            }
            TextButton(onClick = { onRevoke(share.id) }, enabled = !busy) { Text("Revoke") }
        }
    }
}
