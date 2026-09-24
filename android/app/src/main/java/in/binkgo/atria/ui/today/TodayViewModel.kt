package `in`.binkgo.atria.ui.today

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.bills.Bill
import `in`.binkgo.atria.bills.BillsRepository
import `in`.binkgo.atria.contacts.Occasion
import `in`.binkgo.atria.contacts.OccasionsRepository
import `in`.binkgo.atria.events.EventOccurrence
import `in`.binkgo.atria.events.EventsRepository
import `in`.binkgo.atria.ledger.BalanceTotal
import `in`.binkgo.atria.ledger.ContactBalance
import `in`.binkgo.atria.ledger.LedgerRepository
import `in`.binkgo.atria.ui.calendar.addDays
import `in`.binkgo.atria.ui.calendar.daysBetween
import `in`.binkgo.atria.ui.contacts.localIsoDate
import `in`.binkgo.atria.vault.ExpiringDocument
import `in`.binkgo.atria.vault.VaultRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the Today tab is showing. */
data class TodayUiState(
    val loading: Boolean = false,
    val today: String = "",
    val occasions: List<Occasion> = emptyList(),
    val events: List<EventOccurrence> = emptyList(),
    val balances: List<ContactBalance> = emptyList(),
    val totals: List<BalanceTotal> = emptyList(),
    val documents: List<ExpiringDocument> = emptyList(),
    /** Overdue bills and the next three days, using the phone's local date. */
    val bills: List<Bill> = emptyList(),
    val loadedOnce: Boolean = false,
    val error: String? = null,
) {
    val todayOccasions: List<Occasion>
        get() = occasions.filter { it.daysAway == 0 }

    val upcoming: List<Occasion>
        get() = occasions.filter { it.daysAway > 0 }.sortedBy { it.daysAway }

    /**
     * Whatever is written in the diary for today.
     *
     * All-day things first, then by start time — the same order the calendar's
     * own day list uses, so the two screens never disagree about what comes
     * first on the same day.
     */
    val todayEvents: List<EventOccurrence>
        get() = eventsOn(today).sortedWith(compareBy({ it.startsAtMinutes ?: -1 }, { it.title }))

    /**
     * Events in the fortnight ahead, each paired with how far off it is.
     *
     * Carried as a pair rather than as a bare list because the section below
     * groups by [Occasion.daysAway], and an event has no such field — the
     * server sends it a date, and only the phone knows what today is.
     */
    fun upcomingEvents(): List<Pair<Int, EventOccurrence>> =
        events
            .mapNotNull { event ->
                val away = daysBetween(today, event.date) ?: return@mapNotNull null
                if (away <= 0) null else away to event
            }
            .sortedWith(compareBy({ it.first }, { it.second.startsAtMinutes ?: -1 }))

    private fun eventsOn(date: String): List<EventOccurrence> =
        events.filter { it.date == date }

    val owedToYou: List<ContactBalance>
        get() = balances.filter { it.balanceMinor > 0 }.sortedByDescending { it.balanceMinor }

    val owedByYou: List<ContactBalance>
        get() = balances.filter { it.balanceMinor < 0 }.sortedBy { it.balanceMinor }

    /**
     * Only true once the server has actually answered. An outage must never be
     * able to render as a calm, empty day.
     */
    val isEmpty: Boolean
        get() =
            loadedOnce &&
                error == null &&
                occasions.isEmpty() &&
                events.isEmpty() &&
                balances.isEmpty() &&
                bills.isEmpty() &&
                documents.isEmpty()
}

/**
 * What is in the diary, whose birthday it is, and who owes whom.
 *
 * These and upcoming bills are fetched concurrently and applied in one update: they are a
 * single glance at a single screen, and staggering them would make the page
 * jump under the reader for no reason.
 *
 * Events are read here as well as in the calendar rather than shared through
 * one store. The two ask different questions — this one wants the fortnight
 * ahead, the calendar wants whichever month is on screen — and a cache serving
 * both would have to be invalidated by the one that writes, which is the
 * calendar, for the benefit of the one that does not.
 */
