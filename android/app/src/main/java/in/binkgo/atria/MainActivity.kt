package `in`.binkgo.atria

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.activity.compose.BackHandler
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.widget.Toast
import `in`.binkgo.atria.contacts.ContactSyncScheduler
import `in`.binkgo.atria.bills.BillNotifications
import `in`.binkgo.atria.contacts.DeviceContacts
import `in`.binkgo.atria.media.LocalMedia
import `in`.binkgo.atria.media.MediaPermissions
import `in`.binkgo.atria.occasions.OccasionScheduler
import `in`.binkgo.atria.ui.contacts.ContactBackupScreen
import `in`.binkgo.atria.ui.contacts.ContactBackupViewModel
import `in`.binkgo.atria.ui.contacts.ContactDetailScreen
import `in`.binkgo.atria.ui.contacts.ContactEditScreen
import `in`.binkgo.atria.ui.contacts.ContactsScreen
import `in`.binkgo.atria.ui.contacts.ContactsViewModel
import `in`.binkgo.atria.ui.contacts.PhotoCropScreen
import `in`.binkgo.atria.ui.calendar.CalendarScreen
import `in`.binkgo.atria.ui.calendar.CalendarViewModel
import `in`.binkgo.atria.ui.calendar.EventEditScreen
import `in`.binkgo.atria.ui.dialer.DialerScreen
import `in`.binkgo.atria.ui.dialer.DialerViewModel
import `in`.binkgo.atria.ui.today.TodayScreen
import `in`.binkgo.atria.ui.today.TodayViewModel
import `in`.binkgo.atria.ui.money.BillDetailScreen
import `in`.binkgo.atria.ui.money.BillFormScreen
import `in`.binkgo.atria.ui.money.MoneyScreen
import `in`.binkgo.atria.ui.money.MoneyViewModel
import `in`.binkgo.atria.ui.money.PayDialog
import `in`.binkgo.atria.ui.gallery.MediaViewer
import `in`.binkgo.atria.ui.AppScreen
import `in`.binkgo.atria.ui.AppUiState
import `in`.binkgo.atria.ui.AppViewModel
import `in`.binkgo.atria.ui.BackupFoldersScreen
import `in`.binkgo.atria.ui.HomeShell
import `in`.binkgo.atria.ui.Tab
import `in`.binkgo.atria.ui.drive.DriveTab
import `in`.binkgo.atria.ui.drive.RemoteGalleryViewModel
import `in`.binkgo.atria.ui.drive.RemoteViewer
import `in`.binkgo.atria.ui.ProfileScreen
import `in`.binkgo.atria.ui.gallery.GalleryScreen
import `in`.binkgo.atria.ui.gallery.GalleryViewModel
import `in`.binkgo.atria.ui.onboarding.OnboardingScreen
import `in`.binkgo.atria.ui.onboarding.OnboardingViewModel
import `in`.binkgo.atria.ui.theme.SystemBarIcons
import `in`.binkgo.atria.ui.theme.AtriaTheme
import `in`.binkgo.atria.ui.wishes.WishScreen
import `in`.binkgo.atria.ui.wishes.WishTarget
import `in`.binkgo.atria.ui.wishes.WishViewModel
import `in`.binkgo.atria.ui.vault.SecureWindow
import `in`.binkgo.atria.ui.vault.VaultDetailScreen
import `in`.binkgo.atria.ui.vault.VaultEntryRow
import `in`.binkgo.atria.ui.vault.VaultFormScreen
import `in`.binkgo.atria.ui.vault.VaultImageViewer
import `in`.binkgo.atria.ui.vault.VaultListScreen
import `in`.binkgo.atria.ui.vault.VaultLockedPane
import `in`.binkgo.atria.ui.vault.VaultViewModel
import `in`.binkgo.atria.vault.VaultFiles
import `in`.binkgo.atria.vault.VaultGate
import `in`.binkgo.atria.vault.VaultScanner
import `in`.binkgo.atria.contacts.ContactsRepository
import `in`.binkgo.atria.wishes.WhatsAppNumber
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : FragmentActivity() {
    private val viewModel: AppViewModel by viewModels()
    private val gallery: GalleryViewModel by viewModels()
    private val onboarding: OnboardingViewModel by viewModels()
    private val remoteGallery: RemoteGalleryViewModel by viewModels()
    private val contacts: ContactsViewModel by viewModels()
    private val contactBackup: ContactBackupViewModel by viewModels()
    private val today: TodayViewModel by viewModels()
    private val calendar: CalendarViewModel by viewModels()
    private val dialer: DialerViewModel by viewModels()
    private val wish: WishViewModel by viewModels()
    private val vault: VaultViewModel by viewModels()
    private val money: MoneyViewModel by viewModels()

    /**
     * The occasion a launch intent asked to open — the notification's content
     * intent, most often. A `StateFlow` rather than acting on the intent
     * directly: [onCreate] can run before the signed-in content has composed
     * even once, and opening the wish screen before there is a session to
     * load the contact against would either crash or open on nothing. The
     * signed-in content consumes this itself, once it exists, and only then
     * is it cleared.
     *
     * Holds only a contact id and a kind, never a label: `MainActivity` is
     * exported, so these extras can arrive from any app on the device.
     * [WishIntentRequest] is matched against today's real occasions before it
     * becomes a [WishTarget] — the label always comes from that match, never
     * from the intent, so a spoofed extra can't put arbitrary text in front
     * of someone as if it came from Atria.
     */
    private val wishRequests = MutableStateFlow<WishIntentRequest?>(null)
    /** Set by the Documents notification. It only ever opens the vault, which still asks for the lock. */
    private val vaultRequests = MutableStateFlow(false)

    /** A notification only requests a screen; the server resolves the owned bill before payment. */
    private data class BillRequest(val payBillId: String?)
    private val billRequests = MutableStateFlow<BillRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A fresh start has no business finding last session's exported scans.
        if (savedInstanceState == null) VaultFiles.clear(this)
        // The vault's background timeout. ON_STOP stamps the time; ON_START
        // more than five minutes later locks, and the exports go with it.
        lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> AppGraph.vaultLock.onStop()
                    Lifecycle.Event.ON_START ->
                        if (AppGraph.vaultLock.onStart()) VaultFiles.clear(this)
                    else -> Unit
                }
            }
        )
        // Only a genuinely fresh launch — never a restore, and never Recents
        // reopening a process the system killed. Both hand onCreate the same
        // original intent the notification built, and without this guard a
        // birthday from three days ago would pop the wish screen again on a
        // tap that was only ever meant to reopen the app where it was left.
        // onNewIntent has no such problem — it only ever fires for an intent
        // actually delivered just now — so it keeps consuming unconditionally.
        if (savedInstanceState == null &&
            (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0
        ) {
            consumeWishIntent(intent)
            consumeVaultIntent(intent)
            consumeBillIntent(intent)
        }
        setContent {
            val darkTheme = isSystemInDarkTheme()
            AtriaTheme(darkTheme = darkTheme) {
                val state by viewModel.state.collectAsState()
                val link by viewModel.openLink.collectAsState()
                val galleryState by gallery.state.collectAsState()
                val remoteState by remoteGallery.state.collectAsState()
                val appRefreshing by viewModel.refreshing.collectAsState()

                // The viewer paints the whole window black, status bar
                // included, so its icons have to be light there whatever the
                // phone's own light/dark setting says.
                SystemBarIcons(lightIcons = darkTheme || galleryState.viewing != null)

                Surface(color = MaterialTheme.colorScheme.background) {

                    val permissionLauncher =
                        rememberLauncherForActivityResult(
                            ActivityResultContracts.RequestMultiplePermissions()
                        ) { grants ->
                            // Any granted permission is enough. On API 34 a user
                            // who picks a few photos grants only the
                            // user-selected one, and requiring all of them would
                            // show a permission wall over a working gallery.
                            gallery.onPermissionResult(grants.values.any { it })
                        }

                    // The result is deliberately ignored. A refused
                    // notification permission means the progress bar is
                    // invisible, not that the backup should stop — the worker
                    // already treats a failed setForeground as a non-event.
                    val notificationLauncher =
                        rememberLauncherForActivityResult(
                            ActivityResultContracts.RequestPermission()
                        ) {}

                    // Asked when the user first queues something, never at
                    // launch. A notification permission requested before there
                    // is anything to notify about is a permission that gets
                    // denied, and this one cannot be asked for twice.
                    var notificationAsked by rememberSaveable { mutableStateOf(false) }

                    // Hoisted out of HomeShell so anything that has to move the
                    // user between tabs can — opening a contact from Today,
                    // for one. rememberSaveable so a rotation comes back to the
                    // tab the user was on.
                    var tab by rememberSaveable { mutableStateOf(Tab.Today) }

                    // The phone's photo grid has no tab any more. It opens from
                    // Atria, at the moment the user wants to send something,
                    // rather than occupying the bar all day.
                    var showBackupPicker by rememberSaveable { mutableStateOf(false) }

                    // The month view, opened from Today. Not a tab: the bar is
                    // deliberately narrow, and a calendar is something you go
                    // and look at rather than somewhere you live.
                    var showCalendar by rememberSaveable { mutableStateOf(false) }

                    // The dialer, opened from Today's floating button. Over the
                    // shell rather than a tab of its own for the same reason
                    // the calendar is: placing a call is an errand you finish
                    // and leave, not somewhere you sit.
                    var showDialer by rememberSaveable { mutableStateOf(false) }

                    // Which folders auto backup watches, opened from the
                    // settings tab. A full screen rather than inline there:
                    // this list is one thing at a time, and closing it
                    // returns to the tab it came from at the same scroll
                    // position, same as the dialer and the calendar.
                    var showBackupFolders by rememberSaveable { mutableStateOf(false) }

                    // Contact backup, opened from the settings tab, for the
                    // same reasons as the folder list above.
                    var showContactBackup by rememberSaveable { mutableStateOf(false) }


                    var contactsGranted by
                        remember { mutableStateOf(DeviceContacts.granted(this@MainActivity)) }
                    val contactsPermissionLauncher =
                        rememberLauncherForActivityResult(
                            ActivityResultContracts.RequestPermission()
                        ) { granted ->
                            contactsGranted = granted
                            // Backing up straight away is the point of having
                            // just said yes; waiting for tomorrow's periodic
                            // run would make the permission look like it did
                            // nothing. Through the backup page's view model so
                            // the page it was granted from shows the run.
                            if (granted) {
                                ContactSyncScheduler.ensurePeriodic(this@MainActivity)
                                contactBackup.backUp(force = false)
                            }
                        }

                    // Photo Picker rather than a storage permission: it hands
                    // back one image the app is granted access to, so setting a
                    // contact's picture never needs READ_MEDIA_IMAGES. On older
                    // versions the launcher falls back to a document picker,
                    // which behaves the same way from here.
                    val photoPickerLauncher =
                        rememberLauncherForActivityResult(
                            ActivityResultContracts.PickVisualMedia()
                        ) { uri ->
                            // Into the crop screen, not straight to the upload:
                            // the picked frame is almost never the square the
                            // profile header and the list avatar both want.
                            uri?.let(contacts::beginPhoto)
                        }

                    // Picking one contact needs no permission of its own: the
                    // picker returns a URI the app is granted access to, and
                    // only for that contact. Someone unwilling to hand over the
                    // whole address book can still import people one at a time.
                    val contactPickerLauncher =
                        rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) {
                            uri ->
                            uri?.let(contacts::importFromDevice)
                        }
                    val onBackupQueued = {
                        if (!notificationAsked &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        ) {
                            notificationAsked = true
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }

                    // Bind the backup queue to whoever is signed in. Not only on
                    // sign-out: a lapsed session replaced by a different
                    // account changes the user without anyone pressing
                    // anything, and a queue that outlived its owner would
                    // upload one person's photos into another's Atria.
                    val signedInUserId = (state as? AppUiState.Drive)?.user?.id
                    var billNotificationOwner by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(signedInUserId, state is AppUiState.SignedOut) {
                        // Keep a valid reminder across an ordinary process restart.
                        // Clear it once the known account leaves or restore proves
                        // there is no session, so names from one account never sit
                        // in the shade while another account uses the app.
                        if (
                            state is AppUiState.SignedOut ||
                                (billNotificationOwner != null && billNotificationOwner != signedInUserId)
                        ) {
                            BillNotifications.cancel(this@MainActivity)
                        }
                        billNotificationOwner = signedInUserId
                        money.resetForAccount(signedInUserId)
                        today.resetForAccount(signedInUserId)
                        signedInUserId?.let(gallery::onSignedInUserChanged)
                    }

                    // Scheduled once there is a session to schedule for. Both are
                    // KEEP-policy unique work, so re-running this on every
                    // sign-in costs nothing and a reinstall or an app update
                    // gets the schedule back without the user doing anything.
                    LaunchedEffect(state is AppUiState.Drive) {
                        if (state !is AppUiState.Drive) return@LaunchedEffect
                        OccasionScheduler.ensureDaily(this@MainActivity)
                        if (DeviceContacts.granted(this@MainActivity)) {
                            ContactSyncScheduler.ensurePeriodic(this@MainActivity)
                        }
                    }

                    // Only ask once we are signed in: a permission dialog on top
                    // of the login screen asks for something the app cannot use
                    // yet, and a denial there is much harder to recover from.
                    LaunchedEffect(state is AppUiState.Drive) {
                        if (state !is AppUiState.Drive) return@LaunchedEffect
                        if (MediaPermissions.granted(this@MainActivity)) {
                            gallery.onPermissionResult(true)
                        } else if (!galleryState.permissionAsked) {
                            permissionLauncher.launch(MediaPermissions.required())
                        }
                    }

                    LaunchedEffect(link) {
                        val url = link ?: return@LaunchedEffect
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            viewModel.linkOpened()
                        } catch (_: ActivityNotFoundException) {
                            // No Telegram *and* no browser. With a browser the
                            // t.me link resolves and the flow still completes,
                            // so this is the only unrecoverable case.
                            viewModel.linkCouldNotOpen()
                        }
                    }

                    AppScreen(
                        state = state,
                        onSignIn = viewModel::signIn,
                        onRetry = viewModel::restore,
                        onServerUrlChange = { url ->
                            AppGraph.setServerUrl(this@MainActivity, url)
                            // The cookies for the old host are gone, so the
                            // session has to be re-evaluated against the new
                            // one rather than assumed still valid.
                            viewModel.restore()
                        },
                        onboarding = {
                            val onboardingState by onboarding.state.collectAsState()

                            // The screen finishing is not the same as the app
                            // moving on: AppViewModel re-checks with the server
                            // and owns the transition, so a selection that did
                            // not stick cannot let anyone through.
                            LaunchedEffect(onboardingState.finished) {
                                if (onboardingState.finished) viewModel.onboardingFinished()
                            }

                            OnboardingScreen(
                                state = onboardingState,
                                onRefresh = onboarding::refresh,
                                onSelect = onboarding::select,
                                onClaim = onboarding::claim,
                            )
                        },
                        drive = {
                            val drive = state as AppUiState.Drive

                            // The wish screen's target, opened from the
                            // notification, Today or a contact.
                            // rememberSaveable — as three plain strings
                            // rather than a boolean — so a rotation *or* a
                            // process death mid-wish comes back to the same
                            // target: [WishViewModel] itself is not
                            // saveable, so on a restore it starts empty and
                            // has to be re-opened against these.
                            var wishTargetContactId by
                                rememberSaveable { mutableStateOf<String?>(null) }
                            var wishTargetKind by rememberSaveable { mutableStateOf<String?>(null) }
                            var wishTargetLabel by
                                rememberSaveable { mutableStateOf<String?>(null) }
                            val showWish = wishTargetContactId != null && wishTargetKind != null

                            // Records the target so it survives process
                            // death, and opens it in the view model — unless
                            // it's already open there, which matters for a
                            // notification that names the target already on
                            // screen: reopening would discard a message the
                            // user has started typing.
                            val openWish = { target: WishTarget ->
                                wishTargetContactId = target.contactId
                                wishTargetKind = target.kind
                                wishTargetLabel = target.label
                                if (wish.state.value.target != target) wish.open(target)
                            }
                            val closeWish = {
                                wishTargetContactId = null
                                wishTargetKind = null
                                wishTargetLabel = null
                            }
                            // A deliberate switch to a different occasion
                            // (the chip row) always reloads, unlike
                            // [openWish] — that is the point of tapping it.
                            val switchWish = { target: WishTarget ->
                                wishTargetContactId = target.contactId
                                wishTargetKind = target.kind
                                wishTargetLabel = target.label
                                wish.switchTo(target)
                            }

                            // Restores the view model's target after a
                            // process death: the saved strings above came
                            // back, but a fresh [WishViewModel] has nothing
                            // loaded for them yet.
                            LaunchedEffect(Unit) {
                                val contactId = wishTargetContactId
                                val kind = wishTargetKind
                                if (contactId != null && kind != null) {
                                    val target = WishTarget(contactId, kind, wishTargetLabel)
                                    if (wish.state.value.target != target) wish.open(target)
                                }
                            }

                            // The vault, over the shell like the wish screen.
                            // rememberSaveable so a rotation keeps it open;
                            // after a process death it comes back locked,
                            // because the lock itself is never saved.
                            var showVault by rememberSaveable { mutableStateOf(false) }
                            var vaultInsecure by rememberSaveable { mutableStateOf(false) }
                            val vaultUnlocked by AppGraph.vaultLock.unlocked.collectAsState()

                            val openVault: () -> Unit = {
                                if (AppGraph.vaultLock.needsAuth()) {
                                    AppGraph.vaultLock.lock()
                                    VaultFiles.clear(this@MainActivity)
                                }
                                showVault = true
                            }
                            val closeVault: () -> Unit = {
                                AppGraph.vaultLock.touch()
                                vault.close()
                                showVault = false
                            }
                            // Failure and cancel both go back to the Atria
                            // tab, where the vault row is.
                            val requestUnlock: () -> Unit = {
                                when (VaultGate.access(VaultGate.deviceSecure(this@MainActivity))) {
                                    VaultGate.Access.OpenWithoutLock -> {
                                        vaultInsecure = true
                                        AppGraph.vaultLock.unlock()
                                    }
                                    VaultGate.Access.Prompt ->
                                        VaultGate.prompt(
                                            this@MainActivity,
                                            onUnlocked = {
                                                vaultInsecure = false
                                                AppGraph.vaultLock.unlock()
                                            },
                                            onRefused = {
                                                showVault = false
                                                tab = Tab.Drive
                                            },
                                        )
                                }
                            }
                            // One place asks: opening the vault, coming back
                            // to it after the timeout, and a restore after
                            // process death all end up here.
                            LaunchedEffect(showVault, vaultUnlocked) {
                                if (showVault && !vaultUnlocked) requestUnlock()
                            }
                            LaunchedEffect(vaultUnlocked) { if (!vaultUnlocked) vault.forget() }
                            val vaultRequest by vaultRequests.collectAsState()
                            LaunchedEffect(vaultRequest) {
                                if (vaultRequest) {
                                    vaultRequests.value = false
                                    tab = Tab.Drive
                                    openVault()
                                }
                            }

                            // Scan and pick both hand their files to the draft.
                            // The scanner is a Play Services activity, so a long
                            // scan can outlast the lock window. The draft
                            // survives the re-lock, and the prompt just asks
                            // again.
                            val scanLauncher =
                                rememberLauncherForActivityResult(
                                    ActivityResultContracts.StartIntentSenderForResult()
                                ) { result ->
                                    if (result.resultCode == RESULT_OK) {
                                        val pages =
                                            GmsDocumentScanningResult.fromActivityResultIntent(result.data)
                                                ?.pages
                                                .orEmpty()
                                                .map { it.imageUri }
                                        vault.addFiles(pages, fromScanner = true)
                                    }
                                }
                            val startScan: () -> Unit = {
                                VaultScanner.client()
                                    .getStartScanIntent(this@MainActivity)
                                    .addOnSuccessListener { sender ->
                                        scanLauncher.launch(IntentSenderRequest.Builder(sender).build())
                                    }
                                    .addOnFailureListener {
                                        Toast.makeText(
                                                this@MainActivity,
                                                "The scanner isn't available on this phone. Use Pick file",
                                                Toast.LENGTH_LONG,
                                            )
                                            .show()
                                    }
                            }
                            val pickVaultFile =
                                rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                                    uri?.let { vault.addFiles(listOf(it), fromScanner = false) }
                                }
                            val searchContacts: suspend (String) -> List<`in`.binkgo.atria.contacts.ContactSummary>? =
                                { query -> ContactsRepository(AppGraph.api(this@MainActivity)).list(query)?.contacts }

                            val todayStateForWish by today.state.collectAsState()
                            val wishRequest by wishRequests.collectAsState()
                            LaunchedEffect(wishRequest, todayStateForWish.todayOccasions) {
                                val request = wishRequest ?: return@LaunchedEffect
                                val matching =
                                    todayStateForWish.todayOccasions.firstOrNull {
                                        it.contactId == request.contactId &&
                                            it.kind == request.kind
                                    }
                                if (matching != null) {
                                    openWish(
                                        WishTarget(matching.contactId, matching.kind, matching.label)
                                    )
                                    wishRequests.value = null
                                } else if (todayStateForWish.loadedOnce) {
                                    // Today has loaded and there is still no
                                    // matching occasion — the request does
                                    // not correspond to anything real today,
                                    // so nothing opens.
                                    wishRequests.value = null
                                }
                                // Else: Today hasn't loaded yet. Wait for the
                                // next occasions update rather than dropping
                                // the request.
                            }

                            val billRequest by billRequests.collectAsState()
                            LaunchedEffect(billRequest) {
                                val request = billRequest ?: return@LaunchedEffect
                                tab = Tab.Money
                                gallery.closeViewer()
                                request.payBillId?.let(money::startPayById)
                                billRequests.value = null
                            }

                            val viewing = galleryState.viewing
                            // Replaces the shell rather than layering over it,
                            // so the tab bar is genuinely gone: this is a
                            // focused view of one item, and tabs offering to go
                            // elsewhere compete with it.
                            if (viewing != null) {
                                MediaViewer(
                                    media = galleryState.media,
                                    // By id, not by a remembered position: a
                                    // page loading underneath the viewer shifts
                                    // indices, and opening on the wrong photo
                                    // is worse than opening on the first.
                                    initialIndex =
                                        galleryState.media
                                            .indexOfFirst { it.id == viewing.id }
                                            .coerceAtLeast(0),
                                    tileOf = galleryState::stateOf,
                                    onBackUp = { item ->
                                        onBackupQueued()
                                        gallery.backUp(item)
                                    },
                                    onCancelBackup = { item -> gallery.cancelBackup(item.id) },
                                    onPlay = { item -> playWithSystemPlayer(item) },
                                    onLoadMore = gallery::loadMore,
                                    onClose = gallery::closeViewer,
                                )
                            } else {
                                HomeShell(
                                    tab = tab,
                                    onTabChange = { tab = it },
                                    outstandingCount = galleryState.outstandingCount,
                                    today = { padding ->
                                        val todayState by today.state.collectAsState()
                                        val wishedToday by wish.wishedToday.collectAsState()

                                        // Read on first show rather than at
                                        // launch, and refreshed whenever the tab
                                        // is returned to: a birthday list that is
                                        // a day stale is worse than no list.
                                        LaunchedEffect(Unit) {
                                            today.refresh()
                                            wish.refreshWished()
                                        }

                                        TodayScreen(
                                            state = todayState,
                                            onOpenContact = { id ->
                                                contacts.open(id)
                                                tab = Tab.Contacts
                                            },
                                            onRefresh = today::refresh,
                                            onOpenCalendar = { showCalendar = true },
                                            onOpenDialer = { showDialer = true },
                                            wished = wishedToday,
                                            onWish = { o ->
                                                openWish(WishTarget(o.contactId, o.kind, o.label))
                                            },
                                            onOpenVault = openVault,
                                            onPayBill = money::startPay,
                                            onOpenBill = { bill ->
                                                money.openDetail(bill)
                                                tab = Tab.Money
                                            },
                                            padding = padding,
                                        )
                                    },
                                    contacts = { padding ->
                                        val contactsState by contacts.state.collectAsState()

                                        LaunchedEffect(Unit) {
                                            if (!contactsState.loadedOnce) contacts.refresh()
                                        }

                                        ContactsScreen(
                                            state = contactsState,
                                            onQueryChange = contacts::search,
                                            onOpen = contacts::open,
                                            onLoadMore = contacts::loadMore,
                                            onRefresh = contacts::refresh,
                                            onCreate = contacts::startCreate,
                                            onImport = { contactPickerLauncher.launch(null) },
                                            onToggleSelection = contacts::toggleSelection,
                                            onClearSelection = contacts::clearSelection,
                                            onDeleteSelected = contacts::deleteSelected,
                                            padding = padding,
                                        )
                                    },
                                    money = { padding ->
                                        val moneyState by money.state.collectAsState()
                                        LaunchedEffect(Unit) { money.refresh() }
                                        MoneyScreen(
                                            state = moneyState,
                                            onRefresh = money::refresh,
                                            onOpenBill = money::openDetail,
                                            onPay = money::startPay,
                                            onAdd = {
                                                onBackupQueued()
                                                money.startCreate()
                                            },
                                            onOpenUdhar = { tab = Tab.Today },
                                            padding = padding,
                                        )
                                    },
                                    drive = { padding ->
                                        // Read on first show rather than at
                                        // launch: a user who never opens this
                                        // tab should not pay for the request,
                                        // and the drive can change while the
                                        // app is open.
                                        LaunchedEffect(Unit) {
                                            if (!remoteState.loadedOnce) remoteGallery.refresh()
                                        }
                                        LaunchedEffect(Unit) { vault.refreshSummary() }
                                        val vaultSummary by vault.state.collectAsState()

                                        DriveTab(
                                            gallery = remoteState,
                                            onLoadMore = remoteGallery::loadMore,
                                            onOpenPhoto = remoteGallery::open,
                                            onRefresh = remoteGallery::refresh,
                                            // In the header beside the title
                                            // rather than floating over the
                                            // grid: a permanent button in the
                                            // bottom-right corner sat on top of
                                            // the photographs it was there to
                                            // add to, and covered a tile on
                                            // every screenful.
                                            onBackUpPhotos =
                                                if (remoteState.selected == null) {
                                                    { showBackupPicker = true }
                                                } else {
                                                    null
                                                },
                                            onLongOpenPhoto = remoteGallery::onLongPress,
                                            onClearSelection = remoteGallery::clearSelection,
                                            onDeleteSelected = remoteGallery::deleteSelected,
                                            padding = padding,
                                            vaultEntry = {
                                                VaultEntryRow(
                                                    summary = vaultSummary.summary,
                                                    onOpen = openVault,
                                                )
                                            },
                                        )
                                    },
                                    settings = { padding ->
                                        ProfileScreen(
                                            user = drive.user,
                                            summary = drive.summary,
                                            gallery = galleryState,
                                            serverUrl = AppGraph.api(application).baseUrl,
                                            onRetryFailed = {
                                                onBackupQueued()
                                                gallery.retryFailed()
                                            },
                                            onCancelAll = gallery::cancelAllBackups,
                                            onAutoBackupEnabledChange =
                                                gallery::setAutoBackupEnabled,
                                            onAutoBackupWifiOnlyChange =
                                                gallery::setAutoBackupWifiOnly,
                                            onOpenFolderPicker = { showBackupFolders = true },
                                            onSignOut = viewModel::signOut,
                                            onServerUrlChange = { url ->
                                                AppGraph.setServerUrl(this@MainActivity, url)
                                                viewModel.restore()
                                            },
                                            onServerUrlReset = {
                                                AppGraph.resetServerUrl(this@MainActivity)
                                                viewModel.restore()
                                            },
                                            contactsPermissionGranted = contactsGranted,
                                            onOpenContactBackup = {
                                                showContactBackup = true
                                                contactBackup.check()
                                            },
                                            refreshing = appRefreshing,
                                            onRefresh = viewModel::refreshSummary,
                                            padding = padding,
                                        )
                                    },
                                )

                                // Drawn over the shell rather than in place of
                                // it, so closing the viewer returns to the same
                                // tab at the same scroll position.
                                if (remoteState.viewing != null) {
                                    RemoteViewer(
                                        state = remoteState,
                                        onPage = remoteGallery::showing,
                                        onLoadMore = remoteGallery::loadMore,
                                        onClose = remoteGallery::closeViewer,
                                    )
                                }

                                // The phone's photo grid, opened from Atria to
                                // choose what to send. Full screen and over the
                                // shell: picking photos is one job, and tabs
                                // offering to go elsewhere mid-selection only
                                // invite losing the selection.
                                if (showBackupPicker) {
                                    BackHandler {
                                        if (galleryState.selectionMode) gallery.clearSelection()
                                        else showBackupPicker = false
                                    }
                                    Surface(color = MaterialTheme.colorScheme.background) {
                                        Box(Modifier.fillMaxSize()) {
                                            GalleryScreen(
                                                state = galleryState,
                                                onGrantPermission = {
                                                    permissionLauncher.launch(
                                                        MediaPermissions.required()
                                                    )
                                                },
                                                onLoadMore = gallery::loadMore,
                                                onBackUp = { media ->
                                                    onBackupQueued()
                                                    gallery.backUp(media)
                                                },
                                                onToggleSelection = gallery::toggleSelection,
                                                onToggleDay = gallery::toggleDay,
                                                onClearSelection = gallery::clearSelection,
                                                onBackUpSelected = {
                                                    onBackupQueued()
                                                    gallery.backUpSelected()
                                                },
                                                onOpen = gallery::open,
                                                onClearAlbum = gallery::clearAlbum,
                                                padding = PaddingValues(0.dp),
                                            )

                                            if (!galleryState.selectionMode &&
                                                galleryState.permissionGranted
                                            ) {
                                                SmallFloatingActionButton(
                                                    onClick = { showBackupPicker = false },
                                                    modifier =
                                                        Modifier.align(Alignment.BottomEnd)
                                                            .navigationBarsPadding()
                                                            .padding(16.dp),
                                                ) {
                                                    Icon(
                                                        Icons.Filled.Close,
                                                        contentDescription = "Done",
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                val contactsState by contacts.state.collectAsState()
                                // Same `today` view model Today itself reads
                                // — see `todayOccasion` below. This relies on
                                // `todayOccasions` already being populated,
                                // which in practice it is: Today is the
                                // default tab, so its own first-show effect
                                // has already called `today.refresh()` by
                                // the time a contact detail can be open.
                                val todayStateForDetail by today.state.collectAsState()

                                LaunchedEffect(contactsState.message) {
                                    contactsState.message?.let { text ->
                                        Toast.makeText(
                                                this@MainActivity,
                                                text,
                                                Toast.LENGTH_SHORT,
                                            )
                                            .show()
                                        contacts.messageShown()
                                    }
                                }

                                if (showBackupFolders) {
                                    BackHandler { showBackupFolders = false }

                                    Surface(color = MaterialTheme.colorScheme.background) {
                                        BackupFoldersScreen(
                                            albums = galleryState.albums,
                                            chosen = galleryState.autoBackup.folderIds,
                                            onToggle = gallery::toggleAutoBackupFolder,
                                            onBack = { showBackupFolders = false },
                                        )
                                    }
                                }

                                val backupState by contactBackup.state.collectAsState()

                                // Nearly every message here follows a change to
                                // the contacts themselves — a backup finished or
                                // duplicates removed — so the Contacts tab is
                                // told to re-read at the same moment. After a
                                // failure that re-read is one wasted request.
                                LaunchedEffect(backupState.message) {
                                    backupState.message?.let { text ->
                                        Toast.makeText(
                                                this@MainActivity,
                                                text,
                                                Toast.LENGTH_LONG,
                                            )
                                            .show()
                                        contacts.contactsChangedElsewhere()
                                        contactBackup.messageShown()
                                    }
                                }

                                if (showContactBackup) {
                                    BackHandler { showContactBackup = false }

                                    Surface(color = MaterialTheme.colorScheme.background) {
                                        ContactBackupScreen(
                                            state = backupState,
                                            granted = contactsGranted,
                                            onGrant = {
                                                contactsPermissionLauncher.launch(
                                                    DeviceContacts.PERMISSION
                                                )
                                            },
                                            onCheck = contactBackup::check,
                                            onBackUp = contactBackup::backUp,
                                            onFindDuplicates = contactBackup::findDuplicates,
                                            onRemoveDuplicates = contactBackup::removeDuplicates,
                                            onBack = { showContactBackup = false },
                                        )
                                    }
                                }

                                if (showDialer) {
                                    val dialerState by dialer.state.collectAsState()

                                    BackHandler { showDialer = false }

                                    Surface(color = MaterialTheme.colorScheme.background) {
                                        DialerScreen(
                                            state = dialerState,
                                            onQueryChange = dialer::setQuery,
                                            onKey = dialer::press,
                                            onBackspace = dialer::backspace,
                                            onClear = dialer::clear,
                                            onRetry = dialer::retry,
                                            // What was typed is left alone on
                                            // the way out: dialling hands off
                                            // to another app and coming back to
                                            // an emptied keypad would mean
                                            // typing the number twice.
                                            onCall = { number -> dial(number) },
                                            onClose = { showDialer = false },
                                        )
                                    }
                                }

                                // The calendar, over the shell like every other
                                // full-screen thing here, so closing it returns
                                // to Today at the same scroll position.
                                if (showCalendar) {
                                    val calendarState by calendar.state.collectAsState()

                                    // Retried on every open when the last read
                                    // failed, not only on the first. A month
                                    // that failed once stayed empty for the
                                    // life of the process otherwise, because
                                    // the view model outlives this screen.
                                    LaunchedEffect(Unit) {
                                        if (!calendarState.loadedOnce ||
                                            calendarState.error != null
                                        ) {
                                            calendar.refresh()
                                        }
                                    }

                                    LaunchedEffect(calendarState.message) {
                                        calendarState.message?.let { text ->
                                            Toast.makeText(
                                                    this@MainActivity,
                                                    text,
                                                    Toast.LENGTH_SHORT,
                                                )
                                                .show()
                                            calendar.messageShown()
                                        }
                                    }

                                    val editing = calendarState.editing

                                    Surface(color = MaterialTheme.colorScheme.background) {
                                        // The editor sits over the grid for the
                                        // same reason the contact editor sits
                                        // over the detail sheet: it was opened
                                        // from it, and showing both would leave
                                        // someone editing behind a read-only
                                        // copy of what they are editing.
                                        if (editing != null) {
                                            EventEditScreen(
                                                draft = editing,
                                                saving = calendarState.saving,
                                                onChange = calendar::updateDraft,
                                                onSave = calendar::save,
                                                onCancel = calendar::cancelEdit,
                                                onDelete =
                                                    calendarState.events
                                                        .firstOrNull { it.id == editing.id }
                                                        ?.let { event ->
                                                            { calendar.delete(event) }
                                                        },
                                            )
                                        } else {
                                            CalendarScreen(
                                                state = calendarState,
                                                onBack = {
                                                    showCalendar = false
                                                    // Today draws underneath
                                                    // rather than being
                                                    // replaced, so its own
                                                    // first-show effect never
                                                    // fires again — without
                                                    // this, an event added in
                                                    // here would be missing
                                                    // from the tab it came
                                                    // from.
                                                    today.refresh()
                                                },
                                                onPreviousMonth = calendar::previousMonth,
                                                onNextMonth = calendar::nextMonth,
                                                onSelect = calendar::select,
                                                onToday = calendar::goToToday,
                                                onRetry = calendar::refresh,
                                                onAdd = calendar::startCreate,
                                                onEditEvent = calendar::startEdit,
                                                onOpenContact = { id ->
                                                    // A birthday belongs to the
                                                    // person, so tapping one
                                                    // goes there rather than
                                                    // offering to edit a date
                                                    // this screen does not own.
                                                    showCalendar = false
                                                    contacts.open(id)
                                                    tab = Tab.Contacts
                                                },
                                            )
                                        }
                                    }
                                }

                                // Cropping wins over everything below it. It is
                                // the last step of a picker that was opened
                                // from the detail sheet, and the sheet has
                                // nothing to say while a picture is being
                                // framed for it.
                                val pendingPhoto = contactsState.pendingPhoto
                                val draft = contactsState.editing
                                if (pendingPhoto != null) {
                                    PhotoCropScreen(
                                        uri = pendingPhoto,
                                        onCancel = contacts::cancelPhoto,
                                        onConfirm = contacts::setPhoto,
                                    )
                                } else if (draft != null) {
                                    BackHandler(onBack = contacts::cancelEdit)
                                    Surface(color = MaterialTheme.colorScheme.background) {
                                        ContactEditScreen(
                                            draft = draft,
                                            saving = contactsState.saving,
                                            onChange = contacts::updateDraft,
                                            onSave = contacts::save,
                                            onCancel = contacts::cancelEdit,
                                        )
                                    }
                                } else if (contactsState.open != null) {
                                    BackHandler(onBack = contacts::close)
                                    Surface(color = MaterialTheme.colorScheme.background) {
                                        ContactDetailScreen(
                                            state = contactsState,
                                            onBack = contacts::close,
                                            onEdit = contacts::startEdit,
                                            onDelete = contacts::deleteOpen,
                                            // Intents are an Activity's job, not
                                            // a composable's — the screen says
                                            // what it wants, this decides how.
                                            onCall = { number -> dial(number) },
                                            onEmail = { address -> composeEmail(address) },
                                            onAddEntry = contacts::addLedgerEntry,
                                            onSettleUp = contacts::settleUp,
                                            onDeleteEntry = contacts::deleteLedgerEntry,
                                            onPickPhoto = {
                                                photoPickerLauncher.launch(
                                                    PickVisualMediaRequest(
                                                        ActivityResultContracts.PickVisualMedia
                                                            .ImageOnly
                                                    )
                                                )
                                            },
                                            onRemovePhoto = contacts::removePhoto,
                                            todayOccasion =
                                                contactsState.open?.let { detail ->
                                                    todayStateForDetail.todayOccasions
                                                        .firstOrNull { it.contactId == detail.id }
                                                        ?.let { o -> WishTarget(o.contactId, o.kind, o.label) }
                                                },
                                            onWish = {
                                                val o =
                                                    todayStateForDetail.todayOccasions.firstOrNull {
                                                        it.contactId == contactsState.open?.id
                                                    }
                                                if (o != null) {
                                                    openWish(WishTarget(o.contactId, o.kind, o.label))
                                                }
                                            },
                                        )
                                    }
                                }

                                // Shared by Today, Money and notification taps, with the
                                // form above detail and the payment dialog above both.
                                val moneyOverlay by money.state.collectAsState()
                                val moneyRevision by money.revision.collectAsState()
                                LaunchedEffect(moneyRevision) {
                                    if (moneyRevision > 0) today.refresh()
                                }
                                LaunchedEffect(moneyOverlay.message) {
                                    moneyOverlay.message?.let { text ->
                                        Toast.makeText(this@MainActivity, text, Toast.LENGTH_SHORT).show()
                                        money.messageShown()
                                    }
                                }
                                moneyOverlay.detail?.let { detail ->
                                    Surface(color = MaterialTheme.colorScheme.background) {
                                        BillDetailScreen(
                                            detail = detail,
                                            onBack = money::closeDetail,
                                            onPay = money::startPay,
                                            onEdit = money::startEdit,
                                            onUndo = money::undo,
                                            onDelete = money::delete,
                                        )
                                    }
                                }
                                moneyOverlay.draft?.let { draft ->
                                    Surface(color = MaterialTheme.colorScheme.background) {
                                        BillFormScreen(
                                            draft = draft,
                                            saving = moneyOverlay.saving,
                                            onChange = money::editDraft,
                                            onSave = money::saveDraft,
                                            onCancel = money::cancelDraft,
                                            onDelete = if (draft.isNew) null else money::deleteDraft,
                                        )
                                    }
                                }
                                moneyOverlay.pay?.let { pay ->
                                    PayDialog(
                                        draft = pay,
                                        onChange = money::editPay,
                                        onConfirm = money::confirmPay,
                                        onDismiss = money::cancelPay,
                                    )
                                }

                                // The vault, over everything but the wish
                                // screen. SecureWindow sits at this root so
                                // moving between vault screens never drops
                                // FLAG_SECURE in between.
                                if (showVault) {
                                    val vaultState by vault.state.collectAsState()

                                    SecureWindow(window)

                                    BackHandler {
                                        when {
                                            vaultState.draft != null -> vault.cancelEdit()
                                            vaultState.viewing != null -> vault.closeViewer()
                                            vaultState.openId != null -> vault.close()
                                            else -> closeVault()
                                        }
                                    }

                                    LaunchedEffect(vaultUnlocked) {
                                        if (vaultUnlocked && !vaultState.loadedOnce) vault.refresh()
                                    }

                                    LaunchedEffect(vaultState.message) {
                                        vaultState.message?.let { text ->
                                            Toast.makeText(this@MainActivity, text, Toast.LENGTH_SHORT).show()
                                            vault.messageShown()
                                        }
                                    }

                                    Surface(color = MaterialTheme.colorScheme.background) {
                                        val viewing = vaultState.viewing
                                        when {
                                            !vaultUnlocked ->
                                                VaultLockedPane(onUnlock = requestUnlock, onBack = closeVault)
                                            viewing != null ->
                                                VaultImageViewer(viewing = viewing, onClose = vault::closeViewer)
                                            vaultState.draft != null ->
                                                VaultFormScreen(
                                                    draft = vaultState.draft!!,
                                                    saving = vaultState.saving,
                                                    searchContacts = searchContacts,
                                                    onChange = vault::updateDraft,
                                                    onScan = startScan,
                                                    onPickFile = {
                                                        pickVaultFile.launch(arrayOf("image/*", "application/pdf"))
                                                    },
                                                    onSave = vault::save,
                                                    onCancel = vault::cancelEdit,
                                                )
                                            vaultState.openId != null ->
                                                VaultDetailScreen(
                                                    state = vaultState,
                                                    preview = vault::preview,
                                                    onBack = vault::close,
                                                    onRetry = vault::retryOpen,
                                                    onOpenFile = { file ->
                                                        if (file.isPdf) {
                                                            vault.export(listOf(file)) { files ->
                                                                files.firstOrNull()?.let { (f, mime) ->
                                                                    viewVaultFile(f, mime)
                                                                }
                                                            }
                                                        } else {
                                                            vault.view(file)
                                                        }
                                                    },
                                                    onCopyNumber = { number ->
                                                        copySensitive("Document number", number)
                                                    },
                                                    onShare = {
                                                        val files =
                                                            vaultState.open?.files.orEmpty().filter { it.hasOriginal }
                                                        vault.export(files) { ready -> shareVaultFiles(ready) }
                                                    },
                                                    onEdit = vault::startEdit,
                                                    onDelete = vault::deleteOpen,
                                                )
                                            else ->
                                                VaultListScreen(
                                                    state = vaultState,
                                                    insecure = vaultInsecure,
                                                    preview = vault::preview,
                                                    onBack = closeVault,
                                                    onRetry = vault::refresh,
                                                    onOpen = vault::open,
                                                    onAdd = vault::startCreate,
                                                )
                                        }
                                    }
                                }

                                // Last, so it draws — and receives back
                                // presses — over every overlay above:
                                // contact detail, the dialer, the calendar,
                                // the crop screen. Each of those can open the
                                // wish screen on top of itself (a birthday
                                // from the contact sheet, say), and composing
                                // this earlier let their BackHandlers steal
                                // the back press meant for this one.
                                if (showWish) {
                                    val wishState by wish.state.collectAsState()

                                    BackHandler { closeWish() }

                                    Surface(color = MaterialTheme.colorScheme.background) {
                                        WishScreen(
                                            state = wishState,
                                            onBack = { closeWish() },
                                            onSwitch = { o ->
                                                switchWish(WishTarget(o.contactId, o.kind, o.label))
                                            },
                                            onTemplate = wish::pickTemplate,
                                            onMessage = wish::editMessage,
                                            onPhone = wish::pickPhone,
                                            onRetry = wish::retry,
                                            onWhatsApp = {
                                                val digits = wishState.whatsAppDigits
                                                if (digits != null) {
                                                    try {
                                                        startActivity(
                                                            Intent(
                                                                Intent.ACTION_VIEW,
                                                                Uri.parse(
                                                                    WhatsAppNumber.url(
                                                                        digits,
                                                                        wishState.message,
                                                                    )
                                                                ),
                                                            )
                                                        )
                                                        // Only reachable once
                                                        // startActivity has
                                                        // actually handed off
                                                        // to WhatsApp — a
                                                        // thrown
                                                        // ActivityNotFoundException
                                                        // must never be able
                                                        // to tick this as sent.
                                                        wish.markSent()
                                                        closeWish()
                                                    } catch (_: ActivityNotFoundException) {
                                                        Toast.makeText(
                                                                this@MainActivity,
                                                                "Couldn't open WhatsApp",
                                                                Toast.LENGTH_SHORT,
                                                            )
                                                            .show()
                                                    }
                                                }
                                            },
                                            onSms = {
                                                val phone = wishState.phone
                                                if (phone != null) {
                                                    try {
                                                        startActivity(
                                                            Intent(
                                                                    Intent.ACTION_SENDTO,
                                                                    Uri.parse(
                                                                        "smsto:" + Uri.encode(phone)
                                                                    ),
                                                                )
                                                                .putExtra(
                                                                    "sms_body",
                                                                    wishState.message,
                                                                )
                                                        )
                                                        // Same reasoning as
                                                        // onWhatsApp above:
                                                        // no messaging app is
                                                        // common enough on
                                                        // some devices that
                                                        // marking it sent
                                                        // regardless would be
                                                        // wrong far more than
                                                        // rarely.
                                                        wish.markSent()
                                                        closeWish()
                                                    } catch (_: ActivityNotFoundException) {
                                                        Toast.makeText(
                                                                this@MainActivity,
                                                                "No messaging app installed",
                                                                Toast.LENGTH_SHORT,
                                                            )
                                                            .show()
                                                    }
                                                }
                                            },
                                            onCopy = {
                                                val clipboard =
                                                    getSystemService(ClipboardManager::class.java)
                                                clipboard?.setPrimaryClip(
                                                    ClipData.newPlainText(
                                                        "Wish",
                                                        wishState.message,
                                                    )
                                                )
                                                // Android 13+ shows its own
                                                // "copied" confirmation, same as
                                                // the bot handle copy above.
                                                if (Build.VERSION.SDK_INT <
                                                    Build.VERSION_CODES.TIRAMISU
                                                ) {
                                                    Toast.makeText(
                                                            this@MainActivity,
                                                            "Copied",
                                                            Toast.LENGTH_SHORT,
                                                        )
                                                        .show()
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    /**
     * `FLAG_ACTIVITY_SINGLE_TOP` on the notification's content intent is
     * enough for this to fire instead of a fresh [onCreate] while the app is
     * already open, since `MainActivity` is a single, standard-launch-mode
     * activity that is always the one at the top of its own task.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeWishIntent(intent)
        consumeVaultIntent(intent)
        consumeBillIntent(intent)
    }

    /**
     * Turns the contact and kind extras into a [WishIntentRequest] and queues
     * it in [wishRequests], then strips the wish extras from [intent].
     * Stripping matters because [intent] (via [getIntent]) survives a
     * rotation — without this a screen the user has already backed out of
     * would reopen on the next configuration change.
     *
     * The label extra is read no further than here — it is never trusted,
     * since any app can send this exported activity an intent with whatever
     * extras it likes. The signed-in content resolves the request against
     * today's actual occasions and takes the label from there.
     */
    private fun consumeWishIntent(intent: Intent) {
        val contactId = intent.getStringExtra(EXTRA_WISH_CONTACT) ?: return
        val kind = intent.getStringExtra(EXTRA_WISH_KIND) ?: return
        intent.removeExtra(EXTRA_WISH_CONTACT)
        intent.removeExtra(EXTRA_WISH_KIND)
        intent.removeExtra(EXTRA_WISH_LABEL)
        wishRequests.value = WishIntentRequest(contactId, kind)
    }

    /** Stripped after reading so a rotation cannot reopen a vault the owner already left. */
    private fun consumeVaultIntent(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_VAULT, false)) return
        intent.removeExtra(EXTRA_OPEN_VAULT)
        vaultRequests.value = true
    }

    /** Remove consumed extras so rotation cannot reopen a dismissed payment dialog. */
    private fun consumeBillIntent(intent: Intent) {
        val payBillId = intent.getStringExtra(EXTRA_PAY_BILL)
        val openMoney = intent.getBooleanExtra(EXTRA_OPEN_MONEY, false)
        if (payBillId == null && !openMoney) return
        intent.removeExtra(EXTRA_PAY_BILL)
        intent.removeExtra(EXTRA_OPEN_MONEY)
        billRequests.value = BillRequest(payBillId)
    }

    companion object {
        const val EXTRA_WISH_CONTACT = "wish_contact"
        const val EXTRA_WISH_KIND = "wish_kind"
        const val EXTRA_WISH_LABEL = "wish_label"
        const val EXTRA_PAY_BILL = "pay_bill"
        const val EXTRA_OPEN_MONEY = "open_money"
        const val EXTRA_OPEN_VAULT = "open_vault"
    }
}

/**
 * What an exported-activity wish intent asked for, before it is trusted: a
 * contact and which kind of occasion, matched against today's real
 * occasions before it becomes a [WishTarget]. See [MainActivity.wishRequests].
 */
private data class WishIntentRequest(val contactId: String, val kind: String)

/**
 * Plays a video in whatever player the user already has.
 *
 * Handing the content URI to `ACTION_VIEW` rather than embedding a player: the
 * system player already handles every codec the device can decode, remembers
 * the user's choice, and gives them the scrubbing and speed controls they
 * expect. An in-app player would mean a media library and a lot of surface
 * area for something the platform does well.
 *
 * `FLAG_GRANT_READ_URI_PERMISSION` is what makes it work at all — without it
 * the receiving app gets a URI it has no right to read, and opens on a black
 * screen.
 */
private fun ComponentActivity.playWithSystemPlayer(media: LocalMedia) {
    val intent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(media.uri, media.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No video player installed", Toast.LENGTH_SHORT).show()
    }
}

/** A vault PDF in whatever viewer the phone has, reading through a one-off URI grant. */
private fun ComponentActivity.viewVaultFile(file: File, mimeType: String) {
    val intent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(VaultFiles.uri(this@viewVaultFile, file), mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No app on this phone opens PDFs", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Shares every original of a document. The URIs also ride in ClipData,
 * because on API 29+ the chooser passes the read grant only for URIs listed
 * there.
 */
private fun ComponentActivity.shareVaultFiles(files: List<Pair<File, String>>) {
    if (files.isEmpty()) return
    val uris = ArrayList<Uri>(files.map { (file, _) -> VaultFiles.uri(this, file) })
    val send =
        if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
    send.type = files.map { it.second }.distinct().singleOrNull() ?: "*/*"
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData =
        ClipData.newRawUri(null, uris[0]).also { clip -> uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
    try {
        startActivity(Intent.createChooser(send, "Share document"))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "Nothing on this phone can share this", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Copies a document number marked sensitive, so the keyboard's clipboard
 * preview on Android 13+ shows dots rather than the number.
 */
private fun ComponentActivity.copySensitive(label: String, text: String) {
    val clip =
        ClipData.newPlainText(label, text).apply {
            description.extras =
                PersistableBundle().apply {
                    putBoolean(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ClipDescription.EXTRA_IS_SENSITIVE
                        else "android.content.extra.IS_SENSITIVE",
                        true,
                    )
                }
        }
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Opens the dialer with the number already in it.
 *
 * `ACTION_DIAL`, never `ACTION_CALL`: dialling needs no permission and leaves
 * the last press to the user, which is the right default for a number they may
 * have tapped by accident.
 */
private fun ComponentActivity.dial(number: String) {
    try {
        startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No dialer on this device", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Hands a URL to the phone's browser.
 *
 * Used for Google's consent screen, which is the one flow Atria deliberately
 * does not host: an OAuth password typed into a WebView the app controls is
 * exactly the shape of a phishing screen, and a real browser is what lets
 * someone check the address bar before typing it.
 */
private fun ComponentActivity.openInBrowser(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No browser on this device", Toast.LENGTH_SHORT).show()
    }
}

/** `ACTION_SENDTO` with a `mailto:` URI, so only mail apps offer to handle it. */
private fun ComponentActivity.composeEmail(address: String) {
    try {
        startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(address))))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No mail app installed", Toast.LENGTH_SHORT).show()
    }
}

