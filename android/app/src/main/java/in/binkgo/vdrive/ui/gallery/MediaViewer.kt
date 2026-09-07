package `in`.binkgo.vdrive.ui.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import `in`.binkgo.vdrive.media.LocalMedia

/**
 * The single-item view: one large preview, and the one action that belongs to
 * it.
 *
 * Rendered above the tab shell rather than inside it, so it covers the bottom
 * tabs — this is a focused view of one photo, and tabs offering to navigate
 * elsewhere are chrome competing with the thing being looked at.
 */
@Composable
fun MediaViewer(
    media: LocalMedia,
    tile: TileState,
    onBackUp: () -> Unit,
    onPlay: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)

    Box(Modifier.fillMaxSize().background(Color(0xF5000000))) {
        AsyncImage(
            model =
                ImageRequest.Builder(LocalContext.current)
                    .data(media.uri)
                    // Larger than a tile but still not full resolution: this is
                    // a preview, and a 12-megapixel decode to fill a phone
                    // screen buys nothing the eye can see here.
                    .size(1280)
                    .crossfade(false)
                    .build(),
            contentDescription = media.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(top = 56.dp, bottom = 132.dp),
        )

        // A video's still frame is indistinguishable from a photo without this,
        // and the whole point of the tap target is that it is obviously a video.
        if (media.isVideo) {
            Box(
                Modifier.align(Alignment.Center)
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(Color(0x66000000)),
                contentAlignment = Alignment.Center,
            ) {
                IconButton(onClick = onPlay) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = "Play",
                        tint = Color.White,
                        modifier = Modifier.size(44.dp),
                    )
                }
            }
        }

        IconButton(
            onClick = onClose,
            modifier =
                Modifier.align(Alignment.TopStart)
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .padding(4.dp),
        ) {
            Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
        }

        Column(
            Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(media.name, color = Color.White, style = MaterialTheme.typography.bodyMedium)
            Text(
                formatSize(media.size) + if (media.isVideo) " · video" else "",
                color = Color(0xB3FFFFFF),
                style = MaterialTheme.typography.bodySmall,
            )

            when (tile) {
                TileState.BackedUp ->
                    Text(
                        "✓ Backed up",
                        color = Color(0xFF81C784),
                        style = MaterialTheme.typography.titleSmall,
                    )

                TileState.NotBackedUp -> Button(onClick = onBackUp) { Text("Back up") }

                is TileState.Uploading ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            progress = { tile.progress.coerceIn(0f, 1f) },
                            strokeWidth = 2.dp,
                            color = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Backing up ${(tile.progress * 100).toInt()}%",
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }

                is TileState.Failed ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "Backup failed: ${tile.code}",
                            color = Color(0xFFEF9A9A),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(onClick = onBackUp) { Text("Try again") }
                    }
            }
        }
    }
}

private fun formatSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1) "%.1f MB".format(mb) else "%d KB".format(bytes / 1024)
}
