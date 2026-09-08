package `in`.binkgo.vdrive.ui.gallery

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import `in`.binkgo.vdrive.R
import `in`.binkgo.vdrive.media.LocalMedia
import `in`.binkgo.vdrive.ui.theme.VDriveBrand
import kotlin.math.abs

/** How far from the end of the loaded list a swipe should fetch the next page. */
private const val PREFETCH_ITEMS = 6

/** Double-tap zoom target. Enough to read a face; not so far it loses context. */
private const val DOUBLE_TAP_SCALE = 2.5f

private const val MAX_SCALE = 6f

/**
 * The full-screen view of one item, swipeable across the whole roll.
 *
 * Three rules shape it, and they all point the same way — the photo is the
 * content and everything else is in its way:
 *
 * - Chrome hides on a tap and is gone by default once the user starts looking.
 * - The only action on screen is the one that belongs to this photo (back it
 *   up); everything descriptive lives behind the overflow, because a filename
 *   and a byte count are things you occasionally check, not things you read.
 * - Zoom is expected. A photo viewer that cannot magnify is a slideshow.
 */
@Composable
fun MediaViewer(
    media: List<LocalMedia>,
    initialIndex: Int,
    tileOf: (LocalMedia) -> TileState,
    onBackUp: (LocalMedia) -> Unit,
    onCancelBackup: (LocalMedia) -> Unit,
    onPlay: (LocalMedia) -> Unit,
    onLoadMore: () -> Unit,
    onClose: () -> Unit,
) {
    if (media.isEmpty()) return

    BackHandler(onBack = onClose)

    val pager =
        rememberPagerState(
            initialPage = initialIndex.coerceIn(0, media.lastIndex),
            pageCount = { media.size },
        )

    var chromeVisible by remember { mutableStateOf(true) }
    // Tracked here rather than inside the page so the pager can be locked while
    // a photo is magnified — otherwise panning a zoomed image flicks to the
    // next one, which is the single most irritating thing a viewer can do.
    var zoomed by remember { mutableStateOf(false) }
    var infoFor by remember { mutableStateOf<LocalMedia?>(null) }

    // Swiping is a way to move through the roll, so it has to be able to reach
    // the parts of it that have not been paged in yet.
    LaunchedEffect(pager.currentPage, media.size) {
        if (pager.currentPage >= media.size - PREFETCH_ITEMS) onLoadMore()
    }

    // A new photo starts unmagnified; carrying the previous one's zoom over
    // would land the user somewhere arbitrary in an image they have not seen.
    LaunchedEffect(pager.currentPage) { zoomed = false }

    val current = media.getOrNull(pager.currentPage) ?: media.first()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            state = pager,
            userScrollEnabled = !zoomed,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            ZoomablePage(
                media = media[page],
                onToggleChrome = { chromeVisible = !chromeVisible },
                onZoomedChange = { if (page == pager.currentPage) zoomed = it },
            )
        }

        // A video's still frame is indistinguishable from a photo without this,
        // and the whole point of the tap target is that it is obviously a video.
        if (current.isVideo && !zoomed) {
            Box(
                Modifier.align(Alignment.Center)
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(VDriveBrand.PhotoScrim),
                contentAlignment = Alignment.Center,
            ) {
                IconButton(onClick = { onPlay(current) }) {
                    Icon(
                        Icons.Filled.PlayArrow,
                        contentDescription = "Play video",
                        tint = VDriveBrand.OnPhoto,
                        modifier = Modifier.size(44.dp),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            TopChrome(
                media = current,
                tile = tileOf(current),
                position = pager.currentPage + 1,
                total = media.size,
                onBackUp = { onBackUp(current) },
                onCancelBackup = { onCancelBackup(current) },
                onShowInfo = { infoFor = current },
                onClose = onClose,
            )
        }
    }

    infoFor?.let { InfoSheet(media = it, onDismiss = { infoFor = null }) }
}

/**
 * Back on the left, the photo's own action on the right.
 *
 * The action is a floating button rather than a caption because it is the one
 * thing here the user can do. What used to sit at the bottom — filename, size,
 * "backed up" — was three lines of text under every photo to answer a question
 * nobody was asking; it now lives behind the overflow.
 */
@Composable
private fun TopChrome(
    media: LocalMedia,
    tile: TileState,
    position: Int,
    total: Int,
    onBackUp: () -> Unit,
    onCancelBackup: () -> Unit,
    onShowInfo: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            // A gradient, not a bar: it keeps white controls legible over a
            // bright photo and fades to nothing, so there is no edge for the
            // eye to read as the top of the picture.
            .background(
                Brush.verticalGradient(
                    0f to Color(0xB3000000),
                    1f to Color.Transparent,
                )
            )
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Close",
                tint = VDriveBrand.OnPhoto,
            )
        }

        Text(
            "$position of $total",
            color = VDriveBrand.OnPhotoMuted,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )

        BackupAction(tile = tile, onBackUp = onBackUp)
        Spacer(Modifier.width(4.dp))
        OverflowMenu(
            media = media,
            tile = tile,
            onShowInfo = onShowInfo,
            onBackUp = onBackUp,
            onCancelBackup = onCancelBackup,
        )
    }
}

