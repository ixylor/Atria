package `in`.binkgo.atria

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import android.widget.Toast
import `in`.binkgo.atria.contacts.ContactSyncScheduler
import `in`.binkgo.atria.contacts.DeviceContacts
import `in`.binkgo.atria.media.LocalMedia
import `in`.binkgo.atria.media.MediaPermissions
import `in`.binkgo.atria.occasions.OccasionScheduler
import `in`.binkgo.atria.ui.contacts.ContactDetailScreen
import `in`.binkgo.atria.ui.contacts.ContactEditScreen
import `in`.binkgo.atria.ui.contacts.ContactsScreen
import `in`.binkgo.atria.ui.contacts.ContactsViewModel
import `in`.binkgo.atria.ui.today.TodayScreen
import `in`.binkgo.atria.ui.today.TodayViewModel
import `in`.binkgo.atria.ui.gallery.MediaViewer
import `in`.binkgo.atria.ui.AppScreen
import `in`.binkgo.atria.ui.AppUiState
import `in`.binkgo.atria.ui.AppViewModel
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

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()
    private val gallery: GalleryViewModel by viewModels()
    private val onboarding: OnboardingViewModel by viewModels()
    private val remoteGallery: RemoteGalleryViewModel by viewModels()
    private val contacts: ContactsViewModel by viewModels()
    private val today: TodayViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val darkTheme = isSystemInDarkTheme()
            AtriaTheme(darkTheme = darkTheme) {
                val state by viewModel.state.collectAsState()
                val link by viewModel.openLink.collectAsState()
                val galleryState by gallery.state.collectAsState()
                val remoteState by remoteGallery.state.collectAsState()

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


                    var contactsGranted by
                        remember { mutableStateOf(DeviceContacts.granted(this@MainActivity)) }
                    val contactsPermissionLauncher =
                        rememberLauncherForActivityResult(
                            ActivityResultContracts.RequestPermission()
                        ) { granted ->
                            contactsGranted = granted
                            // Syncing straight away is the point of having just
                            // said yes; waiting for tomorrow's periodic run
                            // would make the permission look like it did
                            // nothing.
                            if (granted) ContactSyncScheduler.syncNow(this@MainActivity)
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
                            uri?.let(contacts::setPhoto)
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
                    LaunchedEffect(signedInUserId) {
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

                                        // Read on first show rather than at
                                        // launch, and refreshed whenever the tab
                                        // is returned to: a birthday list that is
                                        // a day stale is worse than no list.
                                        LaunchedEffect(Unit) { today.refresh() }

                                        TodayScreen(
                                            state = todayState,
                                            onOpenContact = { id ->
                                                contacts.open(id)
                                                tab = Tab.Contacts
                                            },
                                            onRefresh = today::refresh,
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
                                            onCreate = contacts::startCreate,
                                            onImport = { contactPickerLauncher.launch(null) },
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

                                        Box(Modifier.fillMaxSize()) {
                                            DriveTab(
                                                gallery = remoteState,
                                                onLoadMore = remoteGallery::loadMore,
                                                onOpenPhoto = remoteGallery::open,
                                                padding = padding,
                                            )

                                            // The way to put something new in
                                            // Atria. The phone's photo grid is
                                            // no longer a place you browse, so
                                            // it opens from here — at the
                                            // moment you actually want to send
                                            // something — rather than sitting
                                            // in the tab bar all day.
                                            if (remoteState.selected == null) {
                                                ExtendedFloatingActionButton(
                                                    onClick = { showBackupPicker = true },
                                                    icon = {
                                                        Icon(
                                                            painterResource(
                                                                R.drawable.ic_backup
                                                            ),
                                                            contentDescription = null,
                                                        )
                                                    },
                                                    text = { Text("Back up photos") },
                                                    modifier =
                                                        Modifier.align(Alignment.BottomEnd)
                                                            .padding(
                                                                end = 16.dp,
                                                                bottom =
                                                                    padding
                                                                        .calculateBottomPadding() +
                                                                        16.dp,
                                                            ),
                                                )
                                            }
                                        }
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
                                            onAutoBackupFolderToggle =
                                                gallery::toggleAutoBackupFolder,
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
                                            onGrantContacts = {
                                                contactsPermissionLauncher.launch(
                                                    DeviceContacts.PERMISSION
                                                )
                                            },
                                            onSyncContacts = {
                                                ContactSyncScheduler.syncNow(this@MainActivity)
                                            },
                                            onResyncContacts = {
                                                ContactSyncScheduler.syncNow(
                                                    this@MainActivity,
                                                    force = true,
                                                )
                                            },
                                            padding = padding,
                                        )
                                    },
                                )

                                // Drawn over the shell rather than in place of
                                // it, so closing the viewer returns to the same
                                // tab at the same scroll position.
                                remoteState.viewing?.let { item ->
                                    RemoteViewer(
                                        item = item,
                                        previewUrl = remoteState.previewUrl(item),
                                        original = remoteState.original,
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

                                // The editor wins over the detail sheet: it is
                                // opened from it, and showing both would leave
                                // the user editing behind a read-only copy of
                                // what they are editing.
                                val draft = contactsState.editing
                                if (draft != null) {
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
}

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

/** `ACTION_SENDTO` with a `mailto:` URI, so only mail apps offer to handle it. */
private fun ComponentActivity.composeEmail(address: String) {
    try {
        startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(address))))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "No mail app installed", Toast.LENGTH_SHORT).show()
    }
}

