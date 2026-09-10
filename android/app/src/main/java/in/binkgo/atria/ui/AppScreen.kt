package `in`.binkgo.atria.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import `in`.binkgo.atria.ui.brand.AtriaMark

/**
 * One screen for every state.
 *
 * [AppUiState.Drive] hands off to the gallery and gets the full window — the
 * grid is edge-to-edge, so it must not inherit the padded column the other
 * states use.
 *
 * The rest share one layout: the mark at the top, the sentence that explains
 * the app set large and low on the screen, and the single thing to press pinned
 * to the bottom where a thumb already rests. Centring all of it would give four
 * quite different messages the same weight and make the app look like a dialog.
 */
@Composable
fun AppScreen(
    state: AppUiState,
    onSignIn: () -> Unit,
    onRetry: () -> Unit,
    onServerUrlChange: (String) -> Unit,
    onboarding: @Composable () -> Unit,
    drive: @Composable () -> Unit,
) {
    if (state is AppUiState.Drive) {
        drive()
        return
    }

    // Full window for the same reason as the drive: onboarding is a screenful
    // of steps, a list and a field, and it cannot live in the padded column the
    // one-sentence states share.
    if (state is AppUiState.NeedsOnboarding) {
        onboarding()
        return
    }

    Column(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 28.dp, vertical = 24.dp)
    ) {
        AtriaMark(size = 40.dp)

        // Bottom-aligned inside a scroller: the empty space above the sentence
        // is what makes it read as the point of the screen rather than as a
        // caption under a logo, and the scroll is what stops the longest state
        // — the one with a text field — losing its button on a short display.
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom),
        ) {
            when (state) {
                // Not `Unit`: this is the cold-start state, and leaving it
                // empty meant the first thing the app ever showed was a mark
                // above blank space for as long as the session check took.
                AppUiState.Loading -> {
                    Text("Atria", style = MaterialTheme.typography.displaySmall)
                    Text(
                        "Your own space for what you keep.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                is AppUiState.SignedOut -> {
                    Text(
                        "Everything you keep, in a space only you reach.",
                        style = MaterialTheme.typography.displaySmall,
                    )
                    Text(
                        "Atria is one person's: yours. No password and no email — sign in with " +
                            "Telegram, and your photos and files land in storage you own.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.notice?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                AppUiState.Connecting ->
                    Text("Contacting Atria", style = MaterialTheme.typography.headlineMedium)

                is AppUiState.AwaitingTelegram -> {
                    Text("Waiting for Telegram", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Tap Start in the chat that just opened, then come back here.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Both are handled above, before the column — each needs the whole
                // window. Kept here so the `when` stays exhaustive without an else,
                // which is what makes a new state a compile error rather than a
                // blank screen.
                is AppUiState.Drive,
                AppUiState.NeedsOnboarding -> Unit

                // Editable here, not just displayed. A wrong address is the most
                // likely cause of this screen, and the settings tab that can fix it
                // lives behind being signed in — which needs a reachable server.
                // Without this field the app is stuck in a loop it cannot leave.
                is AppUiState.Unreachable -> {
                    Text("Can't reach Atria", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Check the address below. A tunnel URL changes every time the tunnel " +
                            "restarts.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    var draft by remember(state.serverUrl) { mutableStateOf(state.serverUrl) }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        label = { Text("Server address") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    WideButton("Try again") {
                        if (draft.isNotBlank() && draft.trimEnd('/') != state.serverUrl) {
                            onServerUrlChange(draft)
                        }
                        onRetry()
                    }
                }
            }
        }

        Spacer(Modifier.height(28.dp))

        when (state) {
            is AppUiState.SignedOut -> WideButton("Sign in with Telegram", onClick = onSignIn)

            // A spinner on one line, not a second headline: the sentence above
            // has already said what is being waited for, and this only has to
            // prove the wait is still going.
            AppUiState.Loading,
            AppUiState.Connecting,
            is AppUiState.AwaitingTelegram -> Waiting()

            else -> Unit
        }
    }
}

@Composable
private fun WideButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Waiting() {
    Box(Modifier.fillMaxWidth().height(52.dp), contentAlignment = Alignment.CenterStart) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                "Working on it…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
