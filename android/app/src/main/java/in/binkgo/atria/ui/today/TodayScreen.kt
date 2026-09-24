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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.height
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.R
import `in`.binkgo.atria.bills.Bill
import `in`.binkgo.atria.ui.money.BillRow
import `in`.binkgo.atria.contacts.Occasion
import `in`.binkgo.atria.events.EventOccurrence
import `in`.binkgo.atria.ui.calendar.timeLabel
import `in`.binkgo.atria.ledger.ContactBalance
import `in`.binkgo.atria.ledger.Money
import `in`.binkgo.atria.ui.contacts.ContactAvatar
import `in`.binkgo.atria.ui.contacts.localIsoDate
import `in`.binkgo.atria.ui.contacts.rememberContactPhotoUrl
import `in`.binkgo.atria.wishes.WishedStore
import `in`.binkgo.atria.ui.vault.TypeBadge
import `in`.binkgo.atria.vault.ExpiringDocument
import `in`.binkgo.atria.vault.VaultLabels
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(
    state: TodayUiState,
    onOpenContact: (String) -> Unit,
    onRefresh: () -> Unit,
    /**
     * Opens the month view.
     *
     * The calendar lives behind this tab rather than in the tab bar. Today is
     * the front door and answers "what is happening now"; the grid answers
     * "what is happening in March", which is a question people ask far less
     * often than permanent placement in the tab bar would imply.
     */
    onOpenCalendar: () -> Unit,
    /**
     * Opens the dialer.
     *
     * On Today rather than on People because dialling is not browsing: it is
     * something you arrive at the app already wanting to do, and making it the
     * one floating action on the front door is the difference between two taps
     * and none. People's own floating button is already spoken for by adding
     * someone.
     */
    onOpenDialer: () -> Unit,
    /** Keys already sent this year, per [WishedStore.key] — draws "Wished ✓" instead of the button. */
    wished: Set<String>,
    /** Opens the wish screen for this occasion. The Activity owns the screen; this tab only asks for it. */
    onWish: (Occasion) -> Unit,
    /** Opens the vault, through its lock. Documents are listed here without numbers. */
    onOpenVault: () -> Unit,
    onPayBill: (Bill) -> Unit,
    onOpenBill: (Bill) -> Unit,
    padding: PaddingValues,
) {
    val photoUrl = rememberContactPhotoUrl()
    val heading = remember(state.today) { headingDate() }
    val year = remember(state.today) { localIsoDate().take(4).toInt() }

    Box(Modifier.fillMaxSize().padding(padding)) {
    PullToRefreshBox(
        // Only once something has been shown. During the very first load the
        // screen already has a spinner in the middle of it, and two at once
        // reads as two things loading.
        isRefreshing = state.loading && state.loadedOnce,
        onRefresh = onRefresh,
        // The status-bar inset belongs out here, not on the column inside.
        // This box positions the refresh indicator at its own top edge, so
        // with the inset further in the spinner was drawn behind the status
        // bar — invisible — and the drag that summons it had to start at the
        // very top of the screen, which is where the system opens the
        // notification shade instead.
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars),
    ) {
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text("Today", style = MaterialTheme.typography.headlineMedium)
                Text(
                    heading,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            FilledTonalIconButton(onClick = onOpenCalendar, modifier = Modifier.size(44.dp)) {
                Icon(
                    Icons.Filled.DateRange,
                    contentDescription = "Calendar",
                    modifier = Modifier.size(20.dp),
                )
            }
        }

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
                        if (WishedStore.key(occasion.contactId, occasion.kind, occasion.label, year) in
                            wished
                        ) {
                            Text(
                                "Wished ✓",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        } else {
                            TextButton(onClick = { onWish(occasion) }) { Text("Wish") }
                        }
                    }
                }
            }
        }

        // Today's diary sits under the birthday panels and above everything
        // else. A birthday is the day's headline; an appointment at four is the
        // thing you actually have to do something about.
        val todayEvents = state.todayEvents
        if (todayEvents.isNotEmpty()) {
            SectionLabel("On today")
            todayEvents.forEach { event ->
                EventRow(event = event, onOpen = onOpenCalendar)
            }
        }

        // Due bills need action today, before the longer view of the fortnight.
        if (state.bills.isNotEmpty()) {
            SectionLabel("Bills")
            state.bills.forEach { bill ->
                BillRow(bill = bill, onOpen = { onOpenBill(bill) }, onPay = { onPayBill(bill) })
            }
        }

        val upcoming = state.upcoming
        val upcomingEvents = state.upcomingEvents()

        if (upcoming.isNotEmpty() || upcomingEvents.isNotEmpty()) {
            SectionLabel("Next two weeks")
            // Birthdays and diary entries in one sequence rather than two
            // sections. They are both answers to "what is coming up", and
            // splitting them would make the reader merge two lists by date in
            // their head to find out what happens first.
            val merged =
                (upcoming.map { Upcoming.Person(it) } +
                        upcomingEvents.map { (away, event) -> Upcoming.Diary(away, event) })
                    .sortedBy { it.daysAway }

            // Grouped by how soon rather than by date. "Tomorrow" is what a
            // person acts on; "17 September" is something they have to work out
            // first. `groupBy` keeps encounter order, so sorting above is what
            // puts the headings in the right sequence too.
            merged.groupBy { horizonOf(it.daysAway) }.forEach { (horizon, items) ->
                Text(
                    horizon,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 14.dp, bottom = 2.dp),
                )
                items.forEach { item ->
                    when (item) {
                        is Upcoming.Person ->
                            OccasionRow(
                                occasion = item.occasion,
                                photoUrl = photoUrl,
                                onOpen = { onOpenContact(item.occasion.contactId) },
                            )
                        is Upcoming.Diary ->
                            EventRow(event = item.event, onOpen = onOpenCalendar)
                    }
                }
            }
        }

        if (state.documents.isNotEmpty()) {
            SectionLabel("Documents")
            state.documents.forEach { doc -> DocumentRow(doc = doc, onOpen = onOpenVault) }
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
                    "Nothing in the diary or the next two weeks, and nothing outstanding.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    }

        FloatingActionButton(
            onClick = onOpenDialer,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_dialpad),
                contentDescription = "Dial a number",
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/**
 * One line of the fortnight ahead: someone's day, or something in the diary.
 *
 * A sealed type rather than two lists, because the section is sorted across
 * both — a dinner on Thursday has to be able to sit above a birthday on Friday,
 * which two independently rendered lists could never do.
 */
private sealed interface Upcoming {
    val daysAway: Int

    data class Person(val occasion: Occasion) : Upcoming {
        override val daysAway: Int
            get() = occasion.daysAway
    }

    data class Diary(override val daysAway: Int, val event: EventOccurrence) : Upcoming
}

/**
 * An event, in the same shape as the birthday rows beside it.
 *
 * A square rather than a circle where the avatar would be: the rows are read as
 * a column of faces, and a diary entry is not a person. Tapping opens the
 * calendar rather than an editor — from here the useful question is "what else
 * is that week", not "let me rename this".
 */
@Composable
private fun EventRow(event: EventOccurrence, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.DateRange,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp),
            )
        }

        Spacer(Modifier.width(12.dp))

        Column(Modifier.weight(1f)) {
            Text(
                event.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(
                        timeLabel(event.startsAtMinutes) ?: "All day",
                        event.location?.takeIf { it.isNotBlank() },
                    )
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** An expiring document, in the shape of the rows around it. No number: Today is outside the lock. */
@Composable
private fun DocumentRow(doc: ExpiringDocument, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TypeBadge(
            doc.type,
            Modifier.size(36.dp)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.secondaryContainer),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                VaultLabels.withHolder(doc.type, doc.title, doc.holderName),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                VaultLabels.expiryPhrase(doc.daysLeft).orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (doc.status == "expired") MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
