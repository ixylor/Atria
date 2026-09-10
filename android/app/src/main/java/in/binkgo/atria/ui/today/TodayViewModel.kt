package `in`.binkgo.atria.ui.today

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.contacts.Occasion
import `in`.binkgo.atria.contacts.OccasionsRepository
import `in`.binkgo.atria.ledger.BalanceTotal
import `in`.binkgo.atria.ledger.ContactBalance
import `in`.binkgo.atria.ledger.LedgerRepository
import `in`.binkgo.atria.ui.contacts.localIsoDate
import kotlinx.coroutines.async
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
    val balances: List<ContactBalance> = emptyList(),
    val totals: List<BalanceTotal> = emptyList(),
    val loadedOnce: Boolean = false,
    val error: String? = null,
) {
    val todayOccasions: List<Occasion>
        get() = occasions.filter { it.daysAway == 0 }

    val upcoming: List<Occasion>
        get() = occasions.filter { it.daysAway > 0 }.sortedBy { it.daysAway }

    val owedToYou: List<ContactBalance>
        get() = balances.filter { it.balanceMinor > 0 }.sortedByDescending { it.balanceMinor }

    val owedByYou: List<ContactBalance>
        get() = balances.filter { it.balanceMinor < 0 }.sortedBy { it.balanceMinor }

    /**
     * Only true once the server has actually answered. An outage must never be
     * able to render as a calm, empty day.
     */
    val isEmpty: Boolean
        get() = loadedOnce && error == null && occasions.isEmpty() && balances.isEmpty()
}

/**
 * Birthdays coming up, and who owes whom.
 *
 * The two halves are fetched concurrently and applied in one update: they are a
 * single glance at a single screen, and staggering them would make the page
 * jump under the reader for no reason.
 */
class TodayViewModel(application: Application) : AndroidViewModel(application) {
    private val api = AppGraph.api(application)
    private val occasions = OccasionsRepository(api)
    private val ledger = LedgerRepository(api)

    private val _state = MutableStateFlow(TodayUiState())
    val state: StateFlow<TodayUiState> = _state.asStateFlow()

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
        if (_state.value.loading) return

        val today = localIsoDate()
        _state.update { it.copy(loading = true, today = today, error = null) }

        viewModelScope.launch {
            val occasionsCall = async { occasions.upcoming(days = 14, today = today) }
            val balancesCall = async { ledger.balances() }

            val upcoming = occasionsCall.await()
            val balances = balancesCall.await()

            _state.update {
                // Null from either repository means the call failed, not that
                // there is nothing on. "Nothing today" is a real and pleasant
                // answer, and an outage is not allowed to impersonate it.
                if (upcoming == null && balances == null) {
                    it.copy(loading = false, loadedOnce = true, error = "Couldn't reach Atria")
                } else {
                    it.copy(
                        // A half-answer is still worth showing: the balances
                        // failing should not blank out a birthday.
                        occasions = upcoming ?: it.occasions,
                        balances = balances?.balances ?: it.balances,
                        totals = balances?.totals ?: it.totals,
                        loading = false,
                        loadedOnce = true,
                        error = if (upcoming == null || balances == null) "Some of this is out of date" else null,
                    )
                }
            }
        }
    }
}
