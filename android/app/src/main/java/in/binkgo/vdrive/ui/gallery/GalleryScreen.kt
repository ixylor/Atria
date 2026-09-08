package `in`.binkgo.vdrive.ui.gallery

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import `in`.binkgo.vdrive.media.LocalMedia
import `in`.binkgo.vdrive.ui.theme.VDriveBrand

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
    /** Drops the album filter and returns the grid to the whole roll. */
    onClearAlbum: () -> Unit,
    /** Insets from the tab shell, so the last grid row clears the bottom bar. */
    padding: PaddingValues,
) {
    if (!state.permissionGranted) {
        PermissionWall(asked = state.permissionAsked, onGrantPermission = onGrantPermission)
        return
    }

    // Back drops the selection before it leaves the app — without this, one
    // stray back press out of a 200-item selection loses all of it. The viewer
    // owns its own back handling, and being rendered above this one it wins
    // while it is open.
    BackHandler(enabled = state.selectionMode, onBack = onClearSelection)

    // Not rememberLazyGridState, because the grid is re-paged from empty on
    // every launch and there is no saved offset worth restoring against a list
    // that does not exist yet. Starting at the top is what Photos does.
    //
    // This is NOT what caused the old jump past the first hundred photos. That
    // was the loading footer being the only item in an empty grid — see the
    // footer below. The previous version of this comment blamed saved-state
    // restoration, which sent the first investigation down the wrong path.
    val grid = remember { LazyGridState() }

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
                    title = state.albumFilter?.name ?: "Your photos",
                    loaded = state.media.size,
                    pending = pending,
                    queued = state.queued,
                    indexReady = state.index != null,
                    partialAccess = state.partialAccess,
                    // Only offered while filtered. A permanent "all photos"
                    // control on the unfiltered grid would do nothing.
                    onClearAlbum = if (state.albumFilter != null) onClearAlbum else null,
                )
            }
        }

        // The first-load spinner is drawn over the grid rather than inside it,
        // which is what lets the grid hold no items at all while empty — see
        // the footer comment below for why an item in an empty grid is harmful.
        Box(Modifier.weight(1f)) {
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

            // Only once there is content above it. While the grid is empty this
            // footer is the ONLY item — index 0, visible, key "footer" — and a
            // lazy layout anchors its scroll position to the key of the first
            // visible item. Inserting the first page in front of the footer
            // therefore kept the footer on screen by scrolling to the bottom of
            // everything just loaded, which is the jump past ~100 photos on
            // launch. Switching tabs never showed it because by then the list
            // was already populated and the anchor was a real item at index 0.
            if (state.media.isNotEmpty() && (state.loading || state.hasMore)) {
                item(key = "footer", span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }

            if (state.media.isEmpty()) {
                Box(
                    Modifier.fillMaxSize().padding(horizontal = 40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.loading || state.hasMore) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    } else {
                        Text(
                            "Nothing here yet. Photos and videos on this device show up as soon " +
                                "as you take them.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Title, and one sentence about the backup.
 *
 * One sentence, not a list of counts: the question this line answers is "are my
 * photos safe", and answering it with two numbers and a separator makes the
 * reader do the subtraction themselves. The tick is the only place Signal
 * appears on this screen, which is what makes it worth looking at.
 */
@Composable
private fun Header(
    title: String,
    loaded: Int,
    pending: Int,
    queued: Int,
    indexReady: Boolean,
    partialAccess: Boolean,
    onClearAlbum: (() -> Unit)?,
) {
    val allSafe = indexReady && queued == 0 && pending == 0 && loaded > 0

    Column(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (onClearAlbum != null) {
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onClearAlbum) { Text("Show all photos") }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (allSafe) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text =
                    when {
                        !indexReady -> "Checking what's already backed up…"
                        queued > 0 -> "$queued still to back up"
                        allSafe -> "All $loaded backed up"
                        pending > 0 -> "$pending of $loaded not backed up yet"
                        else -> "$loaded on this device"
                    },
                style = MaterialTheme.typography.bodyMedium,
                color =
                    if (allSafe) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (partialAccess) {
            // The gallery being short is the user's own choice here, not a bug,
            // and saying so prevents it reading as one.
            Text(
                "You picked which items v-drive can see. Grant full access in Android settings " +
                    "to show the rest.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier =
                    Modifier.padding(top = 2.dp, end = 8.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

/**
 * Replaces the header while items are picked, so the action sits where the
 * count is.
 *
 * It is given its own container colour on purpose: selection is a mode, and a
 * mode the user cannot see they are in is how a long-press turns into a
 * mystery.
 */
@Composable
private fun SelectionBar(count: Int, onClear: () -> Unit, onBackUp: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(start = 6.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onClear) { Text("Cancel") }
        Spacer(Modifier.width(4.dp))
        Text(
            if (count == 1) "1 selected" else "$count selected",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        Button(onClick = onBackUp, shape = MaterialTheme.shapes.small) { Text("Back up") }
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
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 22.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        // Hidden once a day is fully backed up: offering "select all" for work
        // that is already done is an action with no effect.
        if (selectable) {
            SelectCircle(
                selected = allSelected,
                onSurface = true,
                modifier = Modifier.size(22.dp).clickable(onClick = onToggleDay),
            )
        }
    }
}

/**
 * The pick control, in two settings.
 *
 * Over a photograph it has to carry its own contrast, because it can land on a
 * white sky. On the day header it is sitting on a known surface and a hairline
 * outline is enough — the heavier treatment there would look like a button.
 */
@Composable
private fun SelectCircle(
    selected: Boolean,
    onSurface: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val fill =
        when {
            selected -> MaterialTheme.colorScheme.primary
            onSurface -> Color.Transparent
            else -> Color(0x4D000000)
        }
    val edge =
        when {
            selected -> Color.Transparent
            onSurface -> MaterialTheme.colorScheme.outline
            else -> Color(0x99FFFFFF)
        }

    Box(
        modifier.clip(CircleShape).background(fill).border(1.5.dp, edge, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(14.dp),
            )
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
    // The picked tile pulls back from its neighbours rather than being painted
    // over. A colour wash across a photograph hides the thing being picked;
    // shrinking it leaves the photo readable and still makes the choice obvious.
    val inset by animateFloatAsState(if (selected) 0.86f else 1f, label = "tile-inset")

    Box(
        Modifier.aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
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
            modifier =
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        scaleX = inset
                        scaleY = inset
                    }
                    .clip(RoundedCornerShape(if (selected) 8.dp else 2.dp)),
        )

        if (media.isVideo) {
            Box(
                Modifier.align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(VDriveBrand.PhotoScrim),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = "Video",
                    tint = VDriveBrand.OnPhoto,
                    modifier = Modifier.size(13.dp),
                )
            }
        }

        if (selectionMode) {
            SelectCircle(
                selected = selected,
                modifier = Modifier.align(Alignment.TopStart).padding(5.dp).size(20.dp),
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
    val corner = Modifier.align(Alignment.BottomEnd).padding(5.dp)

    when (tile) {
        TileState.BackedUp ->
            Box(
                corner.size(18.dp).clip(CircleShape).background(VDriveBrand.SignalOnPhoto),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "Backed up",
                    tint = VDriveBrand.OnPhoto,
                    modifier = Modifier.size(12.dp),
                )
            }

        // Deliberately nothing. Most tiles are in this state, and a badge on
        // every one of them is noise over the photos.
        TileState.NotBackedUp -> Unit

        is TileState.Uploading ->
            Box(
                corner.size(18.dp).clip(CircleShape).background(VDriveBrand.PhotoScrim),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    progress = { tile.progress.coerceIn(0f, 1f) },
                    strokeWidth = 2.dp,
                    color = VDriveBrand.OnPhoto,
                    trackColor = Color(0x40FFFFFF),
                    modifier = Modifier.size(13.dp),
                )
            }

        is TileState.Failed ->
            Box(
                corner.size(18.dp).clip(CircleShape).background(VDriveBrand.DangerOnPhoto),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = "Backup failed",
                    tint = VDriveBrand.OnPhoto,
                    modifier = Modifier.size(11.dp),
                )
            }
    }
}

@Composable
private fun PermissionWall(asked: Boolean, onGrantPermission: () -> Unit) {
    Column(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 28.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
    ) {
        Text("Let v-drive see your photos", style = MaterialTheme.typography.headlineMedium)
        Text(
            "v-drive reads your camera roll to show it here and to back it up. Nothing leaves " +
                "the device until you ask it to.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (asked) {
            Text(
                "Access is currently denied. You can turn it on in Android settings.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Button(
            onClick = onGrantPermission,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Text("Allow access", style = MaterialTheme.typography.labelLarge)
        }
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
