package `in`.binkgo.vdrive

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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import android.widget.Toast
import `in`.binkgo.vdrive.media.LocalMedia
import `in`.binkgo.vdrive.media.MediaPermissions
import `in`.binkgo.vdrive.ui.gallery.MediaViewer
import `in`.binkgo.vdrive.ui.AppScreen
import `in`.binkgo.vdrive.ui.AppUiState
import `in`.binkgo.vdrive.ui.AppViewModel
import `in`.binkgo.vdrive.ui.HomeShell
import `in`.binkgo.vdrive.ui.Tab
import `in`.binkgo.vdrive.ui.albums.AlbumsScreen
import `in`.binkgo.vdrive.ui.drive.DriveAlbumsViewModel
import `in`.binkgo.vdrive.ui.drive.DriveTab
import `in`.binkgo.vdrive.ui.drive.RemoteGalleryViewModel
import `in`.binkgo.vdrive.ui.drive.RemoteViewer
import `in`.binkgo.vdrive.ui.ProfileScreen
import `in`.binkgo.vdrive.ui.gallery.GalleryScreen
import `in`.binkgo.vdrive.ui.gallery.GalleryViewModel
import `in`.binkgo.vdrive.ui.onboarding.OnboardingScreen
import `in`.binkgo.vdrive.ui.onboarding.OnboardingViewModel
import `in`.binkgo.vdrive.ui.theme.SystemBarIcons
import `in`.binkgo.vdrive.ui.theme.VDriveTheme

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()
    private val gallery: GalleryViewModel by viewModels()
    private val onboarding: OnboardingViewModel by viewModels()
    private val remoteGallery: RemoteGalleryViewModel by viewModels()
    private val driveAlbums: DriveAlbumsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val darkTheme = isSystemInDarkTheme()
            VDriveTheme(darkTheme = darkTheme) {
                val state by viewModel.state.collectAsState()
                val link by viewModel.openLink.collectAsState()
                val galleryState by gallery.state.collectAsState()
                val remoteState by remoteGallery.state.collectAsState()
                val albumsState by driveAlbums.state.collectAsState()

                // Handing a link to the share sheet is an Activity's job,
                // not a view model's. The state field is cleared as soon as
                // it is consumed, so a rotation cannot fire the sheet twice.
                LaunchedEffect(albumsState.linkToShare) {
                    albumsState.linkToShare?.let { link ->
                        shareLink(link)
                        driveAlbums.linkShared()
                    }
                }

                LaunchedEffect(albumsState.message) {
                    albumsState.message?.let { text ->
                        Toast.makeText(this@MainActivity, text, Toast.LENGTH_SHORT).show()
                        driveAlbums.messageShown()
                    }
                }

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

                    // Hoisted out of HomeShell because opening an album has to
                    // set the filter and move tabs together. rememberSaveable
                    // so a rotation comes back to the tab the user was on.
                    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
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
                    // upload one person's photos into another's v-drive.
                    val signedInUserId = (state as? AppUiState.Drive)?.user?.id
                    LaunchedEffect(signedInUserId) {
                        signedInUserId?.let(gallery::onSignedInUserChanged)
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
                                    home = { padding ->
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
                                        DriveTab(
                                            gallery = remoteState,
                                            albums = albumsState,
                                            onLoadMore = remoteGallery::loadMore,
                                            onOpenPhoto = remoteGallery::open,
                                            onStartSelecting = remoteGallery::startSelecting,
                                            onClearSelection = remoteGallery::clearSelection,
                                            onCreateAlbum = { name ->
                                                driveAlbums.createFromSelection(
                                                    name = name,
                                                    nodeIds =
                                                        remoteState.selected.orEmpty().toList(),
                                                    onCreated = remoteGallery::clearSelection,
                                                )
                                            },
                                            onRefreshAlbums = driveAlbums::refresh,
                                            onOpenAlbum = driveAlbums::open,
                                            onCloseAlbum = driveAlbums::closeAlbum,
                                            onCreateLink = driveAlbums::createPublicLink,
                                            onShareTelegram = driveAlbums::shareWithTelegram,
                                            onShareExisting = driveAlbums::shareExistingLink,
                                            onRevoke = driveAlbums::revoke,
                                            onDeleteAlbum = driveAlbums::deleteOpenAlbum,
                                            padding = padding,
                                        )
                                    },
                                    albums = { padding ->
                                        AlbumsScreen(
                                            albums = galleryState.albums,
                                            loading = galleryState.albumsLoading,
                                            // An album is a filter on the photo
                                            // grid, so opening one has to move
                                            // the user there — leaving them on
                                            // this tab would apply a filter they
                                            // cannot see.
                                            onOpen = { album ->
                                                gallery.openAlbum(album)
                                                tab = Tab.Home
                                            },
                                            padding = padding,
                                        )
                                    },
                                    profile = { padding ->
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
 * Offers a share link to whatever the user shares with.
 *
 * `ACTION_SEND` with a chooser rather than copying to the clipboard: the
 * point of making a link is to send it to someone, and a clipboard copy makes
 * the user find the app themselves. The chooser is explicit so a previously
 * chosen default cannot swallow the link silently.
 */
private fun ComponentActivity.shareLink(link: String) {
    val intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, link)
        }
    startActivity(Intent.createChooser(intent, "Share album"))
}
