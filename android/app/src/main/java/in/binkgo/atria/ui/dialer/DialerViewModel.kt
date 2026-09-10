package `in`.binkgo.atria.ui.dialer

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.contacts.ContactSummary
import `in`.binkgo.atria.contacts.ContactsRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DialerUiState(
    val query: String = "",
    val results: List<ContactSummary> = emptyList(),
    /**
     * True from the keystroke, not from the request.
     *
     * It covers the debounce as well as the round trip, which is what stops
     * "no one matches" appearing for a third of a second after every letter —
     * a search that keeps flashing a wrong answer is worse than a slow one.
     */
    val searching: Boolean = false,
    val error: String? = null,
) {
    /** Only when the server actually answered with nothing. */
    val isEmpty: Boolean
        get() = query.isNotBlank() && !searching && error == null && results.isEmpty()
}

/** How long after the last keypress the search goes out. */
private const val SEARCH_DEBOUNCE_MS = 250L

/**
 * The dialer's search.
 *
 * It searches **Atria's** contacts rather than the phone's, for the same reason
 * the People tab does: that is the address book this app owns, it needs no
 * `READ_CONTACTS` permission to read, and a dialer that found people the People
 * tab could not would be two address books wearing one app.
 *
 * `/api/contacts?q=` already matches a name, an organisation and every stored
 * field value, so one request covers "asha" and "555" alike and there is no
 * client-side matching to keep in step with the server's. The one thing it
 * cannot do is match across the punctuation inside a stored number — typing
 * `9876543210` misses a contact saved as `+91 98765 43210`, because the
 * comparison is a plain substring on the text as stored. Typing the digits as
 * they were written, or any run of them, finds it; fixing the general case
 * means a normalised column on the server, not a workaround here.
 */
class DialerViewModel(application: Application) : AndroidViewModel(application) {
    private val contacts = ContactsRepository(AppGraph.api(application))

    private val _state = MutableStateFlow(DialerUiState())
    val state: StateFlow<DialerUiState> = _state.asStateFlow()

    private var searchJob: Job? = null

    /** A keypad press. `onQueryChange` is the same thing from the soft keyboard. */
    fun press(key: Char) = setQuery(_state.value.query + key)

    fun backspace() {
        val query = _state.value.query
        if (query.isNotEmpty()) setQuery(query.dropLast(1))
    }

    fun clear() = setQuery("")

    fun setQuery(next: String) {
        searchJob?.cancel()

        if (next.isBlank()) {
            // Cleared rather than left showing: results under an empty box
            // belong to a number the user has just deleted, and tapping one
            // would call someone they were in the middle of un-choosing.
            _state.update {
                it.copy(query = next, results = emptyList(), searching = false, error = null)
            }
            return
        }

        _state.update { it.copy(query = next, searching = true, error = null) }
        searchJob =
            viewModelScope.launch {
                delay(SEARCH_DEBOUNCE_MS)
                runSearch(next)
            }
    }

    fun retry() {
        val query = _state.value.query
        if (query.isBlank()) return

        searchJob?.cancel()
        _state.update { it.copy(searching = true, error = null) }
        searchJob = viewModelScope.launch { runSearch(query) }
    }

    /**
     * Deliberately the first page only, and no paging behind it.
     *
     * Someone dialling reaches for one of the first few matches or types
     * another digit; a dialer that pages is a dialer nobody scrolls.
     */
    private suspend fun runSearch(query: String) {
        val page = contacts.list(query = query)

        _state.update {
            // The query moved on while this was in flight, so this answer is
            // about something the user has already stopped typing.
            if (it.query != query) return@update it

            if (page == null) {
                it.copy(searching = false, error = "Couldn't reach Atria")
            } else {
                it.copy(
                    results = rankForCalling(page.contacts, query),
                    searching = false,
                    error = null,
                )
            }
        }
    }
}
