package `in`.binkgo.atria.ui.drive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import `in`.binkgo.atria.drive.RemoteMedia
import `in`.binkgo.atria.ui.dayLabel
import `in`.binkgo.atria.ui.groupByDay
import `in`.binkgo.atria.ui.theme.AtriaBrand

/**
 * The photos that are in the Atria, as opposed to the ones on the phone.
 *
 * Until this screen existed the only way to see a backed-up photo on a phone
 * was to find the original still sitting in the device gallery — which is no
 * answer at all once the point of backing up is to free the device.
 *
 * Tiles are square regardless of the stored preview's aspect ratio, matching
 * the camera-roll grid: a mixed-ratio mosaic reads as a different app on the
 * next tab along.
 *
 * The header lives in [DriveTab] rather than here, because the tab's two halves
 * share it and a grid should not own the control that switches away from it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun RemoteGalleryScreen(
    state: RemoteGalleryState,
    onLoadMore: () -> Unit,
    onOpen: (RemoteMedia) -> Unit,
    /** Long-pressing a tile starts a selection with that tile already ticked. */
    onLongOpen: (RemoteMedia) -> Unit,
    /** Re-reads the grid from the top. Wired to the pull gesture. */
    onRefresh: () -> Unit,
    onClearSelection: () -> Unit,
    padding: PaddingValues,
) {
    BackHandler(enabled = state.selecting, onBack = onClearSelection)

    val grid = rememberLazyGridState()

    // Paging is driven from the scroll position rather than from the last
    // item's composition: an item that scrolls past while a page is in flight
    // would otherwise never ask again, and the grid would simply stop.
    val nearEnd by remember {
        derivedStateOf {
            val last =
                grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            last >= grid.layoutInfo.totalItemsCount - 12
        }
    }
    LaunchedEffect(grid) { snapshotFlow { nearEnd }.collect { if (it) onLoadMore() } }

    // The same grouping the camera roll uses, so the two grids one tap apart
    // read as one app. Items with an unparseable stamp fall into their own
    // section rather than being dropped.
    val sections =
        remember(state.items) {
            groupByDay(state.items, millisOf = { it.createdAtMillis ?: 0L }) { millis ->
                if (millis == 0L) "Undated" else dayLabel(millis)
            }
        }

    if (!state.loadedOnce && state.loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        return
    }

    if (state.failed && state.items.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Your photos are safe — this device just could not reach the server. " +
                    "Check the connection and try again.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onLoadMore) { Text("Try again") }
        }
        return
    }

    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
    LazyVerticalGrid(
        state = grid,
        columns = GridCells.Adaptive(minSize = 108.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        contentPadding = PaddingValues(bottom = 14.dp + padding.calculateBottomPadding()),
        modifier = Modifier.fillMaxSize(),
    ) {
        sections.forEach { (day, items) ->
            item(key = "header-$day", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    day,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier =
                        Modifier.padding(start = 18.dp, end = 14.dp, top = 22.dp, bottom = 8.dp),
                )
            }

            items(items, key = { it.id }) { item ->
                RemoteTile(
                    url = state.previewUrl(item),
                    item = item,
                    selected = state.selected?.contains(item.id),
                    onOpen = { onOpen(item) },
                    onLongOpen = { onLongOpen(item) },
                )
            }
        }

        if (state.isEmpty) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    "Photos you back up show up here, and stay here even after you " +
                        "delete them from this phone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                )
            }
        }

        if (state.loading && state.items.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    Modifier.fillMaxWidth().padding(vertical = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
    }
}

/** [selected] is null when the grid is not in selection mode at all. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteTile(
    url: String,
    item: RemoteMedia,
    selected: Boolean?,
    onOpen: () -> Unit,
    onLongOpen: () -> Unit,
) {
    Box(
        Modifier.aspectRatio(1f)
            .clip(MaterialTheme.shapes.extraSmall)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .combinedClickable(onClick = onOpen, onLongClick = onLongOpen)
    ) {
        AsyncImage(
            model =
                ImageRequest.Builder(LocalContext.current)
                    .data(url)
                    // A grid tile never needs more than this, and asking for
                    // the full preview would spend bandwidth on pixels the
                    // screen cannot show.
                    .size(384)
                    .scale(Scale.FILL)
                    .crossfade(false)
                    .build(),
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        // A file with no preview is still listed, so the tile has to say what
        // it is rather than sit blank.
        if (item.width == null) {
            Text(
                item.name,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center).padding(6.dp),
            )
        }

        if (item.isVideo && selected == null) {
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .background(Color(0x99000000), MaterialTheme.shapes.extraSmall)
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) {
                Text(
                    "video",
                    style = MaterialTheme.typography.labelSmall,
                    color = AtriaBrand.OnPhoto,
                )
            }
        }

        if (selected != null) {
            // A scrim over unpicked tiles rather than a highlight on picked
            // ones: with most of a screen selected, highlighting every tile
            // would light up the whole grid and say nothing.
            if (!selected) {
                Box(Modifier.fillMaxSize().background(Color(0x33000000)))
            }

            Box(
                Modifier.align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary else Color(0x66000000)
                    )
                    .border(1.5.dp, AtriaBrand.OnPhoto, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Text(
                        "✓",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }
        }
    }
}
