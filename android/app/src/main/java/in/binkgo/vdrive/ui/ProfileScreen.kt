package `in`.binkgo.vdrive.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import `in`.binkgo.vdrive.auth.SignedInUser
import `in`.binkgo.vdrive.drive.ManifestSummary
import `in`.binkgo.vdrive.ui.gallery.GalleryState

/**
 * The "You" tab: who is signed in, what is on the server, and what the backup
 * queue is doing right now.
 *
 * The background-activity block is the reason this tab exists. Uploads run in
 * the view model rather than in the gallery screen, so they keep going while
 * the user is on another tab — and without somewhere to report that, the work
 * would be invisible the moment they navigate away.
 */
@Composable
fun ProfileScreen(
    user: SignedInUser?,
    summary: ManifestSummary,
    gallery: GalleryState,
    serverUrl: String,
    onRetryFailed: () -> Unit,
    padding: PaddingValues,
) {
    Column(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("You", style = MaterialTheme.typography.headlineSmall)

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    user?.name ?: "Signed in",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Telegram account",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Backing up", style = MaterialTheme.typography.titleMedium)

                val outstanding = gallery.uploadingCount + gallery.queued
                if (outstanding > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            // One at a time is deliberate — the server has a
                            // single Telegram storage channel — so this reads
                            // as "1 of N", not "N at once".
                            "$outstanding remaining",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    gallery.activeProgress?.let { progress ->
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        )
                        Text(
                            "Current file ${(progress * 100).toInt()}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        "Nothing in the queue",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (gallery.doneThisSessionCount > 0) {
                    Text(
                        "${gallery.doneThisSessionCount} backed up since you opened the app",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (gallery.failedCount > 0) {
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Text(
                        "${gallery.failedCount} failed",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton(onClick = onRetryFailed, modifier = Modifier.padding(top = 4.dp)) {
                        Text("Retry failed")
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("In v-drive", style = MaterialTheme.typography.titleMedium)
                Text(
                    "${summary.fileCount} files · ${formatBytes(summary.totalBytes)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "On this device: ${gallery.media.size} loaded",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Server", style = MaterialTheme.typography.titleMedium)
                // Shown because it is compiled into the build and otherwise
                // invisible — when the app cannot reach v-drive, this is the
                // first thing worth checking.
                Text(
                    serverUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 1) return "%.2f GB".format(gb)
    val mb = bytes / (1024.0 * 1024.0)
    if (mb >= 1) return "%.1f MB".format(mb)
    return "%d KB".format(bytes / 1024)
}