/**
 * One button, four states.
 *
 * Backed up is shown as a static tick rather than a pressable button: offering
 * an action that would do nothing is worse than offering none.
 */
@Composable
private fun BackupAction(tile: TileState, onBackUp: () -> Unit) {
    when (tile) {
        TileState.BackedUp ->
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(VDriveBrand.SignalOnPhoto),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "Backed up",
                    tint = VDriveBrand.OnPhoto,
                    modifier = Modifier.size(22.dp),
                )
            }

        TileState.NotBackedUp ->
            SmallFloatingActionButton(
                onClick = onBackUp,
                containerColor = VDriveBrand.OnPhoto,
                shape = CircleShape,
                elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_backup),
                    contentDescription = "Back up",
                    tint = VDriveBrand.Ink,
                )
            }

        is TileState.Uploading ->
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(VDriveBrand.PhotoScrim),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    progress = { tile.progress.coerceIn(0f, 1f) },
                    strokeWidth = 2.dp,
                    color = VDriveBrand.OnPhoto,
                    trackColor = Color(0x40FFFFFF),
                    modifier = Modifier.size(24.dp),
                )
            }

        is TileState.Failed ->
            SmallFloatingActionButton(
                onClick = onBackUp,
                containerColor = VDriveBrand.DangerOnPhoto,
                shape = CircleShape,
                elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp),
            ) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = "Try again",
                    tint = VDriveBrand.OnPhoto,
                )
            }
    }
}

@Composable
private fun OverflowMenu(
    media: LocalMedia,
    tile: TileState,
    onShowInfo: () -> Unit,
    onBackUp: () -> Unit,
    onCancelBackup: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                Icons.Filled.MoreVert,
                contentDescription = "More options",
                tint = VDriveBrand.OnPhoto,
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = MaterialTheme.shapes.small,
        ) {
            DropdownMenuItem(
                text = { Text("File details") },
                onClick = {
                    open = false
                    onShowInfo()
                },
            )
            // No confirmation: whatever has already been sent stays on the
            // server, so backing this item up again later picks up where the
            // cancelled upload stopped rather than starting over.
            if (tile is TileState.Uploading) {
                DropdownMenuItem(
                    text = { Text("Stop backing up") },
                    onClick = {
                        open = false
                        onCancelBackup()
                    },
                )
            }
            if (tile is TileState.Failed) {
                DropdownMenuItem(
                    text = { Text("Try backing up again") },
                    onClick = {
                        open = false
                        onBackUp()
                    },
                )
            }
        }
    }
}

