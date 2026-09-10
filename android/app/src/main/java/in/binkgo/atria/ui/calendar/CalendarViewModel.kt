package `in`.binkgo.atria.ui.calendar

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.contacts.Occasion
import `in`.binkgo.atria.contacts.OccasionsRepository
import `in`.binkgo.atria.events.EventInput
import `in`.binkgo.atria.events.EventOccurrence
import `in`.binkgo.atria.events.EventsRepository
import `in`.binkgo.atria.ui.contacts.localIsoDate
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * One line in a day.
 *
 * Two kinds, deliberately not flattened into one. An event is a row the owner
 * created and may edit or delete here; an occasion is derived from a contact's
 * birthday and is only editable on that contact. Collapsing them would mean the
 * day list offering to delete a birthday, which would either lie or quietly
 * delete a person's date of birth.
 */
sealed interface DayItem {
    val sortKey: Int

    data class Event(val event: EventOccurrence) : DayItem {
        // All-day things first, then by start time. `-1` rather than 0 so an
        // all-day event still sorts above one at midnight.
        override val sortKey: Int
            get() = event.startsAtMinutes ?: -1
    }

    data class Person(val occasion: Occasion) : DayItem {
        /** Birthdays sit with the all-day events, because that is what they are. */
        override val sortKey: Int
            get() = -1
    }
}

data class CalendarUiState(
    val month: YearMonth,
    /** The day whose list is shown under the grid. Always inside [month]. */
    val selected: String,
    val events: List<EventOccurrence> = emptyList(),
    val occasions: List<Occasion> = emptyList(),
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    /**
     * Set when a read failed. Kept apart from an empty month for the reason the
     * whole app keeps them apart: a diary that cannot be reached must never
     * render as a diary with nothing in it.
     */
    val error: String? = null,
    val saving: Boolean = false,
    val message: String? = null,
    /** The event being added or edited, or null when no sheet is open. */
    val editing: EventDraft? = null,
) {
    /** Every day with anything on it, for the dots under the numbers. */
    val markedDays: Set<String>
        get() = events.map { it.date }.toSet() + occasions.map { it.date }.toSet()

    fun itemsOn(date: String): List<DayItem> =
        (events.filter { it.date == date }.map { DayItem.Event(it) } +
                occasions.filter { it.date == date }.map { DayItem.Person(it) })
            .sortedWith(compareBy({ it.sortKey }, { titleOf(it) }))

    private fun titleOf(item: DayItem): String =
        when (item) {
            is DayItem.Event -> item.event.title
            is DayItem.Person -> item.occasion.displayName
        }
}

/**
 * A half-typed event.
 *
 * Times are held as nullable minutes rather than as text, so the only place a
 * "7:3" can exist is inside the picker that produced it. [id] is null for
 * something being created and set for something being changed, which is the one
 * bit that decides POST from PATCH.
 */
data class EventDraft(
    val id: String? = null,
    val title: String = "",
    val date: String,
    val startsAtMinutes: Int? = null,
    val endsAtMinutes: Int? = null,
    val repeatsYearly: Boolean = false,
    val location: String = "",
    val notes: String = "",
) {
    val isNew: Boolean
        get() = id == null

    val canSave: Boolean
        get() = title.isNotBlank()
}

/**
 * The month on screen, and everything that happens in it.
 *
 * Events and occasions are fetched together and merged here rather than being
 * merged on the server. They are genuinely different things with different
 * owners — one is a row in `event`, the other is computed from a contact's
 * birthday — and an endpoint that returned both would have to invent a shape
 * that is neither.
 */
class CalendarViewModel(application: Application) : AndroidViewModel(application) {
    private val api = AppGraph.api(application)
    private val events = EventsRepository(api)
    private val occasions = OccasionsRepository(api)

    private val _state =
        MutableStateFlow(
            // Opens on this month, on today. Anything else would make the first
            // thing the screen says be a date nobody asked about.
            CalendarUiState(
                month = YearMonth.of(localIsoDate()) ?: YearMonth(2026, 1),
                selected = localIsoDate(),
            )
        )
    val state: StateFlow<CalendarUiState> = _state.asStateFlow()

    fun refresh() {
        val month = _state.value.month
        _state.update { it.copy(loading = true, error = null) }

        viewModelScope.launch {
            val today = localIsoDate()

            // Fired together and awaited together: they are independent reads,
            // and a birthday failing must not cost the month's events.
            val eventsAsync = async { events.between(month.firstDay(), month.lastDay()) }
            val occasionsAsync = async { occasionsIn(month, today) }

            val loadedEvents = eventsAsync.await()
            val loadedOccasions = occasionsAsync.await()

            _state.update {
                // The month may have been paged while this was in flight, in
                // which case this answer describes a grid nobody is looking at.
                if (it.month != month) return@update it

                it.copy(
                    events = loadedEvents ?: it.events,
                    occasions = loadedOccasions ?: it.occasions,
                    loading = false,
                    loadedOnce = true,
                    // Only the events read decides the error. Occasions are a
                    // second, softer source — a month showing its events with
                    // no birthdays is worth more than an error over both.
                    error = if (loadedEvents == null) "Couldn't reach Atria" else null,
                )
            }
        }
    }

