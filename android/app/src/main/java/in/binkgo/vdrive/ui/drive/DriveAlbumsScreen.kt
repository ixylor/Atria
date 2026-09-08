package `in`.binkgo.vdrive.ui.drive

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import `in`.binkgo.vdrive.drive.DriveAlbum
import `in`.binkgo.vdrive.ui.theme.VDriveBrand

/**
 * Albums that live in the v-drive.
 *
 * Distinct from the Albums tab, which lists folders on the phone. These are
 * groupings the user made on the server and can share; those are directories
 * the camera happens to write to. Same word, genuinely different things, so
 * they stay on different tabs rather than being merged into a list where half
 * the rows can be shared and half cannot.
 */
@Composable
fun DriveAlbumsScreen(
    state: DriveAlbumsState,
    onOpen: (DriveAlbum) -> Unit,
    onRetry: () -> Unit,
    padding: PaddingValues,
) {
    if (!state.loadedOnce && state.loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        return
    }

    if (state.failed && state.mine.isEmpty() && state.shared.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Could not reach your drive. Your albums are still there.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRetry) { Text("Try again") }
        }
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 156.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding =
            PaddingValues(
                start = 14.dp,
                end = 14.dp,
                top = 2.dp,
                bottom = 14.dp + padding.calculateBottomPadding(),
            ),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(state.mine, key = { it.id }) { album ->
            AlbumCover(album, state.coverUrl(album), onOpen = { onOpen(album) })
        }

        if (state.isEmpty) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    "Pick some photos on the Photos tab above and make your first album. " +
                        "You can then share it with a link or with someone on Telegram.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 24.dp),
                )
            }
        }

        // Only drawn when there is something in it. An empty "Shared with you"
        // heading suggests a feature the user has not been given rather than a
        // section with no contents.
        if (state.shared.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    "Shared with you",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
                )
            }
            items(state.shared, key = { "shared-${it.id}" }) { album ->
                AlbumCover(album, state.coverUrl(album), onOpen = { onOpen(album) })
            }
        }
    }
}

@Composable
private fun AlbumCover(album: DriveAlbum, coverUrl: String?, onOpen: () -> Unit) {
    Box(
        Modifier.aspectRatio(1f)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onOpen)
    ) {
        if (coverUrl != null) {
            AsyncImage(
                model =
                    ImageRequest.Builder(LocalContext.current)
                        .data(coverUrl)
                        .size(384)
                        .scale(Scale.FILL)
                        .crossfade(false)
                        .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )

            // A gradient only where the text is. A flat scrim over the whole
            // tile would dull every cover to make two lines legible.
            Box(
                Modifier.fillMaxSize()
                    .background(
                        Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color(0xD1000000))
                    )
            )
        }

        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                album.name,
                // An empty album has no cover, so its label sits on the plain
                // surface and has to use the surface's own colour.
                color = if (coverUrl != null) VDriveBrand.OnPhoto else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (album.itemCount == 1) "1 photo" else "${album.itemCount} photos",
                color =
                    if (coverUrl != null) VDriveBrand.OnPhotoMuted
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
