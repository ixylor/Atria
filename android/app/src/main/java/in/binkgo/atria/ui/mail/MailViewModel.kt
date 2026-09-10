package `in`.binkgo.atria.ui.mail

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.mail.MailAccount
import `in`.binkgo.atria.mail.MailDetail
import `in`.binkgo.atria.mail.MailRepository
import `in`.binkgo.atria.mail.MailSummary
import `in`.binkgo.atria.mail.MailSyncScheduler
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which slice of the mailbox is on screen. */
enum class MailView {
    /**
     * The default. Sends no importance parameter at all, which the server
     * reads as High and Medium plus anything it has not classified yet — so
     * mail that arrived a minute ago is never invisible while the classifier
     * catches up.
     */
    Smart,
    Unread,
    Everything,
}

data class MailUiState(
    val messages: List<MailSummary> = emptyList(),
    val accounts: List<MailAccount> = emptyList(),
    val view: MailView = MailView.Smart,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val nextCursor: String? = null,
    val error: String? = null,
    val open: MailDetail? = null,
    val openLoading: Boolean = false,
) {
    /** No mailbox has ever been connected, which needs the web app to fix. */
    val needsAccount: Boolean
        get() = !loading && accounts.isEmpty() && error == null

    val needsReconnect: Boolean
        get() = accounts.any { it.status == "reauth_required" }
}

/**
 * The inbox.
 *
 * Reads come straight from the server rather than from a local cache. Atria's
 * phone client has no offline story anywhere else either, and half a mailbox
 * mirrored into a second store is a synchronisation problem this feature does
 * not need — the server already holds every message, and the list endpoint is
 * one indexed query.
 *
 * Writing is the exception: marking read updates the row on screen before the
 * request finishes, because the alternative is a list that ignores a tap for
 * as long as the network takes.
 */
class MailViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = MailRepository(AppGraph.api(application))

    private val _state = MutableStateFlow(MailUiState())
    val state: StateFlow<MailUiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    /** Called when the tab is first shown; does nothing on later visits. */
    fun loadOnce() {
        if (_state.value.messages.isNotEmpty() || _state.value.loading) return
        refresh(initial = true)
    }

    fun setView(view: MailView) {
        if (view == _state.value.view) return
        _state.update { it.copy(view = view) }
        refresh(initial = true)
    }

    /**
     * Pull-to-refresh: reads what the server has now, and asks the worker to
     * go and fetch more in the background.
     *
     * The sync is not awaited. A first-connect backfill can be thousands of
     * messages, and holding a spinner until it finished would make the gesture
     * feel broken; WorkManager runs it, and the next refresh shows whatever
     * has landed since.
     */
    fun refresh(initial: Boolean = false, requestSync: Boolean = false) {
        loadJob?.cancel()

        _state.update {
            it.copy(loading = initial, refreshing = !initial, error = null)
        }

        if (requestSync) MailSyncScheduler.syncNow(getApplication())

        loadJob =
            viewModelScope.launch {
                val page = repo.messages(importance = importanceFor(_state.value.view),
                    unreadOnly = _state.value.view == MailView.Unread)
                val accounts = repo.accounts()

                _state.update {
                    if (page == null) {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            // Only when there is nothing to show. Replacing a
                            // readable list with an error banner because one
                            // refresh failed loses more than it explains.
                            error = if (it.messages.isEmpty()) "Couldn't reach Atria" else null,
                        )
                    } else {
                        it.copy(
                            messages = page.messages,
                            nextCursor = page.nextCursor,
                            accounts = accounts ?: it.accounts,
                            loading = false,
                            refreshing = false,
                            error = null,
                        )
                    }
                }
            }
    }

    fun loadMore() {
        val cursor = _state.value.nextCursor ?: return
        if (_state.value.loadingMore) return

        _state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            val page =
                repo.messages(
                    importance = importanceFor(_state.value.view),
                    unreadOnly = _state.value.view == MailView.Unread,
                    cursor = cursor,
                )

            _state.update {
                if (page == null) it.copy(loadingMore = false)
                else
                    it.copy(
                        messages = it.messages + page.messages,
                        nextCursor = page.nextCursor,
                        loadingMore = false,
                    )
            }
        }
    }

    fun open(id: String) {
        _state.update { it.copy(openLoading = true) }

        viewModelScope.launch {
            val detail = repo.detail(id)
            _state.update { it.copy(open = detail, openLoading = false) }

            // Opening is what marks a message read, as in every mail client.
            if (detail != null && !detail.isRead) markRead(id, true)
        }
    }

    fun close() = _state.update { it.copy(open = null) }

    /**
     * Updates the row first and tells the server after.
     *
     * If the request fails the two disagree until the next refresh, which is a
     * better outcome than a list that appears to ignore the tap. The server
     * pushes the same change on to Gmail.
     */
    fun markRead(id: String, isRead: Boolean) {
        _state.update { current ->
            current.copy(
                messages = current.messages.map { if (it.id == id) it.copy(isRead = isRead) else it },
                open = current.open?.let { if (it.id == id) it.copy(isRead = isRead) else it },
            )
        }

        viewModelScope.launch { repo.setRead(id, isRead) }
    }

    /**
     * Reads just the connected mailboxes.
     *
     * Separate from [refresh] because the Settings tab needs the account list
     * and nothing else — fetching a page of mail to draw a row saying
     * "owner@example.com" would be a wasted request every time that tab is
     * opened.
     */
    fun loadAccounts() {
        viewModelScope.launch {
            val accounts = repo.accounts() ?: return@launch
            _state.update { it.copy(accounts = accounts) }
        }
    }

    /** Where Settings sends the browser to connect a mailbox. */
    fun connectUrl(syncWindowDays: Int?): String = repo.connectUrl(syncWindowDays)

    /**
     * Disconnects a mailbox.
     *
     * The messages already synced are kept — that is the server's decision,
     * documented on the endpoint — so this removes the connection, not the
     * archive. The list is re-read afterwards rather than edited in place,
     * because the server is what decides whether the row is gone.
     */
    fun disconnect(accountId: String) {
        viewModelScope.launch {
            repo.disconnect(accountId)
            loadAccounts()
            refresh()
        }
    }

    private fun importanceFor(view: MailView): String? =
        when (view) {
            // Both of these want every band; Unread narrows by read state
            // instead, which is a different parameter.
            MailView.Everything, MailView.Unread -> "all"
            MailView.Smart -> null
        }
}
