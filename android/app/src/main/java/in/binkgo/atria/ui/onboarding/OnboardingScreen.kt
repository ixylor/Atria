package `in`.binkgo.atria.ui.onboarding

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.BuildConfig
import `in`.binkgo.atria.drive.OnboardingChannel
import `in`.binkgo.atria.ui.brand.AtriaMark

/**
 * Where a new user chooses the Telegram channel their backups land in.
 *
 * Written as an instruction rather than as a picker, because there is nothing
 * to pick from until the user acts: a bot cannot ask Telegram which channels it
 * belongs to, so a channel appears here only once the bot has been added to it.
 * That is why the steps come first, the list second, and why the empty state
 * repeats the instruction instead of reporting a failure — at that point
 * nothing has gone wrong, the user simply has not done it yet.
 *
 * The manual field covers what discovery cannot: a channel the bot joined
 * before this account existed, which the server therefore never heard about.
 */
@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    onRefresh: () -> Unit,
    onSelect: (OnboardingChannel) -> Unit,
    onClaim: (String) -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 28.dp, vertical = 24.dp)
    ) {
        AtriaMark(size = 40.dp)
        Spacer(Modifier.height(24.dp))

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Pick a channel to back up to", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Your photos go into a Telegram channel that belongs to you, not to us. Set " +
                    "one up and we will use it.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Steps()

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = onRefresh,
                    enabled = !state.refreshing,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text("Refresh")
                }
                if (state.refreshing) {
                    Spacer(Modifier.width(12.dp))
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }

            if (state.showEmptyState) {
                Text(
                    "No channels yet. Once the bot is an admin of your channel, tap refresh " +
                        "and it will show up here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            state.channels.forEach { channel ->
                ChannelRow(
                    channel = channel,
                    busy = state.busyChannelId == channel.id,
                    // One at a time: a second tap while a choice is in flight
                    // would race two answers to the same question.
                    enabled = state.busyChannelId == null && !state.claiming,
                    onClick = { onSelect(channel) },
                )
            }

            HorizontalDivider(
                Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            Text("Or type it in", style = MaterialTheme.typography.titleMedium)
            Text(
                "Give us the channel's @name, or its id if the channel is private.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                label = { Text("Channel") },
                placeholder = { Text("@my-photos") },
                singleLine = true,
                enabled = !state.claiming,
                shape = MaterialTheme.shapes.small,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onClaim(draft) }),
                modifier = Modifier.fillMaxWidth(),
            )

            // Whatever went wrong, this is a whole sentence saying what to do
            // about it. The view model owns the wording precisely so that no
            // error slug or status code can reach this line.
            state.message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        // Pinned below the scroller rather than after the field, so the one
        // thing to press stays where a thumb rests however long the list of
        // discovered channels grows.
        Button(
            onClick = { onClaim(draft) },
            enabled = draft.isNotBlank() && !state.claiming && state.busyChannelId == null,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            Text("Use this channel", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/**
 * The three things to do, numbered.
 *
 * Numbered because the order is load-bearing: refreshing before the bot is an
 * admin finds nothing, and a user who does not know that reads the empty list
 * as a broken app.
 */
@Composable
private fun Steps() {
    val bot = BuildConfig.TELEGRAM_BOT_USERNAME.removePrefix("@")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Step(1, "Create a channel in Telegram, or open one you already have.")
        // Naming the bot is far easier to follow, but a build without the name
        // configured still has to give an instruction that works.
        Step(
            2,
            if (bot.isBlank()) "Add the Atria bot to that channel as an admin."
            else "Add @$bot to that channel as an admin.",
        )
        if (bot.isNotBlank()) BotHandle("@$bot")
        Step(3, "Come back here and tap refresh.")
    }
}

/**
 * The bot's handle with a copy button, because the next thing the user does
 * is paste it into Telegram's "add admin" search — where one mistyped letter
 * finds a different bot, or none.
 */
@Composable
private fun BotHandle(handle: String) {
    val context = LocalContext.current
    Row(
        Modifier.padding(start = 20.dp)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            handle,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        )
        TextButton(
            onClick = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("Bot username", handle))
                // Android 13 and later show their own "copied" confirmation;
                // saying it twice would stack two notices on one tap.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(context, "Copied $handle", Toast.LENGTH_SHORT).show()
                }
            }
        ) {
            Text("Copy")
        }
    }
}

@Composable
private fun Step(number: Int, text: String) {
    Row {
        Text(
            "$number",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(20.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** One discovered channel. Tapping it is the choice — there is no separate confirm. */
@Composable
private fun ChannelRow(
    channel: OnboardingChannel,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(
                width = 1.dp,
                color =
                    if (channel.selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outlineVariant,
                shape = MaterialTheme.shapes.medium,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(channel.label, style = MaterialTheme.typography.titleSmall)
            // Only when it adds something: for an untitled channel the id is
            // already the line above, and repeating it would be noise.
            if (channel.label != channel.chatId) {
                Text(
                    channel.chatId,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        when {
            busy -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            channel.selected ->
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "Currently selected",
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(18.dp),
                )
        }
    }
}
