package `in`.binkgo.atria.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.R

enum class Tab {
    /** What is happening: occasions and who owes whom. The app's front door. */
    Today,
    Contacts,
    /** Bills now; savings goals later. */
    Money,
    /** What is on the server — and the way to put more there. */
    Drive,
    Settings,
}

/**
 * The signed-in shell: five bottom tabs over one screen each.
 *
 * Today comes first because that is what the app is for now — what is happening
 * and who owes whom. The phone's photo grid used to hold the front door and
 * then a tab of its own; it has neither now. It is not a place you browse, it
 * is where backups come *from*, so it opens from inside Atria at the moment you
 * want to send something. Automatic backup never needed the screen at all.
 *
 * The tab is hoisted rather than remembered here, because opening an album has
 * to set the filter and move tabs together.
 *
 * The badge sits on Drive: uploads are work headed for the server, so that is
 * the tab a user checks to see whether it arrived.
 */
@Composable
fun HomeShell(
    tab: Tab,
    onTabChange: (Tab) -> Unit,
    outstandingCount: Int,
    today: @Composable (PaddingValues) -> Unit,
    contacts: @Composable (PaddingValues) -> Unit,
    money: @Composable (PaddingValues) -> Unit,
    drive: @Composable (PaddingValues) -> Unit,
    settings: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            FloatingTabBar(tab = tab, onTabChange = onTabChange, outstanding = outstandingCount)
        },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            // Each tab gets the scaffold's insets and decides what to do with
            // them: the grids consume only the bottom (they scroll under the
            // status bar by design), the settings page pads all round.
            when (tab) {
                Tab.Today -> today(padding)
                Tab.Contacts -> contacts(padding)
                Tab.Money -> money(padding)
                Tab.Drive -> drive(padding)
                Tab.Settings -> settings(padding)
            }
        }
    }
}

/**
 * A bar that hovers over the content rather than sitting on the bottom edge.
 *
 * Detaching it costs a strip of screen and buys two things. Content runs to the
 * bottom of the display instead of stopping at a hard rule, so a photo grid
 * reads as continuing underneath rather than being cut off; and the bar reads
 * as a control laid on the app rather than as part of its frame, which is what
 * lets Today feel like a page instead of a tab in a filing cabinet.
 *
 * Built from a `Surface` and a `Row` rather than `NavigationBar`, because that
 * component paints its own full-width background and insets — exactly the two
 * things being undone here, so using it would mean fighting it.
 */
@Composable
private fun FloatingTabBar(tab: Tab, onTabChange: (Tab) -> Unit, outstanding: Int) {
    Box(
        Modifier.fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp, top = 4.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surface,
            // A real shadow, because the bar has to separate itself from
            // whatever scrolls beneath it without a rule to do the job.
            shadowElevation = 10.dp,
            tonalElevation = 0.dp,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth().height(60.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TabItem(
                    selected = tab == Tab.Today,
                    onClick = { onTabChange(Tab.Today) },
                    icon = R.drawable.ic_tab_today,
                    label = "Today",
                )
                TabItem(
                    selected = tab == Tab.Contacts,
                    onClick = { onTabChange(Tab.Contacts) },
                    icon = R.drawable.ic_tab_contacts,
                    label = "People",
                )
                TabItem(
                    selected = tab == Tab.Money,
                    onClick = { onTabChange(Tab.Money) },
                    icon = R.drawable.ic_tab_money,
                    label = "Money",
                )
                TabItem(
                    selected = tab == Tab.Drive,
                    onClick = { onTabChange(Tab.Drive) },
                    icon = R.drawable.ic_tab_drive,
                    label = "Atria",
                    // Work still to do is not a problem, and the default badge
                    // is the same red the app uses for a failure.
                    badge = if (outstanding > 0) outstanding.toString() else null,
                )
                TabItem(
                    selected = tab == Tab.Settings,
                    onClick = { onTabChange(Tab.Settings) },
                    icon = R.drawable.ic_tab_you,
                    label = "You",
                )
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
    val interaction = remember { MutableInteractionSource() }

    Row(
        Modifier.weight(if (selected) 1.45f else 1f)
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surface
            )
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.Tab,
                interactionSource = interaction,
                // No ripple: the pill behind a selected tab is the feedback,
                // and a ripple inside a rounded pill inside a rounded bar is
                // two shapes of acknowledgement for one tap.
                indication = null,
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint =
            if (selected) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant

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
            Icon(painterResource(icon), contentDescription = label, Modifier.size(21.dp), tint = tint)
        }

        // The label appears only on the selected tab. Five labels at this width
        // would either truncate or force the bar wider than the content it
        // floats over; the icons carry the rest, and the selected one says
        // where you are.
        if (selected) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = tint,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}
