package `in`.binkgo.vdrive.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import `in`.binkgo.vdrive.R

enum class Tab {
    Home,
    Albums,
    /** What is on the server, as opposed to Home, which is what is on the phone. */
    Drive,
    Profile,
}

/**
 * The signed-in shell: four bottom tabs over one screen each.
 *
 * The tab is hoisted rather than remembered here, because opening an album has
 * to move the user to the photo grid — an album is a filter on that grid, not a
 * screen of its own, so the navigation and the filter must be set together.
 *
 * The first three tabs read the same `GalleryViewModel`, which is why the badge can
 * show live upload progress while the user is looking at another tab: the work
 * is owned by the view model and the backup queue, not by whichever screen is
 * composed.
 */
@Composable
fun HomeShell(
    tab: Tab,
    onTabChange: (Tab) -> Unit,
    outstandingCount: Int,
    home: @Composable (PaddingValues) -> Unit,
    albums: @Composable (PaddingValues) -> Unit,
    drive: @Composable (PaddingValues) -> Unit,
    profile: @Composable (PaddingValues) -> Unit,
) {
    // Everything not yet finished, counted once each. Derived in GalleryState
    // so the three places that show this number cannot drift apart.
    val outstanding = outstandingCount

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Column {
                // A hairline instead of the bar's default tonal lift. Elevation
                // here would put a shadow across the bottom row of photographs
                // to separate a bar the user can already see.
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp,
                ) {
                    TabItem(
                        selected = tab == Tab.Home,
                        onClick = { onTabChange(Tab.Home) },
                        icon = R.drawable.ic_tab_photos,
                        label = "Photos",
                    )
                    TabItem(
                        selected = tab == Tab.Albums,
                        onClick = { onTabChange(Tab.Albums) },
                        icon = R.drawable.ic_tab_albums,
                        label = "Albums",
                    )
                    TabItem(
                        selected = tab == Tab.Drive,
                        onClick = { onTabChange(Tab.Drive) },
                        icon = R.drawable.ic_tab_drive,
                        label = "v-drive",
                    )
                    TabItem(
                        selected = tab == Tab.Profile,
                        onClick = { onTabChange(Tab.Profile) },
                        icon = R.drawable.ic_tab_you,
                        label = "You",
                        // Work still to do is not a problem, and the default
                        // badge is the same red the app uses for a failure.
                        badge = if (outstanding > 0) outstanding.toString() else null,
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            // Each tab gets the scaffold's insets and decides what to do with
            // them: the grids consume only the bottom (they scroll under the
            // status bar by design), the profile pads all round.
            when (tab) {
                Tab.Home -> home(padding)
                Tab.Albums -> albums(padding)
                Tab.Drive -> drive(padding)
                Tab.Profile -> profile(padding)
            }
        }
    }
}

@Composable
private fun RowScope.TabItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: Int,
    label: String,
    badge: String? = null,
) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = {
            BadgedBox(
                badge = {
                    if (badge != null) {
                        Badge(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ) {
                            Text(badge)
                        }
                    }
                }
            ) {
                Icon(painterResource(icon), contentDescription = null, Modifier.size(24.dp))
            }
        },
        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
        colors =
            NavigationBarItemDefaults.colors(
                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                selectedTextColor = MaterialTheme.colorScheme.onSurface,
                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
    )
}
