package `in`.binkgo.atria.ui.contacts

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.contacts.ContactSummary
import `in`.binkgo.atria.contacts.ContactsRepository

/**
 * The address book.
 *
 * There is no top app bar. A bar here would spend the top of the screen on the
 * word "Contacts" above a list of names that already says so — the search field
 * is the only control this screen needs, so it gets the space instead and the
 * heading sits above it as plain type, the way every other tab in this app does
 * it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsScreen(
    state: ContactsUiState,
    onQueryChange: (String) -> Unit,
    onOpen: (String) -> Unit,
    onLoadMore: () -> Unit,
    /** Re-reads the list from the top. Wired to the pull gesture. */
    onRefresh: () -> Unit,
    onCreate: () -> Unit,
    /** Opens the system contact picker. Wired by the Activity, which owns intents. */
    onImport: () -> Unit,
    padding: PaddingValues,
) {
    val list = rememberLazyListState()
    val photoUrl = rememberContactPhotoUrl()

    // Paged off the scroll position rather than off the last row's
    // composition: a row that scrolls past while a page is in flight would
    // never ask a second time, and the list would quietly stop at 50 people.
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
                Text("People", style = MaterialTheme.typography.headlineMedium)

                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    placeholder = { Text("Search names, numbers, places") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            when {
                state.loading && !state.loadedOnce ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    }

                state.error != null && state.contacts.isEmpty() ->
                    ListMessage(
                        title = state.error,
                        // Named explicitly. An outage that reads as an empty
                        // address book is the one failure this screen must
                        // never commit.
                        body =
                            "Your contacts are safe on the server — this phone just " +
                                "could not reach it.",
                        action = "Try again",
                        onAction = onLoadMore,
                    )

                state.isEmpty && state.isSearching ->
                    ListMessage(
                        title = "Nothing matches “${state.query}”",
                        body = "Try part of a first name, a number, or the name of a company.",
                    )

                state.isEmpty ->
                    ListMessage(
                        title = "No one here yet",
                        body =
                            "Add someone by hand, or let Atria bring across the contacts " +
                                "already on this phone.",
                    )

                else ->
                    // Wrapped around the list rather than the whole tab, so the
                    // search field above stays put while the names underneath
                    // are pulled down.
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
                        items(state.contacts, key = { it.id }) { contact ->
                            ContactRow(
                                contact = contact,
                                photoUrl = photoUrl,
                                photoVersion = state.photoVersion,
                                opening = state.openingId == contact.id,
                                onOpen = { onOpen(contact.id) },
                            )
                        }

                        // Not while refreshing: that spinner belongs at the top
                        // with the gesture that started it, and one at each end
                        // of the list looks like two different loads.
                        if (state.loading && !state.refreshing) {
                            item(key = "paging") {
                                Box(
                                    Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                    )
                                }
                            }
                        }
                    }
                    }
            }
        }

        // One button, two ways to end up with a new person.
        //
        // A second floating button beside this one spent a permanent corner of
        // every screen on the rarer of the two actions, and read as an unrelated
        // control rather than as the other half of "add someone". Both are the
        // same intent, so they share the same target and the choice is made
        // after the tap.
        Box(Modifier.align(Alignment.BottomEnd).padding(20.dp)) {
            var menuOpen by remember { mutableStateOf(false) }

            FloatingActionButton(
                onClick = { menuOpen = true },
                shape = MaterialTheme.shapes.large,
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Add a contact")
            }

            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("New contact") },
                    onClick = {
                        menuOpen = false
                        onCreate()
                    },
                )
                // Offered separately from the address-book sync in Settings on
                // purpose: the picker grants access to just the contact chosen,
                // so this works for someone who will not hand over the whole
                // book.
                DropdownMenuItem(
                    text = { Text("Import from phone") },
                    onClick = {
                        menuOpen = false
                        onImport()
                    },
                )
            }
        }
    }
}

