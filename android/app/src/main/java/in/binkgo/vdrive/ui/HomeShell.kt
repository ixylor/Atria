package `in`.binkgo.vdrive.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

enum class Tab {
    Home,
    Profile,
}

/**
 * The signed-in shell: two bottom tabs over one screen each.
 *
 * The tab selection is `rememberSaveable` so a rotation or a process-death
 * restore comes back to the tab the user was on, rather than snapping home.
 *
 * Both tabs read the same `GalleryViewModel`, which is why the badge can show
 * live upload progress while the user is looking at the profile tab — the work
 * is owned by the view model, not by whichever screen is composed.
 */
@Composable
fun HomeShell(
    uploadingCount: Int,
    queuedCount: Int,
    home: @Composable (PaddingValues) -> Unit,
    profile: @Composable (PaddingValues) -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }

    // What the badge is counting: everything not yet finished. The in-flight
    // item is not in the queue any more, so queued alone would read "0" during
    // the last upload and look like nothing was happening.
    val outstanding = uploadingCount + queuedCount

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == Tab.Home,
                    onClick = { tab = Tab.Home },
                    icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                    label = { Text("Photos") },
                )
                NavigationBarItem(
                    selected = tab == Tab.Profile,
                    onClick = { tab = Tab.Profile },
                    icon = {
                        BadgedBox(
                            badge = {
                                if (outstanding > 0) Badge { Text(outstanding.toString()) }
                            }
                        ) {
                            Icon(Icons.Filled.Person, contentDescription = null)
                        }
                    },
                    label = { Text("You") },
                )
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            // Each tab gets the scaffold's insets and decides what to do with
            // them: the gallery consumes only the bottom (it scrolls under the
            // status bar by design), the profile pads all round.
            when (tab) {
                Tab.Home -> home(padding)
                Tab.Profile -> profile(padding)
            }
        }
    }
}
