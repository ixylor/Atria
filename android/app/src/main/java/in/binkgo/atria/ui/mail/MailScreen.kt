package `in`.binkgo.atria.ui.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.mail.MailDates
import `in`.binkgo.atria.mail.MailSummary
import `in`.binkgo.atria.mail.categoryLabel

/**
 * The inbox.
 *
 * Smart is the default and the reason the feature exists: promotions and
 * newsletters are not hidden by a rule the user wrote, they are sorted out by
 * the classifier and simply absent until Everything is chosen.
 *
 * Connecting a mailbox is deliberately not here. It is an OAuth round trip
 * through a browser, it happens once, and building a second consent flow into
 * the phone to save one visit to the web app would be a great deal of
 * machinery for a thing done a single time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MailScreen(
    state: MailUiState,
    onView: (MailView) -> Unit,
    onOpen: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRefresh: () -> Unit,
    padding: PaddingValues,
) {
    val list = rememberLazyListState()

    // Paged off the scroll position rather than off the last row composing,
    // as the contacts list is: a row that scrolls past while a page is in
    // flight would never ask again, and the inbox would stop at fifty.
    val nearEnd by remember {
        derivedStateOf {
            val last =
                list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            last >= list.layoutInfo.totalItemsCount - 8
        }
    }
    LaunchedEffect(list) {
        snapshotFlow { nearEnd }.collect { if (it && state.nextCursor != null) onLoadMore() }
    }

    Box(Modifier.fillMaxSize().padding(padding)) {
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Mail", style = MaterialTheme.typography.headlineMedium)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (view in MailView.entries) {
                        FilterChip(
                            selected = state.view == view,
                            onClick = { onView(view) },
                            label = { Text(view.label) },
                        )
                    }
                }

                if (state.needsReconnect) {
                    // Worth its own line rather than a toast: syncing has
                    // stopped for that mailbox, and nothing else on screen
                    // would say so.
                    Text(
                        "A mailbox needs reconnecting — open Atria on the web to sign in again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            when {
                state.loading -> Centered { CircularProgressIndicator() }

                state.error != null ->
                    Centered {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(state.error, style = MaterialTheme.typography.bodyLarge)
                            Button(onClick = onRefresh) { Text("Try again") }
                        }
                    }

                state.needsAccount ->
                    Centered {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 32.dp),
                        ) {
                            Text("No mailbox yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Connect Gmail from Atria on the web, and your mail will appear here sorted.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                else ->
                    // Wrapped around the list rather than the whole tab, so
                    // the heading and filters stay put while the mail is
                    // pulled down.
                    PullToRefreshBox(
                        isRefreshing = state.refreshing,
                        onRefresh = onRefresh,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        LazyColumn(
                            state = list,
                            contentPadding = PaddingValues(bottom = 96.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (state.messages.isEmpty()) {
                                item {
                                    Box(
                                        Modifier.fillMaxWidth().padding(32.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            if (state.view == MailView.Smart)
                                                "Nothing important right now. Try Everything."
                                            else "No mail here.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            items(state.messages, key = { it.id }) { message ->
                                MailRow(message = message, onOpen = { onOpen(message.id) })
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    thickness = 0.5.dp,
                                )
                            }

                            if (state.loadingMore) {
                                item {
                                    Box(
                                        Modifier.fillMaxWidth().padding(16.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(Modifier.size(22.dp))
                                    }
                                }
                            }
                        }
                    }
            }
        }
    }
}

@Composable
private fun MailRow(message: MailSummary, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // A dot rather than bold text alone: unread is the one thing scanned
        // for, and weight is hard to see at a glance on a small screen.
        Box(
            Modifier.padding(top = 6.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(
                    if (message.isRead) Color.Transparent else MaterialTheme.colorScheme.primary
                )
        )
        Spacer(Modifier.width(12.dp))

        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    message.sender,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (message.isRead) FontWeight.Normal else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    MailDates.listLabel(message.sentAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                message.subject ?: "(no subject)",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (message.isRead) FontWeight.Normal else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            message.snippet?.takeIf { it.isNotBlank() }?.let { snippet ->
                Text(
                    snippet,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val label =
                when {
                    // Shown rather than hidden: it is why an unsorted message
                    // is sitting in the smart view.
                    message.importance == null -> "Sorting…"
                    else -> categoryLabel(message.category)
                }

            if (label != null || message.importance == "high") {
                Spacer(Modifier.size(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (message.importance == "high") Pill("Important", emphasised = true)
                    label?.let { Pill(it) }
                }
            }
        }
    }
}

@Composable
private fun Pill(text: String, emphasised: Boolean = false) {
    Surface(
        shape = CircleShape,
        color =
            if (emphasised) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color =
                if (emphasised) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

private val MailView.label: String
    get() =
        when (this) {
            MailView.Smart -> "Smart"
            MailView.Unread -> "Unread"
            MailView.Everything -> "Everything"
        }
