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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import `in`.binkgo.vdrive.R
import `in`.binkgo.vdrive.auth.SignedInUser
import `in`.binkgo.vdrive.drive.ManifestSummary
import `in`.binkgo.vdrive.ui.gallery.GalleryState
import `in`.binkgo.vdrive.ui.settings.QrScan
import `in`.binkgo.vdrive.ui.settings.serverUrlFromScan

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
    onServerUrlChange: (String) -> Unit,
    onServerUrlReset: () -> Unit,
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
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Server", style = MaterialTheme.typography.titleMedium)
                Text(
                    // Editable rather than just displayed: the address is
                    // otherwise compiled into the APK, so a tunnel URL change
                    // or a build from the IDE silently strands the app on an
                    // address it cannot reach.
                    "Change this when the tunnel URL changes, instead of reinstalling.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                var draft by remember(serverUrl) { mutableStateOf(serverUrl) }
                var scanError by remember { mutableStateOf<String?>(null) }
                val context = LocalContext.current

                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("Server URL") },
                    singleLine = true,
                    // Scanning fills the field rather than saving straight
                    // away, so a mis-scan is visible and correctable before it
                    // signs the user out of a working server.
                    trailingIcon = {
                        IconButton(
                            onClick = {
                                scanError = null
                                QrScan.start(
                                    context = context,
                                    onResult = { raw ->
                                        val url = serverUrlFromScan(raw)
                                        if (url == null) {
                                            scanError = "That code isn't a web address."
                                        } else {
                                            draft = url
                                        }
                                    },
                                    onError = { scanError = it },
                                )
                            }
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_qr_scan),
                                contentDescription = "Scan a QR code",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                scanError?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onServerUrlChange(draft) },
                        // A blank field would resolve to the build default,
                        // which looks like the save silently did nothing.
                        enabled = draft.isNotBlank() && draft.trimEnd('/') != serverUrl,
                    ) {
                        Text("Save & reconnect")
                    }
                    OutlinedButton(onClick = onServerUrlReset) { Text("Reset") }
                }

                Text(
                    "Saving signs you out — a session on one server means nothing on another.",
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
