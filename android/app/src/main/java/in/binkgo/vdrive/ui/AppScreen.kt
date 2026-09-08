package `in`.binkgo.vdrive.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import `in`.binkgo.vdrive.ui.brand.VDriveLogo

/**
 * One screen for every state.
 *
 * [AppUiState.Drive] hands off to the gallery and gets the full window — the
 * grid is edge-to-edge, so it must not inherit the centred, padded column the
 * other states use.
 */
@Composable
fun AppScreen(
    state: AppUiState,
    onSignIn: () -> Unit,
    onRetry: () -> Unit,
    onServerUrlChange: (String) -> Unit,
    drive: @Composable () -> Unit,
) {
    if (state is AppUiState.Drive) {
        drive()
        return
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (state) {
            AppUiState.Loading -> CircularProgressIndicator()

            is AppUiState.SignedOut -> {
                // The logo carries the name, so repeating it as a heading
                // underneath would say the same word twice.
                VDriveLogo(markSize = 56.dp)
                Text(
                    "We use Telegram to identify you. No password, no email.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                state.notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = onSignIn) { Text("Continue with Telegram") }
            }

            AppUiState.Connecting -> {
                CircularProgressIndicator()
                Text("Contacting v-drive…", style = MaterialTheme.typography.titleMedium)
            }

            is AppUiState.AwaitingTelegram -> {
                CircularProgressIndicator()
                Text("Waiting for Telegram…", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Tap Start in the chat that just opened.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            // Handled above, before the column — the gallery needs the whole
            // window. Kept here so the `when` stays exhaustive without an else,
            // which is what makes a new state a compile error rather than a
            // blank screen.
            is AppUiState.Drive -> Unit

            // Editable here, not just displayed. A wrong address is the most
            // likely cause of this screen, and the settings tab that can fix it
            // lives behind being signed in — which needs a reachable server.
            // Without this field the app is stuck in a loop it cannot leave.
            is AppUiState.Unreachable -> {
                Text("Can't reach v-drive", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Check the address below. A tunnel URL changes every time the tunnel restarts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                var draft by remember(state.serverUrl) { mutableStateOf(state.serverUrl) }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("Server URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Button(
                    onClick = {
                        if (draft.isNotBlank() && draft.trimEnd('/') != state.serverUrl) {
                            onServerUrlChange(draft)
                        }
                        onRetry()
                    }
                ) {
                    Text("Retry")
                }
            }
        }
    }
}
