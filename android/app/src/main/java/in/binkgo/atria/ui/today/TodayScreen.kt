package `in`.binkgo.atria.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.contacts.Occasion
import `in`.binkgo.atria.ledger.ContactBalance
import `in`.binkgo.atria.ledger.Money
import `in`.binkgo.atria.ui.contacts.ContactAvatar
import `in`.binkgo.atria.ui.contacts.rememberContactPhotoUrl
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The first tab: what today asks of you, and nothing else.
 *
 * **Most days are empty, and that is the design.** A screen that only works
 * when a birthday happens to fall on it would be a bad screen 350 days a year,
 * so the empty state is written as a finished sentence — "Nothing today." — set
 * in the same type as a real answer. It is deliberately not a spinner, not an
 * illustration of a shrugging inbox, and not an error: an empty day is a good
 * day, and the app should say so plainly and then get out of the way.
 */
@Composable
fun TodayScreen(
    state: TodayUiState,
    onOpenContact: (String) -> Unit,
    onRefresh: () -> Unit,
    padding: PaddingValues,
) {
    val photoUrl = rememberContactPhotoUrl()
    val heading = remember(state.today) { headingDate() }

    Column(
        Modifier.fillMaxSize()
            .padding(padding)
            .windowInsetsPadding(WindowInsets.statusBars)
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Today", style = MaterialTheme.typography.headlineMedium)
        Text(
            heading,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (state.loading && !state.loadedOnce) {
            Box(
                Modifier.fillMaxWidth().padding(vertical = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            }
            return@Column
        }

        state.error?.let { message ->
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRefresh) { Text("Try again") }
            }
        }

        val today = state.todayOccasions
        if (today.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            today.forEach { occasion ->
                // The day's own occasions are the only thing on this screen
                // that gets a filled panel. Everything below is a list.
                Column(
                    Modifier.fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .clickable { onOpenContact(occasion.contactId) }
                        .padding(18.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ContactAvatar(
                            name = occasion.displayName,
                            url =
                                if (occasion.hasPhoto) photoUrl(occasion.contactId, "preview")
                                else null,
                            size = 48.dp,
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                occasion.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                occasionLine(occasion),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
        }

        val upcoming = state.upcoming
        if (upcoming.isNotEmpty()) {
            SectionLabel("Next two weeks")
            // Grouped by how soon rather than by date. "Tomorrow" is what a
            // person acts on; "17 September" is something they have to work out
            // first.
            upcoming.groupBy { horizonOf(it.daysAway) }.forEach { (horizon, items) ->
                Text(
                    horizon,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 14.dp, bottom = 2.dp),
                )
                items.forEach { occasion ->
                    OccasionRow(
                        occasion = occasion,
                        photoUrl = photoUrl,
                        onOpen = { onOpenContact(occasion.contactId) },
                    )
                }
            }
        }

        if (state.balances.isNotEmpty()) {
            UdharCard(state = state, onOpenContact = onOpenContact)
        }

        if (state.isEmpty) {
            Column(
                Modifier.fillMaxWidth().padding(top = 40.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Nothing today.", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "No birthdays in the next two weeks, and nothing outstanding.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OccasionRow(
    occasion: Occasion,
    photoUrl: (String, String) -> String,
    onOpen: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ContactAvatar(
            name = occasion.displayName,
            url = if (occasion.hasPhoto) photoUrl(occasion.contactId, "preview") else null,
            size = 36.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                occasion.displayName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                occasionLine(occasion),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Who owes whom, in one place.
 *
 * Split into two lists rather than one signed column: "₹1,200" against a name
 * means nothing without knowing which way it points, and a minus sign is a very
 * quiet way to say something that matters this much.
 */
@Composable
private fun UdharCard(state: TodayUiState, onOpenContact: (String) -> Unit) {
    SectionLabel("Udhar")

    Column(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        state.totals.forEach { total ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Owed to you",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        Money.format(total.owedToYou, total.currency),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        "You owe",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        Money.format(total.owedByYou, total.currency),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        BalanceList(
            title = "Owed to you",
            balances = state.owedToYou,
            positive = true,
            onOpenContact = onOpenContact,
        )
        BalanceList(
            title = "You owe",
            balances = state.owedByYou,
            positive = false,
            onOpenContact = onOpenContact,
        )
    }
}

@Composable
private fun BalanceList(
    title: String,
    balances: List<ContactBalance>,
    positive: Boolean,
    onOpenContact: (String) -> Unit,
) {
    if (balances.isEmpty()) return

    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
    )
    balances.forEach { balance ->
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier.fillMaxWidth()
                .clickable { onOpenContact(balance.contactId) }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                balance.displayName,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                Money.format(
                    if (balance.balanceMinor < 0) -balance.balanceMinor else balance.balanceMinor,
                    balance.currency,
                ),
                style = MaterialTheme.typography.titleSmall,
                color =
                    if (positive) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 28.dp, bottom = 2.dp),
    )
}

/**
 * "turns 36 today", "birthday in 3 days", "anniversary tomorrow".
 *
 * [Occasion.turningAge] is null whenever the year of birth is unknown, and the
 * age is simply left out in that case rather than guessed — the placeholder
 * year would make "turning 26" a confident lie.
 */
private fun occasionLine(occasion: Occasion): String {
    val what =
        when (occasion.kind) {
            "birthday" ->
                occasion.turningAge?.let { age -> "turns $age" } ?: "birthday"
            "anniversary" -> "anniversary"
            else -> occasion.label ?: "anniversary"
        }

    val when_ =
        when (occasion.daysAway) {
            0 -> "today"
            1 -> "tomorrow"
            else -> "in ${occasion.daysAway} days"
        }

    return "$what $when_"
}

private fun horizonOf(daysAway: Int): String =
    when {
        daysAway == 1 -> "Tomorrow"
        daysAway <= 7 -> "This week"
        else -> "The week after"
    }

/** "Wednesday, 10 September" — in whatever the device calls those. */
private fun headingDate(): String =
    SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date())