    /**
     * Birthdays and anniversaries falling in this month.
     *
     * `/api/occasions` answers forward from a given day for a number of days,
     * which is a window this screen has to construct: the month may be next
     * March, and the endpoint has no way to be asked about it directly.
     *
     * A month that has already ended returns an empty list rather than a failed
     * read. Nothing is wrong — the endpoint simply cannot look backwards, and
     * reporting that as an outage would put an error on every page back through
     * the year.
     */
    private suspend fun occasionsIn(month: YearMonth, today: String): List<Occasion>? {
        val reach = daysBetween(today, month.lastDay()) ?: return null
        if (reach < 0) return emptyList()

        val first = month.firstDay()
        val last = month.lastDay()

        return occasions
            .upcoming(days = reach.coerceAtMost(MAX_OCCASION_REACH_DAYS), today = today)
            ?.filter { it.date >= first && it.date <= last }
    }

    /** Pages the grid and reloads, keeping the day-of-month the user was looking at. */
    fun showMonth(month: YearMonth) {
        _state.update {
            val day = it.selected.substring(8, 10).toIntOrNull() ?: 1
            it.copy(
                month = month,
                // Clamped, so paging from the 31st into a short month lands on
                // its last day rather than on a date that does not exist.
                selected = isoDate(month.year, month.month, day.coerceAtMost(month.daysIn())),
                // Dropped rather than kept: last month's events under this
                // month's grid would put dots on the wrong days.
                events = emptyList(),
                occasions = emptyList(),
            )
        }
        refresh()
    }

    fun nextMonth() = showMonth(_state.value.month.next())

    fun previousMonth() = showMonth(_state.value.month.previous())

    fun select(date: String) = _state.update { it.copy(selected = date) }

    /** Back to this month, on today — the way out of having paged somewhere far off. */
    fun goToToday() {
        val today = localIsoDate()
        val month = YearMonth.of(today) ?: return

        _state.update {
            if (it.month == month) it.copy(selected = today)
            else it.copy(month = month, selected = today, events = emptyList(), occasions = emptyList())
        }
        refresh()
    }

    // --- Adding and editing ---------------------------------------------

    fun startCreate() =
        _state.update { it.copy(editing = EventDraft(date = it.selected)) }

    /**
     * Opens an existing event for editing.
     *
     * The draft carries the series' own [EventOccurrence.startsOn], not the
     * occurrence's date: editing the fourth year of a yearly event and saving
     * must not move the whole series onto that year.
     */
    fun startEdit(event: EventOccurrence) {
        _state.update {
            it.copy(
                editing =
                    EventDraft(
                        id = event.id,
                        title = event.title,
                        date = event.startsOn,
                        startsAtMinutes = event.startsAtMinutes,
                        endsAtMinutes = event.endsAtMinutes,
                        repeatsYearly = event.repeatsYearly,
                        location = event.location.orEmpty(),
                        notes = event.notes.orEmpty(),
                    )
            )
        }
    }

    fun updateDraft(draft: EventDraft) = _state.update { it.copy(editing = draft) }

    fun cancelEdit() = _state.update { it.copy(editing = null) }

    fun save() {
        val draft = _state.value.editing ?: return
        if (!draft.canSave || _state.value.saving) return

        _state.update { it.copy(saving = true) }

        viewModelScope.launch {
            val input =
                EventInput(
                    title = draft.title.trim(),
                    notes = draft.notes.trim().ifBlank { null },
                    startsOn = draft.date,
                    startsAtMinutes = draft.startsAtMinutes,
                    // An end time without a start is refused by the server, and
                    // is meaningless anyway — dropped here so a draft that had
                    // a time and lost it cannot be rejected for it.
                    endsAtMinutes = draft.endsAtMinutes.takeIf { draft.startsAtMinutes != null },
                    repeatsYearly = draft.repeatsYearly,
                    location = draft.location.trim().ifBlank { null },
                )

            val saved =
                if (draft.id == null) events.create(input) else events.update(draft.id, input)

            if (saved == null) {
                // The draft is kept. Throwing away a form someone just filled
                // in because the network blinked is unforgivable.
                _state.update { it.copy(saving = false, message = "Couldn't save that") }
                return@launch
            }

            _state.update {
                it.copy(
                    saving = false,
                    editing = null,
                    message = if (draft.id == null) "Added" else "Saved",
                    // Moved to the month the event actually landed in, which is
                    // not necessarily the one on screen: someone can change the
                    // date inside the sheet, and saving into an invisible month
                    // looks exactly like saving nothing.
                    month = YearMonth.of(saved.startsOn) ?: it.month,
                    selected = saved.startsOn,
                )
            }
            refresh()
        }
    }

    fun delete(event: EventOccurrence) {
        if (_state.value.saving) return
        _state.update { it.copy(saving = true) }

        viewModelScope.launch {
            val ok = events.delete(event.id)
            _state.update {
                it.copy(
                    saving = false,
                    message = if (ok) "Deleted" else "Couldn't delete that",
                    editing = if (ok) null else it.editing,
                )
            }
            if (ok) refresh()
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private companion object {
        /**
         * The server clamps its own window at a year, so asking for more is
         * asking for nothing. Matched here so a grid paged far into the future
         * shows no birthdays rather than an error.
         */
        const val MAX_OCCASION_REACH_DAYS = 365
    }
}
