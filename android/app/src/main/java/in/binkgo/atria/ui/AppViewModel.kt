package `in`.binkgo.atria.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.auth.LoginPoll
import `in`.binkgo.atria.auth.SessionRepository
import `in`.binkgo.atria.auth.SignedInUser
import `in`.binkgo.atria.auth.TelegramLoginRepository
import `in`.binkgo.atria.backup.BackupScheduler
import `in`.binkgo.atria.drive.ManifestRepository
import `in`.binkgo.atria.drive.ManifestSummary
import `in`.binkgo.atria.drive.OnboardingRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface AppUiState {
    data object Loading : AppUiState

    data class SignedOut(val notice: String? = null) : AppUiState

    /**
     * Sign-in tapped, `/telegram/start` in flight. Its own state because that
     * call crosses the network: without it the button sits dead with no sign
     * the tap registered, which reads as a broken app rather than a slow one.
     */
    data object Connecting : AppUiState

    /** The deep link has been opened; polling is running. */
    data class AwaitingTelegram(val deepLink: String) : AppUiState

    /**
     * Signed in, but no Telegram channel chosen yet, so there is nowhere to
     * put a file.
     *
     * A state of its own rather than a flag on [Drive]: showing the gallery
     * with every backup button rejected would teach the user the app is
     * broken. Onboarding is the only thing to do here, so it is the only
     * thing on screen.
     */
    data object NeedsOnboarding : AppUiState

    data class Drive(val summary: ManifestSummary, val user: SignedInUser? = null) : AppUiState

    data class Unreachable(val serverUrl: String) : AppUiState
}

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val api = AppGraph.api(application)
    private val session = SessionRepository(api)
    private val login = TelegramLoginRepository(api)
    private val manifest = ManifestRepository(api)
    private val onboarding = OnboardingRepository(api)

    private val _state = MutableStateFlow<AppUiState>(AppUiState.Loading)
    val state: StateFlow<AppUiState> = _state.asStateFlow()

    /** Set when the deep link should be opened; the screen consumes and clears it. */
    private val _openLink = MutableStateFlow<String?>(null)
    val openLink: StateFlow<String?> = _openLink.asStateFlow()

    /**
     * True while the storage figures are being re-read by a pull.
     *
     * Its own flow rather than a field on [AppUiState], because that type is a
     * sealed set of *destinations* — signed out, onboarding, drive — and adding
     * a transient spinner flag to it would mean every branch carrying a value
     * only one of them can use.
     */
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private var pollJob: Job? = null

    init {
        restore()
    }

    /**
     * Re-reads what the server is holding, without tearing the screen down.
     *
     * Deliberately not [restore]: that drops to [AppUiState.Loading] first,
     * which is right when deciding where to send someone and wrong for a pull
     * on a page they are already reading — the whole app would blink.
     *
     * A failed read leaves the old figures in place. They were true a moment
     * ago, and replacing a real number with an error because the network
     * flickered is a worse answer than a slightly stale one.
     */
    fun refreshSummary() {
        if (_state.value !is AppUiState.Drive || _refreshing.value) return

        _refreshing.value = true
        viewModelScope.launch {
            val summary = manifest.summary()
            val current = _state.value
            if (summary != null && current is AppUiState.Drive) {
                _state.value = current.copy(summary = summary)
            }
            _refreshing.value = false
        }
    }

    /** Decides the start destination. Also the Retry action. */
    fun restore() {
        viewModelScope.launch {
            _state.value = AppUiState.Loading
            val user = session.current()
            if (user == null) _state.value = AppUiState.SignedOut() else loadDrive(user)
        }
    }

    /**
     * Ends the session and hands the device back.
     *
     * Order matters. Outstanding backup work is stopped and discarded *before*
     * the session goes, because a worker that outlived the sign-out would keep
     * uploading this account's photos — and once the next person signs in, it
     * would upload them into their Atria instead.
     *
     * The local half never depends on the server call succeeding. Being unable
     * to reach the server must not trap someone in an account on their own
     * phone.
     */
    fun signOut() {
        pollJob?.cancel()
        viewModelScope.launch {
            _state.value = AppUiState.Loading

            BackupScheduler.cancel(getApplication())
            AppGraph.backupQueue(getApplication()).clearPending()
            AppGraph.backupProgress().clear()

            session.signOut()
            api.clearCookies()

            _state.value = AppUiState.SignedOut()
        }
    }

    fun signIn() {
        // Tapping twice must not leave two pollers racing over two nonces.
        pollJob?.cancel()
        pollJob =
            viewModelScope.launch {
                // Before the call, not after: `start()` is a network round trip.
                _state.value = AppUiState.Connecting
                val started = login.start()
                if (started == null) {
                    _state.value = AppUiState.Unreachable(api.baseUrl)
                    return@launch
                }

                _state.value = AppUiState.AwaitingTelegram(started.url)
                _openLink.value = started.url

                login.poll(started.nonce).collect { poll ->
                    when (poll) {
                        LoginPoll.Ok -> loadDrive()
                        LoginPoll.Expired ->
                            _state.value = AppUiState.SignedOut("That link expired. Try again.")
                        // Pending and Failed both mean "keep waiting": a
                        // transient 500 must not throw the user back to the
                        // sign-in button mid-login.
                        LoginPoll.Pending,
                        is LoginPoll.Failed -> Unit
                    }
                }
            }
    }

    fun linkOpened() {
        _openLink.value = null
    }

    fun linkCouldNotOpen() {
        pollJob?.cancel()
        _state.value = AppUiState.SignedOut("Could not open Telegram on this device.")
    }

    /**
     * Leaves onboarding for the drive itself.
     *
     * Re-asks the server rather than taking the screen's word for it, so a
     * selection that did not actually stick surfaces here instead of as a
     * gallery where every upload is refused.
     */
    fun onboardingFinished() {
        viewModelScope.launch {
            _state.value = AppUiState.Loading
            loadDrive()
        }
    }

    /**
     * [user] is passed in when the caller has just fetched it, so the common
     * path does not ask the server who we are twice. After a fresh login there
     * is nothing to pass, so it is looked up here.
     */
    private suspend fun loadDrive(user: SignedInUser? = null) {
        val resolved = user ?: session.current()

        // Only a definite yes diverts. Null means the question could not be
        // asked, and treating that as "onboarding is owed" would wall the whole
        // app off behind one flaky call; the upload's own `onboarding-required`
        // refusal is the backstop if this guesses wrong.
        if (onboarding.needsOnboarding() == true) {
            _state.value = AppUiState.NeedsOnboarding
            return
        }

        val summary = manifest.summary()
        _state.value =
            if (summary == null) AppUiState.Unreachable(api.baseUrl)
            else AppUiState.Drive(summary, resolved)
    }
}
