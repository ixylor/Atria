package `in`.binkgo.vdrive.ui.gallery

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import `in`.binkgo.vdrive.media.LocalMedia

/** How close to the end of the grid triggers the next page. */
private const val PREFETCH_ROWS = 12

@Composable
fun GalleryScreen(
    state: GalleryState,
    onGrantPermission: () -> Unit,
    onLoadMore: () -> Unit,
    onBackUp: (LocalMedia) -> Unit,
    onBackUpAll: () -> Unit,
) {
    if (!state.permissionGranted) {
        PermissionWall(asked = state.permissionAsked, onGrantPermission = onGrantPermission)
        return
    }

    val grid = rememberLazyGridState()

    // Paging is driven by how far the user has scrolled rather than by the last
    // item composing, so the next page starts loading before the spinner would
    // ever be visible.
    val shouldLoadMore = remember {
        derivedStateOf {
            val total = grid.layoutInfo.totalItemsCount
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && last >= total - PREFETCH_ROWS
        }
    }
    LaunchedEffect(grid) {
        snapshotFlow { shouldLoadMore.value }.collect { if (it) onLoadMore() }
    }

    val sections = remember(state.media) { groupByDay(state.media) }
    val pending = remember(state.media, state.index, state.tiles) {
        state.media.count { state.stateOf(it) is TileState.NotBackedUp }
    }

    Column(Modifier.fillMaxSize()) {
        Header(
            loaded = state.media.size,
            pending = pending,
            queued = state.queued,
            indexReady = state.index != null,
            onBackUpAll = onBackUpAll,
        )

        LazyVerticalGrid(
            state = grid,
            columns = GridCells.Adaptive(minSize = 108.dp),
            // Photos-style: tight, near-edge-to-edge tiles. The image is the
            // content, so chrome between tiles is chrome over content.
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            sections.forEach { (day, items) ->
                item(key = "header-$day", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = day,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 6.dp, top = 14.dp, bottom = 6.dp),
                    )
                }

                items(items.size, key = { items[it].id }) { position ->
                    val media = items[position]
                    MediaTile(
                        media = media,
                        tile = state.stateOf(media),
                        onBackUp = { onBackUp(media) },
                    )
                }
            }

            if (state.loading || state.hasMore) {
                item(key = "footer", span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(
    loaded: Int,
    pending: Int,
    queued: Int,
    indexReady: Boolean,
    onBackUpAll: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text("Your photos", style = MaterialTheme.typography.headlineSmall)
        Text(
            text =
                when {
                    !indexReady -> "$loaded on this device · checking what's backed up…"
                    queued > 0 -> "$queued waiting to back up"
                    pending == 0 -> "$loaded on this device · all backed up"
                    else -> "$loaded on this device · $pending not backed up"
                },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Only offered once we actually know what is missing — before the
        // manifest lands, everything looks un-backed-up and this button would
        // re-upload the whole library.
        if (indexReady && pending > 0) {
            Button(onClick = onBackUpAll, modifier = Modifier.padding(top = 10.dp)) {
                Text("Back up $pending")
            }
        }
    }
}

@Composable
private fun MediaTile(media: LocalMedia, tile: TileState, onBackUp: () -> Unit) {
    Box(
        Modifier.aspectRatio(1f)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        AsyncImage(
            model =
                ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                    .data(media.uri)
                    // Decode at tile size, not at the photo's real resolution.
                    // Without this a screenful of 12-megapixel images is
                    // hundreds of megabytes of bitmap.
                    .size(256)
                    .scale(Scale.FILL)
                    .crossfade(false)
                    .build(),
            contentDescription = media.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        if (media.isVideo) {
            Text(
                "▶",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            )
        }

        Badge(tile = tile, onBackUp = onBackUp)
    }
}

/**
 * The per-tile backup affordance, which doubles as the status indicator — the
 * same corner answers "is this safe?" and "make this safe".
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.Badge(
    tile: TileState,
    onBackUp: () -> Unit,
) {
    val corner = Modifier.align(Alignment.BottomEnd).padding(4.dp)

    when (tile) {
        TileState.BackedUp ->
            Box(
                corner.size(20.dp).clip(CircleShape).background(Color(0xCC1B5E20)),
                contentAlignment = Alignment.Center,
            ) {
                Text("✓", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }

        TileState.NotBackedUp ->
            Box(
                corner
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(0x99000000))
                    .clickable(onClick = onBackUp),
                contentAlignment = Alignment.Center,
            ) {
                Text("↑", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }

        is TileState.Uploading ->
            CircularProgressIndicator(
                progress = { tile.progress.coerceIn(0f, 1f) },
                strokeWidth = 2.dp,
                color = Color.White,
                modifier = corner.size(20.dp),
            )

        is TileState.Failed ->
            Box(
                corner
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(0xCCB71C1C))
                    .clickable(onClick = onBackUp),
                contentAlignment = Alignment.Center,
            ) {
                Text("!", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
    }
}

@Composable
private fun PermissionWall(asked: Boolean, onGrantPermission: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("See your photos", style = MaterialTheme.typography.headlineSmall)
        Text(
            "v-drive needs access to your photos and videos to show them and back them up.",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (asked) {
            Text(
                "Access was denied. You can grant it in Android settings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Button(onClick = onGrantPermission) { Text("Allow access") }
    }
}

/**
 * Groups items into Photos-style day sections.
 *
 * The list arrives newest-first from MediaStore, so grouping preserves that
 * order without a sort. `LinkedHashMap` is load-bearing here — a plain map would
 * lose it and scatter the sections.
 */
private fun groupByDay(media: List<LocalMedia>): Map<String, List<LocalMedia>> {
    val sections = LinkedHashMap<String, MutableList<LocalMedia>>()
    for (item in media) {
        val millis = item.dateModified * 1_000
        val label =
            DateUtils.getRelativeTimeSpanString(
                    millis,
                    System.currentTimeMillis(),
                    DateUtils.DAY_IN_MILLIS,
                    DateUtils.FORMAT_ABBREV_RELATIVE,
                )
                .toString()
        sections.getOrPut(label) { mutableListOf() }.add(item)
    }
    return sections
}
