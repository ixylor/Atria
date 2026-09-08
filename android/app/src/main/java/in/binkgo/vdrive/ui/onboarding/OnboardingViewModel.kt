package `in`.binkgo.vdrive.ui.onboarding

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.vdrive.AppGraph
import `in`.binkgo.vdrive.drive.ClaimResult
import `in`.binkgo.vdrive.drive.OnboardingChannel
import `in`.binkgo.vdrive.drive.OnboardingRepository
import `in`.binkgo.vdrive.drive.SelectResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OnboardingUiState(
    val channels: List<OnboardingChannel> = emptyList(),
    val refreshing: Boolean = true,
    /** Set while a channel is being claimed or selected; the id when it is a selection. */
    val busyChannelId: String? = null,
    val claiming: Boolean = false,
    /**
     * A whole sentence a person can act on, or null.
     *
     * Deliberately not an error type: the screen shows this verbatim, and
     * every value is written here so no slug or status code can leak into it.
     */
    val message: String? = null,
    /** The user has a channel; the host should hand back to the drive. */
    val finished: Boolean = false,
) {
    /** True only once we have actually looked, so the empty state cannot flash on entry. */
    val showEmptyState: Boolean
        get() = !refreshing && channels.isEmpty()
}

/**
 * Drives the channel-picking screen.
 *
 * The refresh button is the centre of this: a bot cannot ask Telegram which
 * channels it belongs to, so the only way a channel ever appears in the list
 * is the user adding the bot to it and the server hearing about it. Nothing
 * here can find a channel on the user's behalf.
 */
class OnboardingViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = OnboardingRepository(AppGraph.api(application))

    private val _state = MutableStateFlow(OnboardingUiState())
    val state: StateFlow<OnboardingUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(refreshing = true, message = null) }
            val channels = repository.channels()
            _state.update {
                it.copy(
                    refreshing = false,
                    // Keep what we already showed on a failed refresh. Emptying
                    // the list would tell the user their channel had gone away.
                    channels = channels ?: it.channels,
                    message = if (channels == null) UNREACHABLE else null,
                )
            }
        }
    }

    fun select(channel: OnboardingChannel) {
        if (_state.value.busyChannelId != null) return
        viewModelScope.launch {
            _state.update { it.copy(busyChannelId = channel.id, message = null) }
            finish(repository.select(channel.id))
        }
    }

    /** [chat] is raw user input: an `@username` or a `-100…` id. */
    fun claim(chat: String) {
        if (chat.isBlank() || _state.value.claiming) return
        viewModelScope.launch {
            _state.update { it.copy(claiming = true, message = null) }

            when (val claimed = repository.claim(chat)) {
                // Claiming and choosing are one intention as far as the user is
                // concerned — they typed in the channel they want. Making them
                // then pick it out of a list would be asking the same question
                // twice.
                is ClaimResult.Claimed -> {
                    _state.update { it.copy(busyChannelId = claimed.channel.id) }
                    finish(repository.select(claimed.channel.id))
                }
                ClaimResult.NotAChannel ->
                    fail(
                        "That is not a channel. Create a channel in Telegram, then add the " +
                            "bot to it."
                    )
                ClaimResult.BotNotAdmin -> fail("Add the bot as an admin of that channel first")
                ClaimResult.AlreadyClaimed ->
                    fail("Another account already backs up to that channel. Pick a different one.")
                ClaimResult.TelegramUnreachable ->
                    fail("Telegram did not answer. Try that again in a moment.")
                ClaimResult.Unavailable -> fail(UNREACHABLE)
            }
        }
    }

    private fun finish(result: SelectResult) {
        when (result) {
            SelectResult.Selected ->
                _state.update {
                    it.copy(finished = true, claiming = false, busyChannelId = null, message = null)
                }
            // The list the user picked from is stale, so the honest fix is to
            // go and look again rather than to report a dead end.
            SelectResult.NotFound -> {
                fail("That channel is no longer there. Refresh and pick again.")
                refresh()
            }
            SelectResult.Unavailable -> fail(UNREACHABLE)
        }
    }

    private fun fail(message: String) {
        _state.update { it.copy(claiming = false, busyChannelId = null, message = message) }
    }
}

private const val UNREACHABLE = "Could not reach v-drive. Check your connection and try again."