/** What the bottom caption used to say, moved to where it is asked for. */
@Composable
private fun InfoSheet(media: LocalMedia, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = MaterialTheme.shapes.large,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("File details", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DetailRow("Name", media.name)
                DetailRow("Kind", if (media.isVideo) "Video" else "Photo")
                DetailRow("Type", media.mimeType)
                DetailRow("Size", formatSize(media.size))
                DetailRow(
                    "Modified",
                    DateUtils.getRelativeTimeSpanString(
                            media.dateModified * 1_000,
                            System.currentTimeMillis(),
                            DateUtils.MINUTE_IN_MILLIS,
                        )
                        .toString(),
                )
            }
        },
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(84.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/**
 * One page: the image, and the gestures that move it.
 *
 * Pan is clamped to the magnified image's own bounds, so the photo cannot be
 * flung off into empty space and lost — the commonest way a hand-rolled zoom
 * feels broken.
 */
@Composable
private fun ZoomablePage(
    media: LocalMedia,
    onToggleChrome: () -> Unit,
    onZoomedChange: (Boolean) -> Unit,
) {
    var scale by remember(media.id) { mutableStateOf(1f) }
    var offset by remember(media.id) { mutableStateOf(Offset.Zero) }
    var boxSize by remember(media.id) { mutableStateOf(IntSize.Zero) }

    fun clamp(candidate: Offset, atScale: Float): Offset {
        val maxX = (boxSize.width * (atScale - 1f)) / 2f
        val maxY = (boxSize.height * (atScale - 1f)) / 2f
        return Offset(
            candidate.x.coerceIn(-maxX, maxX),
            candidate.y.coerceIn(-maxY, maxY),
        )
    }

    fun apply(newScale: Float, newOffset: Offset) {
        val bounded = newScale.coerceIn(1f, MAX_SCALE)
        scale = bounded
        offset = if (bounded <= 1f) Offset.Zero else clamp(newOffset, bounded)
        onZoomedChange(bounded > 1.01f)
    }

    Box(
        Modifier.fillMaxSize()
            .clipToBounds()
            .onSizeChanged { boxSize = it }
            .pointerInput(media.id) {
                detectTapGestures(
                    onTap = { onToggleChrome() },
                    onDoubleTap = { tap ->
                        if (scale > 1.01f) {
                            apply(1f, Offset.Zero)
                        } else {
                            // Zoom toward the point that was tapped rather than
                            // the middle, so double-tapping a face brings that
                            // face closer instead of the centre of the frame.
                            val centre = Offset(size.width / 2f, size.height / 2f)
                            apply(DOUBLE_TAP_SCALE, (centre - tap) * (DOUBLE_TAP_SCALE - 1f))
                        }
                    },
                )
            }
            .pointerInput(media.id) {
                // Deliberately not `detectTransformGestures`. That fires on
                // single-finger drags as well as pinches and consumes the
                // events, so every horizontal swipe was being swallowed as a
                // pan of an unzoomed image — the pager never saw it, and
                // swiping between photos did nothing at all.
                //
                // This takes over only when the gesture is a real pinch, or
                // when the image is already magnified and a drag must pan it.
                // Everything else is left unconsumed for the pager underneath.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)

                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.any { it.isConsumed }) break

                        val pinching = event.changes.count { it.pressed } > 1
                        if (!pinching && scale <= 1.01f) continue

                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        // Ignore the noise a second finger generates as it
                        // lands; without this a photo jumps slightly every time
                        // a pinch starts.
                        if (abs(zoom - 1f) < 0.001f && pan.getDistanceSquared() < 1f) continue

                        apply(scale * zoom, offset + pan)
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model =
                ImageRequest.Builder(LocalContext.current)
                    .data(media.uri)
                    // Higher than the old 1280: this decode now has to survive
                    // being magnified six times, and a preview-sized bitmap
                    // turns to mush the moment the user pinches.
                    .size(2048)
                    .crossfade(false)
                    .build(),
            contentDescription = media.name,
            contentScale = ContentScale.Fit,
            modifier =
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        )
    }
}

private fun formatSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1) "%.1f MB".format(mb) else "%d KB".format(bytes / 1024)
}
