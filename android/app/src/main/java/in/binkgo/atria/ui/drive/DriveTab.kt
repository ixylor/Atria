package `in`.binkgo.atria.ui.drive

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.drive.RemoteMedia

/**
 * The Atria tab: everything that lives on the server.
 *
 * Albums used to share this tab behind a segmented switch, along with public
 * links and per-person sharing. That whole feature is gone for now — it was
 * built before the app became a personal space rather than a gallery, and
 * sharing photographs with strangers is not what it is for today. The server
 * endpoints still exist, so bringing it back is a UI question rather than a
 * migration; nothing here has to be undone first.
 *
 * What remains is deliberately one thing: the photos that are safely stored.
 */
@Composable
fun DriveTab(
    gallery: RemoteGalleryState,
    onLoadMore: () -> Unit,
    onOpenPhoto: (RemoteMedia) -> Unit,
    padding: PaddingValues,
) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.windowInsetsPadding(WindowInsets.systemBars)) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Your Atria", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Everything that made it off this phone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        RemoteGalleryScreen(
            state = gallery,
            onLoadMore = onLoadMore,
            onOpen = onOpenPhoto,
            padding = padding,
        )
    }
}
