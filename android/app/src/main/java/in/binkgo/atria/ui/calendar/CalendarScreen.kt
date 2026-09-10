package `in`.binkgo.atria.ui.calendar

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.contacts.Occasion
import `in`.binkgo.atria.events.EventOccurrence
import `in`.binkgo.atria.ui.contacts.localIsoDate

/**
 * The month, and what is in it.
 *
 * A grid rather than the endless agenda the Today tab already is. Today answers
 * "what is happening now"; this answers "what is happening in March", and only
 * a grid lets someone see that the 12th is free without reading every line
 * between here and it.
 *
 * Birthdays appear here but are not owned here. They are computed from
 * contacts, so this screen shows them and hands off to the person — editing one
 * is done on the contact, where the date actually lives.
 */
@Composable
fun CalendarScreen(
    state: CalendarUiState,
    onBack: () -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelect: (String) -> Unit,
    onToday: () -> Unit,
    onRetry: () -> Unit,
    onAdd: () -> Unit,
    onEditEvent: (EventOccurrence) -> Unit,
    onOpenContact: (String) -> Unit,
) {
    BackHandler(onBack = onBack)

    val today = localIsoDate()

    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }

            Text(
                monthLabel(state.month),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )

            // Offered only when it would move you. Paging back to this month by
            // hand is easy; realising you are four months out and hunting for
            // the way home is not.
            if (YearMonth.of(localIsoDate()) != state.month) {
                TextButton(onClick = onToday) { Text("Today") }
            }

            IconButton(onClick = onPreviousMonth) {
                Icon(Icons.Filled.KeyboardArrowLeft, contentDescription = "Previous month")
            }
            IconButton(onClick = onNextMonth) {
                Icon(Icons.Filled.KeyboardArrowRight, contentDescription = "Next month")
            }
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            WeekdayHeader()

            MonthGridView(
                month = state.month,
                selected = state.selected,
                today = today,
                marked = state.markedDays,
                onSelect = onSelect,
            )

            // A rule under the grid rather than a card around the list. The grid
            // is the page; what follows is a caption to whichever day is lit.
            Spacer(Modifier.height(8.dp))

            DayList(
                state = state,
                today = today,
                onEditEvent = onEditEvent,
                onOpenContact = onOpenContact,
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp)
                Spacer(Modifier.width(10.dp))
            }

            state.error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                // A failure has to offer a way out of itself. Without this the
                // month is stuck: the screen loads once and the view model
                // outlives it, so a single bad read left an empty grid that no
                // amount of reopening the calendar would refill.
                TextButton(onClick = onRetry) { Text("Try again") }
            }

            Spacer(Modifier.weight(1f))

            FilledTonalIconButton(onClick = onAdd, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Add, contentDescription = "Add an event")
            }
        }
    }
}

@Composable
private fun WeekdayHeader() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        WEEKDAY_INITIALS.forEach { initial ->
            Text(
                initial,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * Seven columns of squares, built from plain rows.
 *
 * Not a `LazyVerticalGrid`: this one is inside a scrolling column, where a lazy
 * grid has no bounded height and either crashes or has to be given a guessed
 * one. A month is at most forty-two cells, which is not a number worth being
 * lazy about.
 */
@Composable
private fun MonthGridView(
    month: YearMonth,
    selected: String,
    today: String,
    marked: Set<String>,
    onSelect: (String) -> Unit,
) {
    val cells = monthCells(month)

    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { cell ->
                    DayCell(
                        cell = cell,
                        isSelected = cell.date != null && cell.date == selected,
                        isToday = cell.date != null && cell.date == today,
                        hasSomething = cell.date != null && cell.date in marked,
                        onSelect = onSelect,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    cell: MonthCell,
    isSelected: Boolean,
    isToday: Boolean,
    hasSomething: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .aspectRatio(1f)
            .then(
                if (cell.date != null) Modifier.clickable { onSelect(cell.date) } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (cell.dayOfMonth == null) return@Box

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(34.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isSelected -> MaterialTheme.colorScheme.primary
                            // Today is marked even when it is not the day being
                            // read, because losing track of where "now" is in a
                            // month you have paged into is the easiest way to
                            // misread a calendar.
                            isToday -> MaterialTheme.colorScheme.surfaceContainerHighest
                            else -> MaterialTheme.colorScheme.background
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    cell.dayOfMonth.toString(),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isToday || isSelected) FontWeight.SemiBold else null,
                    color =
                        when {
                            isSelected -> MaterialTheme.colorScheme.onPrimary
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                )
            }

            // One dot, however much is on the day. A count would turn a
            // calendar into a chart, and the list below already says what.
            Box(
                Modifier.padding(top = 3.dp)
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(
                        if (!hasSomething) MaterialTheme.colorScheme.background
                        else if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.tertiary
                    )
            )
        }
    }
}

/** Whatever falls on the selected day, or a line saying that nothing does. */
@Composable
private fun DayList(
    state: CalendarUiState,
    today: String,
    onEditEvent: (EventOccurrence) -> Unit,
    onOpenContact: (String) -> Unit,
) {
    val items = state.itemsOn(state.selected)

    Text(
        if (state.selected == today) "Today" else dayLabel(state.selected),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
    )

    if (items.isEmpty()) {
        Text(
            // Not phrased as a problem. Most days in a life are empty ones, and
            // an empty day should read as calm rather than as a failure to have
            // filled it.
            if (state.loadedOnce) "Nothing on." else "Loading…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
        return
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { item ->
            when (item) {
                is DayItem.Event -> EventRow(item.event, onClick = { onEditEvent(item.event) })
                is DayItem.Person ->
                    OccasionRow(
                        item.occasion,
                        onClick = { onOpenContact(item.occasion.contactId) },
                    )
            }
        }
    }

    Spacer(Modifier.height(20.dp))
}

@Composable
private fun EventRow(event: EventOccurrence, onClick: () -> Unit) {
    DayCard(onClick = onClick) {
        Text(
            event.title,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        val detail =
            listOfNotNull(
                    timeLabel(event.startsAtMinutes)?.let { start ->
                        val end = timeLabel(event.endsAtMinutes)
                        if (end == null) start else "$start – $end"
                    } ?: "All day",
                    event.location?.takeIf { it.isNotBlank() },
                    if (event.repeatsYearly) "every year" else null,
                )
                .joinToString(" · ")

        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun OccasionRow(occasion: Occasion, onClick: () -> Unit) {
    DayCard(onClick = onClick) {
        Text(
            occasion.displayName,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            occasionLine(occasion),
            style = MaterialTheme.typography.bodySmall,
            // The app's "in your favour / good news" colour. A birthday is the
            // one thing on this screen nobody scheduled.
            color = MaterialTheme.colorScheme.tertiary,
        )
    }
}

/**
 * "turns 36", "birthday", or whatever the custom date was labelled.
 *
 * The age is only ever shown when the contact actually gave a birth year — a
 * year-less birthday is stored against a placeholder the server never sends as
 * an age, and inventing one would put a wrong number beside someone's name.
 */
private fun occasionLine(occasion: Occasion): String =
    when (occasion.kind) {
        "birthday" -> occasion.turningAge?.let { "turns $it" } ?: "birthday"
        "anniversary" -> "anniversary"
        else -> occasion.label ?: "anniversary"
    }

@Composable
private fun DayCard(onClick: () -> Unit, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        content()
    }
}
