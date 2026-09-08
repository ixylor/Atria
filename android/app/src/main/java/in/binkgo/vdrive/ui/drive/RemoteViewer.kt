package `in`.binkgo.vdrive.ui.drive

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import `in`.binkgo.vdrive.drive.RemoteMedia
import `in`.binkgo.vdrive.ui.theme.VDriveBrand
import java.nio.ByteBuffer

/**
 * One backed-up file, full screen, at its original resolution.
 *
 * Two images are stacked deliberately. The preview is already cached from the
 * grid, so it paints instantly and the screen is never blank; the original is
 * reassembled from Telegram chunk by chunk behind it and replaces it when it
 * arrives. Showing only the original would mean a black screen for however
 * long a multi-megabyte download takes, and showing only the preview is what
 * this screen used to do wrong — a thumbnail stretched across a phone.
 *
 * Tapping anywhere closes, matching the camera-roll viewer next door.
 */
@Composable
fun RemoteViewer(
    item: RemoteMedia,
    previewUrl: String,
    original: OriginalState,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)

    val interactions = remember { MutableInteractionSource() }

    Box(
        Modifier.fillMaxSize()
            .background(Color.Black)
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

        Column(
            Modifier.align(Alignment.BottomStart)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                item.name,
                style = MaterialTheme.typography.titleSmall,
                color = VDriveBrand.OnPhoto,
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
                        color = VDriveBrand.OnPhotoMuted,
                    )
                }
                Text(
                    when (original) {
                        // Named for what the user gets, not for what the code
                        // is doing: "loading the original" explains why the
                        // picture may still look soft for a moment.
                        is OriginalState.Loading -> "Loading full size…"
                        is OriginalState.Loaded -> "Full size"
                        is OriginalState.Failed -> "Showing preview — could not load full size"
                        is OriginalState.NotApplicable -> "In your v-drive"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = VDriveBrand.OnPhotoMuted,
                )
            }
        }
    }
}
