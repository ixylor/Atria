package `in`.binkgo.vdrive.ui.drive

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.interaction.MutableInteractionSource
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

/**
 * One backed-up file, full screen.
 *
 * It shows the *preview*, not the original. Pulling a multi-megabyte file back
 * out of Telegram chunk by chunk to fill a phone screen would take seconds and
 * spend the data the backup was protecting — and the preview is already sized
 * for exactly this. Fetching the original belongs behind an explicit
 * "download", which is a separate action and not yet on this screen.
 *
 * Tapping anywhere closes, matching the camera-roll viewer next door.
 */
@Composable
fun RemoteViewer(item: RemoteMedia, previewUrl: String, onClose: () -> Unit) {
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
            Text(
                "In your v-drive",
                style = MaterialTheme.typography.bodySmall,
                color = VDriveBrand.OnPhotoMuted,
            )
        }
    }
}

