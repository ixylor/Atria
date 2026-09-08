package `in`.binkgo.vdrive.ui.albums

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import `in`.binkgo.vdrive.media.Album
import `in`.binkgo.vdrive.ui.theme.VDriveBrand

/**
 * The device's folders as covers.
 *
 * Labels sit *on* the cover rather than under it. A caption below each tile
 * would double the row height to repeat what the picture already says, and the
 * point of this screen is recognising a folder at a glance.
 */
@Composable
fun AlbumsScreen(
    albums: List<Album>,
    loading: Boolean,
    onOpen: (Album) -> Unit,
    padding: PaddingValues,
) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.windowInsetsPadding(WindowInsets.systemBars)) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Albums", style = MaterialTheme.typography.headlineMedium)
                Text(
                    when {
                        loading && albums.isEmpty() -> "Reading your folders…"
                        albums.isEmpty() -> "No folders with photos or videos yet"
                        albums.size == 1 -> "1 folder on this device"
                        else -> "${albums.size} folders on this device"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (loading && albums.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            }
            return@Column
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
            items(albums, key = { it.id }) { album -> AlbumCard(album, onOpen = { onOpen(album) }) }

            if (albums.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "Every folder holding a photo or a video turns up here — the camera, " +
                            "screenshots, whatever else writes to storage.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 24.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AlbumCard(album: Album, onOpen: () -> Unit) {
    Box(
        Modifier.aspectRatio(1f)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onOpen)
    ) {
        AsyncImage(
            model =
                ImageRequest.Builder(LocalContext.current)
                    .data(album.coverUri)
                    .size(384)
                    .scale(Scale.FILL)
                    .crossfade(false)
                    .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        // A gradient only where the text is. A flat scrim over the whole tile
        // would dull every cover to make two lines legible.
        Box(
            Modifier.fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.5f to Color.Transparent,
                        1f to Color(0xD1000000),
                    )
                )
        )

        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                album.name,
                color = VDriveBrand.OnPhoto,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (album.count == 1) "1 item" else "${album.count} items",
                color = VDriveBrand.OnPhotoMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
