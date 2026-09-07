package `in`.binkgo.vdrive

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import `in`.binkgo.vdrive.media.MediaPermissions
import `in`.binkgo.vdrive.ui.AppScreen
import `in`.binkgo.vdrive.ui.AppUiState
import `in`.binkgo.vdrive.ui.AppViewModel
import `in`.binkgo.vdrive.ui.HomeShell
import `in`.binkgo.vdrive.ui.ProfileScreen
import `in`.binkgo.vdrive.ui.gallery.GalleryScreen
import `in`.binkgo.vdrive.ui.gallery.GalleryViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()
    private val gallery: GalleryViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface {
                    val state by viewModel.state.collectAsState()
                    val link by viewModel.openLink.collectAsState()
                    val galleryState by gallery.state.collectAsState()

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
                        drive = {
                            val drive = state as AppUiState.Drive
                            HomeShell(
                                uploadingCount = galleryState.uploadingCount,
                                queuedCount = galleryState.queued,
                                home = { padding ->
                                    GalleryScreen(
                                        state = galleryState,
                                        onGrantPermission = {
                                            permissionLauncher.launch(MediaPermissions.required())
                                        },
                                        onLoadMore = gallery::loadMore,
                                        onBackUp = gallery::backUp,
                                        onToggleSelection = gallery::toggleSelection,
                                        onToggleDay = gallery::toggleDay,
                                        onClearSelection = gallery::clearSelection,
                                        onBackUpSelected = gallery::backUpSelected,
                                        onOpen = gallery::open,
                                        onCloseViewer = gallery::closeViewer,
                                        padding = padding,
                                    )
                                },
                                profile = { padding ->
                                    ProfileScreen(
                                        user = drive.user,
                                        summary = drive.summary,
                                        gallery = galleryState,
                                        serverUrl = AppGraph.api(application).baseUrl,
                                        onRetryFailed = gallery::retryFailed,
                                        padding = padding,
                                    )
                                },
                            )
                        },
                    )
                }
            }
        }
    }
}