class TodayViewModel(application: Application) : AndroidViewModel(application) {
    private val api = AppGraph.api(application)
    private val occasions = OccasionsRepository(api)
    private val events = EventsRepository(api)
    private val ledger = LedgerRepository(api)
    private val vault = VaultRepository(api)
    private val billsRepo = BillsRepository(api)

    private val _state = MutableStateFlow(TodayUiState())
    val state: StateFlow<TodayUiState> = _state.asStateFlow()
    private var refreshJob: Job? = null
    private var ownerKey: String? = null

    /** A new session must not display the previous account's cached bills or contacts. */
    fun resetForAccount(key: String?) {
        if (key == ownerKey) return
        ownerKey = key
        refreshJob?.cancel()
        _state.value = TodayUiState()
        if (key != null) refresh()
    }

    /**
     * [TodayUiState.today] is the *device's* local date, computed here and sent
     * to the server rather than left to the server's own clock.
     *
     * Only the phone knows which timezone its owner is standing in. The server
     * runs in UTC, so for a good part of every day its idea of "today" is the
     * wrong date for the user — and a birthday reminder that arrives a day late
     * is not a slightly degraded feature, it is the whole feature failing. So
     * the date is a parameter, never an assumption.
     *
     * It is recomputed on every refresh, which is also what makes the screen
     * correct after midnight without a relaunch.
     */
    fun refresh() {
        // A completed payment invalidates an in-flight read too. Restart it
        // rather than losing the refresh and leaving the paid bill on Today.
        refreshJob?.cancel()

        val today = localIsoDate()
        _state.update { it.copy(loading = true, today = today, error = null) }

        refreshJob = viewModelScope.launch {
            val occasionsCall = async { occasions.upcoming(days = HORIZON_DAYS, today = today) }
            // The same fortnight the birthdays cover, so the two halves of
            // "what's coming up" never end on different days.
            val eventsCall =
                async { events.between(today, addDays(today, HORIZON_DAYS) ?: today) }
            val balancesCall = async { ledger.balances() }
            val documentsCall = async { vault.expiring(today, within = DOCUMENTS_WINDOW_DAYS) }
            val billsCall = async { billsRepo.due(today, within = BILL_DAYS) }

            val upcoming = occasionsCall.await()
            val diary = eventsCall.await()
            val balances = balancesCall.await()
            val documents = documentsCall.await()
            val dueBills = billsCall.await()

            _state.update {
                // Null from either repository means the call failed, not that
                // there is nothing on. "Nothing today" is a real and pleasant
                // answer, and an outage is not allowed to impersonate it.
                if (upcoming == null && diary == null && balances == null && documents == null && dueBills == null) {
                    it.copy(loading = false, loadedOnce = true, error = "Couldn't reach Atria")
                } else {
                    it.copy(
                        // A half-answer is still worth showing: the balances
                        // failing should not blank out a birthday.
                        occasions = upcoming ?: it.occasions,
                        events = diary ?: it.events,
                        balances = balances?.balances ?: it.balances,
                        totals = balances?.totals ?: it.totals,
                        documents = documents?.documents ?: it.documents,
                        bills = dueBills ?: it.bills,
                        loading = false,
                        loadedOnce = true,
                        error =
                            if (upcoming == null || diary == null || balances == null || documents == null || dueBills == null) {
                                "Some of this is out of date"
                            } else {
                                null
                            },
                    )
                }
            }
        }
    }

    private companion object {
        /**
         * How far ahead this tab looks.
         *
         * A fortnight, matching what the section is called. Long enough that a
         * birthday cannot arrive unannounced, short enough that the list stays
         * a glance rather than a diary — the calendar is where you go to read
         * further out.
         */
        const val HORIZON_DAYS = 14
        const val BILL_DAYS = 3
        /** Expired, and expiring within a month: the ones worth a glance on the front door. */
        const val DOCUMENTS_WINDOW_DAYS = 30
    }
}
