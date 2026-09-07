package `in`.binkgo.vdrive.ui.gallery

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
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
    onToggleSelection: (LocalMedia) -> Unit,
    onToggleDay: (List<LocalMedia>) -> Unit,
    onClearSelection: () -> Unit,
    onBackUpSelected: () -> Unit,
    onOpen: (LocalMedia) -> Unit,
    onCloseViewer: () -> Unit,
    /** Insets from the tab shell, so the last grid row clears the bottom bar. */
    padding: PaddingValues,
) {
    if (!state.permissionGranted) {
        PermissionWall(asked = state.permissionAsked, onGrantPermission = onGrantPermission)
        return
    }

    // Back should leave the viewer, then leave selection, before it leaves the
    // app. Without this, one back press out of a 200-item selection loses it.
    BackHandler(enabled = state.viewing != null || state.selectionMode) {
        when {
            state.viewing != null -> onCloseViewer()
            else -> onClearSelection()
        }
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
    val pending =
        remember(state.media, state.index, state.tiles) {
            state.media.count { state.stateOf(it) is TileState.NotBackedUp }
        }

    Column(Modifier.fillMaxSize()) {
        // systemBars, not nothing: the activity is edge-to-edge, so without
        // this the header sits under the status bar and the clock overlaps it.
        Box(Modifier.windowInsetsPadding(WindowInsets.systemBars)) {
            if (state.selectionMode) {
                SelectionBar(
                    count = state.selected.size,
                    onClear = onClearSelection,
                    onBackUp = onBackUpSelected,
                )
            } else {
                Header(
                    loaded = state.media.size,
                    pending = pending,
                    queued = state.queued,
                    indexReady = state.index != null,
                    partialAccess = state.partialAccess,
                )
            }
        }

        LazyVerticalGrid(
            state = grid,
            columns = GridCells.Adaptive(minSize = 108.dp),
            // Photos-style: tight, near-edge-to-edge tiles. The image is the
            // content, so chrome between tiles is chrome over content.
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            contentPadding =
                PaddingValues(
                    start = 2.dp,
                    end = 2.dp,
                    top = 2.dp,
                    // The tab bar's own height, so the final row is reachable
                    // rather than sitting permanently underneath it.
                    bottom = 2.dp + padding.calculateBottomPadding(),
                ),
            modifier = Modifier.fillMaxSize(),
        ) {
            sections.forEach { (day, items) ->
                item(key = "header-$day", span = { GridItemSpan(maxLineSpan) }) {
                    DayHeader(
                        label = day,
                        selectable = items.any { state.stateOf(it) !is TileState.BackedUp },
                        allSelected =
                            items
                                .filter { state.stateOf(it) !is TileState.BackedUp }
                                .let { eligible ->
                                    eligible.isNotEmpty() &&
                                        eligible.all { it.id in state.selected }
                                },
                        onToggleDay = { onToggleDay(items) },
                    )
                }

                items(items.size, key = { items[it].id }) { position ->
                    val media = items[position]
                    MediaTile(
                        media = media,
                        tile = state.stateOf(media),
                        selected = media.id in state.selected,
                        selectionMode = state.selectionMode,
                        onTap = {
                            if (state.selectionMode) onToggleSelection(media) else onOpen(media)
                        },
                        onLongPress = { onToggleSelection(media) },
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

    state.viewing?.let { media ->
        MediaViewer(
            media = media,
            tile = state.stateOf(media),
            onBackUp = { onBackUp(media) },
            onClose = onCloseViewer,
        )
    }
}

@Composable
private fun Header(
    loaded: Int,
    pending: Int,
    queued: Int,
    indexReady: Boolean,
    partialAccess: Boolean,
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
        if (partialAccess) {
            // The gallery being short is the user's own choice here, not a bug,
            // and saying so prevents it reading as one.
            Text(
                "Showing only the items you picked. Grant full access in settings to see everything.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Replaces the header while items are picked, so the action sits where the count is. */
@Composable
private fun SelectionBar(count: Int, onClear: () -> Unit, onBackUp: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onClear) { Text("Cancel") }
        Spacer(Modifier.width(8.dp))
        Text(
            "$count selected",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        Button(onClick = onBackUp) { Text("Back up") }
    }
}

@Composable
private fun DayHeader(
    label: String,
    selectable: Boolean,
    allSelected: Boolean,
    onToggleDay: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 6.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        // Hidden once a day is fully backed up: offering "select all" for work
        // that is already done is an action with no effect.
        if (selectable) {
            SelectCircle(
                selected = allSelected,
                modifier = Modifier.size(22.dp).clickable(onClick = onToggleDay),
            )
        }
    }
}

@Composable
private fun SelectCircle(selected: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color(0x33000000))
            .border(1.dp, Color(0x66FFFFFF), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Text("✓", color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaTile(
    media: LocalMedia,
    tile: TileState,
    selected: Boolean,
    selectionMode: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    Box(
        Modifier.aspectRatio(1f)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .combinedClickable(onClick = onTap, onLongClick = onLongPress)
    ) {
        AsyncImage(
            model =
                ImageRequest.Builder(LocalContext.current)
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

        if (selected) {
            Box(Modifier.fillMaxSize().background(Color(0x552196F3)))
        }

        if (media.isVideo) {
            Text(
                "▶",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            )
        }

        if (selectionMode) {
            SelectCircle(
                selected = selected,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).size(20.dp),
            )
        }

        StatusBadge(tile = tile)
    }
}

/**
 * Status only — no tap target.
 *
 * The tile used to carry an upload button, which put an action on every one of
 * a few hundred tiles for a job the user does in batches. Backing up is now
 * reached by opening an item or by selecting a day, so this corner only reports.
 */
@Composable
private fun BoxScope.StatusBadge(tile: TileState) {
    val corner = Modifier.align(Alignment.BottomEnd).padding(4.dp)

    when (tile) {
        TileState.BackedUp ->
            Box(
                corner.size(18.dp).clip(CircleShape).background(Color(0xCC1B5E20)),
                contentAlignment = Alignment.Center,
            ) {
                Text("✓", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }

        // Deliberately nothing. Most tiles are in this state, and a badge on
        // every one of them is noise over the photos.
        TileState.NotBackedUp -> Unit

        is TileState.Uploading ->
            CircularProgressIndicator(
                progress = { tile.progress.coerceIn(0f, 1f) },
                strokeWidth = 2.dp,
                color = Color.White,
                modifier = corner.size(18.dp),
            )

        is TileState.Failed ->
            Box(
                corner.size(18.dp).clip(CircleShape).background(Color(0xCCB71C1C)),
                contentAlignment = Alignment.Center,
            ) {
                Text("!", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
    }
}

/** The single-item view: a big preview, and the one action that belongs to it. */
@Composable
private fun MediaViewer(
    media: LocalMedia,
    tile: TileState,
    onBackUp: () -> Unit,
    onClose: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Color(0xF2000000))) {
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
            modifier = Modifier.fillMaxSize().padding(bottom = 120.dp),
        )

        TextButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.systemBars),
        ) {
            Text("Close", color = Color.White)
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
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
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

@Composable
private fun PermissionWall(asked: Boolean, onGrantPermission: () -> Unit) {
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars).padding(32.dp),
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

private fun formatSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1) "%.1f MB".format(mb) else "%d KB".format(bytes / 1024)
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