/**
 * One person: a face, a name, and the single most useful way to reach them.
 *
 * Only one secondary line, chosen in the order someone would actually use it.
 * Stacking number *and* email *and* company would triple the row height to show
 * two things nobody scanning a list is reading.
 */
@Composable
private fun ContactRow(
    contact: ContactSummary,
    photoUrl: (String, String) -> String,
    photoVersion: Int,
    /** This row's contact is being fetched. Says so, and stops a second tap. */
    opening: Boolean,
    onOpen: () -> Unit,
) {
    Column(
        // Not merely disabled-looking: a second tap during the fetch used to
        // start a second one, and the guard belongs on the thing being tapped
        // as well as in the view model.
        if (opening) Modifier else Modifier.clickable(onClick = onOpen)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ContactAvatar(
                name = contact.displayName,
                url =
                    if (contact.hasPhoto) {
                        photoUrl(contact.id, "preview").withPhotoVersion(photoVersion)
                    } else {
                        null
                    },
                size = 44.dp,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    contact.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val secondary =
                    contact.phone ?: contact.email ?: contact.organization
                secondary?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (opening) {
                Spacer(Modifier.width(12.dp))
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.padding(start = 78.dp),
        )
    }
}

/** A stated result, not a spinner-shaped hole. Centred, quiet, with a way out. */
@Composable
private fun ListMessage(
    title: String,
    body: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 48.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (action != null && onAction != null) {
            TextButton(onClick = onAction, contentPadding = PaddingValues(0.dp)) { Text(action) }
        }
    }
}

/**
 * Builds the URL for a contact's photo.
 *
 * The bytes sit behind the session cookie, so they can only be fetched by the
 * app's own OkHttp client — which is exactly what `AtriaApp.newImageLoader`
 * hands Coil process-wide. That means a plain [AsyncImage] on one of these URLs
 * is already authenticated; building a second [coil.ImageLoader] here would
 * quietly undo it and turn every avatar into a 401.
 */
@Composable
internal fun rememberContactPhotoUrl(): (String, String) -> String {
    val context = LocalContext.current
    // The repository is a thin wrapper over the shared client, so this costs
    // nothing beyond the reference it holds.
    val repository = remember(context) { ContactsRepository(AppGraph.api(context)) }
    return remember(repository) { { id, variant -> repository.photoUrl(id, variant) } }
}

/**
 * Makes a changed picture a changed URL.
 *
 * A contact's photo URL is derived from its id, so replacing the image does not
 * move it, and Coil — correctly, by its own rules — goes on serving the bitmap
 * it already has. [ContactsUiState.photoVersion] is the only thing that moves
 * when the picture does, so it is what the cache gets to key on.
 *
 * Appended with `&`, not `?`: [ContactsRepository.photoUrl] already carries a
 * `?variant=` query, and a second `?` would make the whole thing a URL the
 * server reads the variant out of wrong.
 */
internal fun String.withPhotoVersion(version: Int): String = "$this&v=$version"

/**
 * A face when there is one, initials when there is not.
 *
 * Initials sit in `primaryContainer` rather than a colour derived from the
 * name. Per-person hashed colours look lively in a mock-up and turn a real
 * address book into confetti — and the one thing a list of forty rows needs is
 * for the names to be the only thing moving.
 */
@Composable
internal fun ContactAvatar(name: String, url: String?, size: Dp) {
    Box(
        Modifier.size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AsyncImage(
                model =
                    ImageRequest.Builder(LocalContext.current)
                        .data(url)
                        .crossfade(false)
                        .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                initialsOf(name),
                // Scaled off the circle so one helper serves the 44dp list row
                // and the 96dp detail header without two sets of styles.
                fontSize = (size.value * 0.36f).sp,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

/** At most two letters: "Vikas Patel" → "VP", "Anand" → "A", "" → "?". */
internal fun initialsOf(name: String): String {
    val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return when {
        words.isEmpty() -> "?"
        words.size == 1 -> words[0].take(1).uppercase()
        else -> (words.first().take(1) + words.last().take(1)).uppercase()
    }
}
