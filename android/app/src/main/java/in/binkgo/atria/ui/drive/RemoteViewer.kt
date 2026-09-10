package `in`.binkgo.atria.ui.drive

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.drive.ChunkDataSource
import `in`.binkgo.atria.drive.RemoteMedia
import `in`.binkgo.atria.ui.theme.AtriaBrand
import java.nio.ByteBuffer

/** How close to the end of the loaded run a swipe has to get before more is asked for. */
private const val PAGER_PREFETCH = 4

/**
 * What is in Atria, full screen, one swipe at a time.
 *
 * This used to show exactly the item that was tapped and nothing else, which
 * meant closing and reopening to see the next photograph — the grid was the
 * only way to move between them. It now pages across the whole loaded run and
 * asks for more as it approaches the end, so the viewer is somewhere you can
 * stay rather than somewhere you visit once per picture.
 *
 * Videos play here rather than being handed to whatever player the phone has.
 * That was never a stylistic choice: the bytes live in Telegram behind an
 * endpoint that serves fixed chunks and honours no byte ranges, so there is no
 * URL that another app could stream. `ChunkDataSource` is what makes the file
 * addressable, and it only exists inside this process, holding this session's
 * cookies.
 *
 * One player is kept for the whole viewer and re-pointed as pages change. Three
 * players — one per composed page — would each hold a codec, and a phone will
 * refuse to give out that many.
 */
@OptIn(UnstableApi::class)
@Composable
fun RemoteViewer(
    state: RemoteGalleryState,
    /** Called as the current page changes, so the model can fetch that item's original. */
    onPage: (RemoteMedia) -> Unit,
    onLoadMore: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)

    val items = state.items
    val opened = state.viewing ?: return
    val startIndex = remember(opened.id) { items.indexOfFirst { it.id == opened.id } }
    if (startIndex < 0) return

    val pager = rememberPagerState(initialPage = startIndex) { items.size }
    val context = LocalContext.current

    val player = remember {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(
                    ChunkDataSource.Factory(AppGraph.api(context.applicationContext))
                )
            )
            .build()
    }

    // A player outlives a recomposition but must not outlive the screen: it
    // holds a hardware codec, and a leaked one starves the next video on the
    // phone, not just the next one here.
    DisposableEffect(player) { onDispose { player.release() } }

    val current = items.getOrNull(pager.currentPage)

    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }
            .collect { page ->
                items.getOrNull(page)?.let(onPage)
                if (page >= items.size - PAGER_PREFETCH) onLoadMore()
            }
    }

    // Retargeted on the item rather than on the page number, so that a page
    // shifting under a newly loaded batch does not restart a video that is
    // already playing.
    LaunchedEffect(current?.id) {
        if (current != null && current.isVideo) {
            player.setMediaItem(
                MediaItem.Builder()
                    .setUri(ChunkDataSource.uriFor(current.id, current.size))
                    .setMimeType(current.mimeType)
                    .build()
            )
            player.prepare()
            player.playWhenReady = true
        } else {
            // Stopped rather than paused: a paused player still holds its
            // buffers, and swiping through a hundred photographs would leave
            // the last video's megabytes resident the whole time.
            player.stop()
            player.clearMediaItems()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            val item = items[page]
            val isCurrent = page == pager.currentPage

            if (item.isVideo) {
                VideoPage(item = item, player = player, active = isCurrent, state = state)
            } else {
                PhotoPage(
                    item = item,
                    previewUrl = state.previewUrl(item),
                    // Only the page in front of the user has an original: the
                    // model fetches one at a time, and painting it onto a
                    // neighbour would put one photograph's pixels under
                    // another's name.
                    original = if (isCurrent) state.original else OriginalState.NotApplicable,
                    onClose = onClose,
                )
            }
        }

        Caption(
            item = current,
            original = state.original,
            modifier = Modifier.align(Alignment.BottomStart),
        )
    }
}

/**
 * A still, with the sharp copy laid over the cached one as it arrives.
 *
 * The two images are stacked deliberately. The preview is already in Coil's
 * cache from the grid, so it paints instantly and the screen is never black;
 * the original is reassembled from Telegram behind it and replaces it when it
 * lands. Showing only the original would mean a black screen for as long as a
 * multi-megabyte download takes.
 */
@Composable
private fun PhotoPage(
    item: RemoteMedia,
    previewUrl: String,
    original: OriginalState,
    onClose: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }

    Box(
        Modifier.fillMaxSize()
            // No ripple: a full-bleed ripple across a photograph looks like a
            // rendering fault rather than feedback.
            .clickable(interactionSource = interactions, indication = null, onClick = onClose)
    ) {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(previewUrl).build(),
            contentDescription = item.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )

        if (original is OriginalState.Loaded) {
            AsyncImage(
                // A ByteBuffer rather than a ByteArray: Coil decodes the former
                // natively and would otherwise treat the array as a file path.
                model =
                    ImageRequest.Builder(LocalContext.current)
                        .data(ByteBuffer.wrap(original.bytes))
                        // Keyed by node id so the decoded original is reused
                        // when the viewer is reopened, rather than decoded
                        // again from the same bytes.
                        .memoryCacheKey("original-${item.id}")
                        .build(),
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * A video, and the thumbnail that stands in for it until it is the one on screen.
 *
 * Only the current page gets the [PlayerView], because there is only one player
 * and a `PlayerView` that is handed it steals the surface from whichever page
 * had it. Neighbours show their preview instead, which is also what makes a
 * swipe look continuous rather than flashing black between pages.
 */
@OptIn(UnstableApi::class)
@Composable
private fun VideoPage(
    item: RemoteMedia,
    player: ExoPlayer,
    active: Boolean,
    state: RemoteGalleryState,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(state.previewUrl(item)).build(),
            contentDescription = item.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )

        if (active) {
            AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        layoutParams =
                            ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                        // The View-based controller, not the Compose one: the
                        // Compose flavour of media3-ui drags in a Compose
                        // version far ahead of this project's pinned BOM.
                        useController = true
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                        setBackgroundColor(android.graphics.Color.BLACK)
                    }
                },
                update = { view -> view.player = player },
                // Detaching on dispose rather than leaving the reference: a
                // PlayerView that still points at a released player draws a
                // frozen last frame over the next page.
                onRelease = { view -> view.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** The file's name, and how honest the picture above it currently is. */
@Composable
private fun Caption(item: RemoteMedia?, original: OriginalState, modifier: Modifier = Modifier) {
    if (item == null) return

    Column(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            item.name,
            style = MaterialTheme.typography.titleSmall,
            color = AtriaBrand.OnPhoto,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (original is OriginalState.Loading) {
                CircularProgressIndicator(
                    Modifier.size(12.dp),
                    strokeWidth = 1.5.dp,
                    color = AtriaBrand.OnPhotoMuted,
                )
            }
            Text(
                when {
                    // A video is never "showing a preview": it is streaming the
                    // real file, and saying otherwise would suggest the picture
                    // is going to sharpen when it is not.
                    item.isVideo -> "Streaming from your Atria"
                    // Named for what the user gets rather than for what the code
                    // is doing: "loading the original" explains why the picture
                    // may still look soft for a moment.
                    original is OriginalState.Loading -> "Loading full size…"
                    original is OriginalState.Loaded -> "Full size"
                    original is OriginalState.Failed ->
                        "Showing preview — could not load full size"
                    else -> "In your Atria"
                },
                style = MaterialTheme.typography.bodySmall,
                color = AtriaBrand.OnPhotoMuted,
            )
        }
    }
}
