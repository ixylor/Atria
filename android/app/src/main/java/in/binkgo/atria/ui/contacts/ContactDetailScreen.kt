package `in`.binkgo.atria.ui.contacts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import `in`.binkgo.atria.contacts.ContactDetail
import `in`.binkgo.atria.contacts.ContactFieldDto
import `in`.binkgo.atria.contacts.PartialDate
import `in`.binkgo.atria.ledger.LedgerEntry
import `in`.binkgo.atria.ledger.Money
import `in`.binkgo.atria.ui.theme.AtriaBrand
import `in`.binkgo.atria.ui.wishes.WishTarget

/**
 * One person, full screen.
 *
 * A sheet over the shell rather than a route of its own: the tab bar underneath
 * is irrelevant while you are looking at someone, and dismissing has to be a
 * single gesture — system back included, hence [BackHandler].
 *
 * Nothing here starts an Intent. Dialling and mailing are handed out as
 * [onCall] / [onEmail] so the Activity owns every departure from the app; a
 * composable that fires `startActivity` on its own is a composable that fires
 * it again on the next recomposition after the dialler is dismissed.
 */
@Composable
fun ContactDetailScreen(
    state: ContactsUiState,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCall: (String) -> Unit,
    onEmail: (String) -> Unit,
    onAddEntry: (direction: String, amountMinor: Long, occurredOn: String, note: String?) -> Unit,
    onSettleUp: () -> Unit,
    onDeleteEntry: (String) -> Unit,
    /** Opens the system image picker. The Activity owns intents; this screen never does. */
    onPickPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    /** Non-null only when this contact has an occasion today — the reason the Wish button exists at all. */
    todayOccasion: WishTarget?,
    onWish: () -> Unit,
) {
    BackHandler(onBack = onBack)

    val detail = state.open
    val photoUrl = rememberContactPhotoUrl()
    var confirmingDelete by remember { mutableStateOf(false) }

    if (detail == null) {
        // A whole screen, not a bare spinner on a blank ground. This state is
        // now reachable for as long as the fetch takes — the sheet opens on the
        // tap rather than on the answer — so it needs the one control that must
        // never be missing: the way back out of it.
        LoadingContact(onBack = onBack)
        return
    }

    val scroll = rememberScrollState()

    // Measured rather than assumed, because the header is a square of the
    // screen's width when there is a photograph and a fixed band when there is
    // not — two different heights, and the bar has to know which one it is
    // fading in over.
    var headerHeight by remember { mutableIntStateOf(0) }
    val barHeight = with(LocalDensity.current) { TOP_BAR_HEIGHT.toPx() }

    /**
     * 0 while the photograph still fills the top of the screen, 1 once it has
     * scrolled away entirely. Everything the bar does — its ground, its icon
     * colour, whether it shows the name — is a function of this one number, so
     * they can never disagree with each other mid-scroll.
     */
    val collapsed by remember {
        derivedStateOf {
            val travel = headerHeight - barHeight
            if (travel <= 0f) 0f else (scroll.value / travel).coerceIn(0f, 1f)
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(scroll)
                // Only the bottom inset. The header is meant to run up under
                // the status bar — that is the whole difference between a page
                // with a photograph on it and a photograph on a page.
                .navigationBarsPadding()
                .padding(bottom = 40.dp),
        ) {
            ProfileHeader(
                detail = detail,
                photoUrl =
                    if (detail.hasPhoto) {
                        // The original, not the preview: at the full width of
                        // the screen a 256px thumbnail is visibly soft.
                        photoUrl(detail.id, "original").withPhotoVersion(state.photoVersion)
                    } else {
                        null
                    },
                saving = state.photoSaving,
                modifier = Modifier.onSizeChanged { headerHeight = it.height },
            )

            Spacer(Modifier.height(18.dp))

        // The fields the server holds, grouped the way a person thinks about
        // them. `phone`/`email` on the detail are the server's own summary of
        // the same list, so they are only used when there are no fields at all
        // — otherwise every number would appear twice.
        val grouped = detail.fields.groupBy { it.kind }
        val phones = grouped["phone"].orEmpty()
        val emails = grouped["email"].orEmpty()

        if (phones.isEmpty() && detail.phone != null) {
            FieldSection("Phone") {
                ActionRow("phone", detail.phone!!, onTap = { onCall(detail.phone!!) })
            }
        } else {
            FieldSection("Phone", phones) { field ->
                ActionRow(field.label ?: "phone", field.value, onTap = { onCall(field.value) })
            }
        }

        if (emails.isEmpty() && detail.email != null) {
            FieldSection("Email") {
                ActionRow("email", detail.email!!, onTap = { onEmail(detail.email!!) })
            }
        } else {
            FieldSection("Email", emails) { field ->
                ActionRow(field.label ?: "email", field.value, onTap = { onEmail(field.value) })
            }
        }

        FieldSection("Address", grouped["address"].orEmpty()) { field ->
            ActionRow(field.label ?: "address", field.value, onTap = null)
        }
        FieldSection("Website", grouped["url"].orEmpty()) { field ->
            ActionRow(field.label ?: "website", field.value, onTap = null)
        }

        val other =
            detail.fields.filter { it.kind !in setOf("phone", "email", "address", "url") }
        FieldSection("Other", other) { field ->
            ActionRow(field.label ?: field.kind, field.value, onTap = null)
        }

        val birthday = PartialDate.of(detail.birthday, detail.birthdayHasYear)
        val anniversary = PartialDate.of(detail.anniversary, detail.anniversaryHasYear)
        if (birthday != null || anniversary != null) {
            SectionHeading("Dates")
            FieldCard {
                birthday?.let { ActionRow("birthday", formatPartialDate(it), onTap = null) }
                if (birthday != null && anniversary != null) RowDivider()
                anniversary?.let {
                    ActionRow("anniversary", formatPartialDate(it), onTap = null)
                }
            }
        }

        detail.notes?.takeIf { it.isNotBlank() }?.let { notes ->
            SectionHeading("Notes")
            FieldCard {
                Text(
                    notes,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                )
            }
        }

            UdharSection(
                state = state,
                onAddEntry = onAddEntry,
                onSettleUp = onSettleUp,
                onDeleteEntry = onDeleteEntry,
            )
        }

        // Last, so it lays over the scrolling content rather than under it.
        ProfileTopBar(
            title = detail.displayName,
            collapsed = collapsed,
            // With no photograph the header is a pale panel, so white icons
            // would be invisible on it. `overPhoto` is what decides whether
            // there is anything dark to sit on, not whether we are at the top.
            overPhoto = detail.hasPhoto,
            onBack = onBack,
            onEdit = onEdit,
            onDelete = { confirmingDelete = true },
            hasPhoto = detail.hasPhoto,
            photoBusy = state.photoSaving,
            onPickPhoto = onPickPhoto,
            onRemovePhoto = onRemovePhoto,
            showWish = todayOccasion != null,
            onWish = onWish,
        )
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("Delete ${detail.displayName}?") },
            text = {
                Text(
                    "Their details and their udhar history go with them. " +
                        "This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        onDelete()
                    },
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text("Keep") }
            },
        )
    }
}

/** The detail screen with nothing in it yet — same chrome, so nothing jumps on arrival. */
@Composable
private fun LoadingContact(onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.Close, contentDescription = "Close")
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
    }
}

/**
 * Money owed, in either direction.
 *
 * The balance is set in display type because it is the answer to the only
 * question anyone opens this section to ask. The entries below it are evidence,
 * and are sized like evidence.
 */
@Composable
private fun UdharSection(
    state: ContactsUiState,
    onAddEntry: (String, Long, String, String?) -> Unit,
    onSettleUp: () -> Unit,
    onDeleteEntry: (String) -> Unit,
) {
    val ledger = state.ledger
    var adding by remember { mutableStateOf(false) }
    var confirmingEntry by remember { mutableStateOf<LedgerEntry?>(null) }

    SectionHeading("Udhar")

    if (ledger == null) {
        Text(
            "Loading…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        return
    }

    val balance = ledger.balanceMinor

    // The form closes on the entry actually landing, not on the tap.
    //
    // The view model appends the saved entry the moment the server accepts it,
    // so a growing list is the one signal that means "it worked" — and a failed
    // save leaves the form open with everything still typed into it, which is
    // the whole reason not to close on submit.
    var entriesAtSubmit by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(ledger.entries.size, state.ledgerSaving) {
        val before = entriesAtSubmit ?: return@LaunchedEffect
        if (ledger.entries.size > before) {
            adding = false
            entriesAtSubmit = null
        } else if (!state.ledgerSaving) {
            entriesAtSubmit = null
        }
    }

    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = 14.dp)
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            Money.format(if (balance < 0) -balance else balance, ledger.currency),
            style = MaterialTheme.typography.displaySmall,
            // Taken from the scheme rather than a literal red/green: `tertiary`
            // is this app's "proof / in your favour" colour and `error` its
            // "this is against you" one, and both are already contrast-checked
            // for the light and dark grounds.
            color =
                when {
                    balance > 0 -> MaterialTheme.colorScheme.tertiary
                    balance < 0 -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                },
        )
        Text(
            when {
                balance > 0 -> "owed to you"
                balance < 0 -> "you owe"
                else -> "all square"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 4.dp),
        ) {
            Button(
                onClick = { adding = !adding },
                enabled = !state.ledgerSaving,
                shape = MaterialTheme.shapes.small,
            ) {
                Text(if (adding) "Cancel" else "Add entry")
            }
            // Hidden at zero: there is nothing to settle, and a live button
            // that does nothing is worse than no button.
            if (balance != 0L) {
                OutlinedButton(
                    onClick = onSettleUp,
                    enabled = !state.ledgerSaving,
                    shape = MaterialTheme.shapes.small,
                ) {
                    if (state.ledgerSaving && !adding) {
                        CircularProgressIndicator(
                            Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = LocalContentColor.current,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("Settle up")
                }
            }
        }

        if (adding) {
            AddEntryForm(
                currency = ledger.currency,
                saving = state.ledgerSaving,
                onSubmit = { direction, amountMinor, occurredOn, note ->
                    entriesAtSubmit = ledger.entries.size
                    onAddEntry(direction, amountMinor, occurredOn, note)
                },
            )
        }

        if (ledger.entries.isEmpty()) {
            Text(
                "Nothing lent or borrowed yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        } else {
            Spacer(Modifier.height(2.dp))
            ledger.entries.forEach { entry ->
                LedgerRow(entry = entry, onDelete = { confirmingEntry = entry })
            }
        }
    }

    // Confirmed for the same reason deleting the contact is: this is money, the
    // balance above moves the instant it goes, and there is no undo. The row's
    // delete is a small icon inside a scrolling list, which is exactly the kind
    // of target a thumb finds by accident.
    confirmingEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { confirmingEntry = null },
            title = {
                Text("Delete ${Money.format(entry.amountMinor, entry.currency)}?")
            },
            text = {
                Text(
                    if (entry.direction == "lent") {
                        "This entry says you lent it. Removing it lowers what you are owed."
                    } else {
                        "This entry says you borrowed it. Removing it lowers what you owe."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingEntry = null
                        onDeleteEntry(entry.id)
                    },
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingEntry = null }) { Text("Keep") }
            },
        )
    }
}

@Composable
private fun LedgerRow(entry: LedgerEntry, onDelete: () -> Unit) {
    val lent = entry.direction == "lent"

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (lent) "You lent" else "You borrowed",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                listOfNotNull(entry.occurredOn, entry.note?.takeIf { it.isNotBlank() })
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            Money.format(entry.amountMinor, entry.currency),
            style = MaterialTheme.typography.titleSmall,
            color =
                if (lent) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
        )
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Filled.Close,
                contentDescription = "Delete this entry",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * Amount, direction, date, note.
 *
 * The amount is parsed with [Money.parseMinor] on submit and the error is shown
 * under the field rather than in a dialog: whatever was typed stays on screen
 * next to the complaint about it, which is the only way someone can see what
 * was wrong with it.
 */
@Composable
private fun AddEntryForm(
    currency: String,
    /** The write is in flight. The form stays put and the button says so. */
    saving: Boolean,
    onSubmit: (direction: String, amountMinor: Long, occurredOn: String, note: String?) -> Unit,
) {
    var amount by remember { mutableStateOf("") }
    var lent by remember { mutableStateOf(true) }
    var occurredOn by remember { mutableStateOf(localIsoDate()) }
    var note by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = amount,
            onValueChange = {
                amount = it
                error = null
            },
            label = { Text("Amount ($currency)") },
            singleLine = true,
            isError = error != null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = lent,
                onClick = { lent = true },
                label = { Text("I lent") },
            )
            FilterChip(
                selected = !lent,
                onClick = { lent = false },
                label = { Text("I borrowed") },
            )
        }

        OutlinedTextField(
            value = occurredOn,
            onValueChange = { occurredOn = it },
            label = { Text("Date") },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            label = { Text("Note (optional)") },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            onClick = {
                val minor = Money.parseMinor(amount)
                when {
                    minor == null -> error = "That isn't an amount — try 250 or 250.50"
                    minor <= 0L -> error = "An entry needs an amount above zero"
                    else ->
                        onSubmit(
                            if (lent) "lent" else "borrowed",
                            minor,
                            occurredOn,
                            note.trim().ifBlank { null },
                        )
                }
            },
            enabled = !saving,
            shape = MaterialTheme.shapes.small,
        ) {
            if (saving) {
                CircularProgressIndicator(
                    Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    // Otherwise it draws in `primary` on top of a `primary`
                    // button and is simply not there.
                    color = LocalContentColor.current,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(if (saving) "Saving…" else "Save entry")
        }
    }
}

/** The height of the overlaid bar, and so the distance the header has to travel. */
private val TOP_BAR_HEIGHT = 52.dp

/**
 * The height of the header when there is no photograph.
 *
 * Deliberately shorter than the square a photograph gets. A full-width square
 * of a single letter is a lot of emptiness to scroll past, and the initials
 * block is not a picture — pretending it is one only makes the absence louder.
 */
private val EMPTY_HEADER_HEIGHT = 232.dp

/**
 * The photograph, at the width of the screen, with the name written on it.
 *
 * Square rather than some cinematic ratio because a square is what a portrait
 * taken on a phone survives being cropped to, and because the same crop feeds
 * the circular avatar in the list — one set of bytes, two shapes, no second
 * decision about what part of someone's face matters.
 *
 * The name sits on the picture rather than under it so that the first screenful
 * is the person rather than a photograph followed by a caption.
 */
@Composable
private fun ProfileHeader(
    detail: ContactDetail,
    photoUrl: String?,
    saving: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxWidth()
            .then(
                if (photoUrl != null) Modifier.aspectRatio(1f)
                else Modifier.height(EMPTY_HEADER_HEIGHT)
            )
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        if (photoUrl != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(photoUrl).build(),
                contentDescription = detail.displayName,
                // Crop, not Fit: the image was already cropped square on the
                // way up, so this only ever trims rounding error — and Fit
                // would letterbox anything that slipped through.
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )

            // A scrim under the text only, not over the whole picture. Enough
            // to guarantee the name is legible on a bright photograph without
            // dimming the face it is written across.
            Box(
                Modifier.fillMaxWidth()
                    .fillMaxSize(0.55f)
                    .align(Alignment.BottomStart)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            1f to AtriaBrand.PhotoScrim,
                        )
                    )
            )

            Column(
                Modifier.align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    detail.displayName,
                    style = MaterialTheme.typography.headlineMedium,
                    color = AtriaBrand.OnPhoto,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                subtitleOf(detail)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AtriaBrand.OnPhotoMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize()
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                ContactAvatar(name = detail.displayName, url = null, size = 104.dp)
                Spacer(Modifier.height(14.dp))
                Text(
                    detail.displayName,
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                subtitleOf(detail)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (saving) {
            // Across the whole header rather than a corner spinner: an encode
            // plus two uploads is long enough that the picture on screen is
            // knowably out of date, and saying so is better than leaving the
            // old one looking current.
            Box(
                Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    Modifier.size(28.dp),
                    strokeWidth = 2.dp,
                    color = AtriaBrand.OnPhoto,
                )
            }
        }
    }
}

/**
 * Back, the name, and everything you can do to this person.
 *
 * It starts transparent over the photograph and becomes an ordinary opaque bar
 * as that photograph scrolls away, which is why every colour here is
 * interpolated on [collapsed] rather than switched at a threshold: a hard swap
 * mid-scroll reads as a flicker.
 *
 * Edit, delete and the photo actions share one menu because none of them is
 * what someone opened this screen to do. Putting Delete in the top-right as a
 * permanently visible red word — which is what this screen used to do — is an
 * invitation to destroy an address book by mis-tap.
 */
@Composable
private fun ProfileTopBar(
    title: String,
    collapsed: Float,
    overPhoto: Boolean,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    hasPhoto: Boolean,
    photoBusy: Boolean,
    onPickPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    /** Whether this contact has an occasion today — the only time the Wish button appears here. */
    showWish: Boolean,
    onWish: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }

    val expandedTint = if (overPhoto) AtriaBrand.OnPhoto else MaterialTheme.colorScheme.onSurface
    val tint = lerp(expandedTint, MaterialTheme.colorScheme.onSurface, collapsed)

    Box(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = collapsed))
            .statusBarsPadding()
    ) {
        // A gradient under the icons for as long as they are white, for the
        // same reason the name gets one: a pale sky in the top of a photograph
        // would otherwise swallow the way back out of this screen.
        if (overPhoto && collapsed < 1f) {
            Box(
                Modifier.fillMaxWidth()
                    .height(TOP_BAR_HEIGHT)
                    .background(
                        Brush.verticalGradient(
                            0f to AtriaBrand.PhotoScrim.copy(alpha = 0.55f * (1f - collapsed)),
                            1f to Color.Transparent,
                        )
                    )
            )
        }

        Row(
            Modifier.fillMaxWidth().height(TOP_BAR_HEIGHT).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = tint)
            }

            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                // Fades in only once the name on the photograph has gone, so
                // the two are never on screen at the same time saying the same
                // thing in two different places.
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = collapsed),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            if (showWish) {
                FilledTonalButton(onClick = onWish, shape = MaterialTheme.shapes.small) {
                    Text("Wish")
                }
                Spacer(Modifier.width(4.dp))
            }

            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = tint)
                }

                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Edit") },
                        onClick = {
                            menuOpen = false
                            onEdit()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(if (hasPhoto) "Change photo" else "Add photo") },
                        enabled = !photoBusy,
                        onClick = {
                            menuOpen = false
                            onPickPhoto()
                        },
                    )
                    // Only offered when there is something to remove — an item
                    // that would do nothing is worse than a shorter menu.
                    if (hasPhoto) {
                        DropdownMenuItem(
                            text = { Text("Remove photo") },
                            enabled = !photoBusy,
                            onClick = {
                                menuOpen = false
                                onRemovePhoto()
                            },
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Delete contact") },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                        colors =
                            MenuDefaults.itemColors(
                                textColor = MaterialTheme.colorScheme.error
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 6.dp),
    )
}

/**
 * The panel every group of rows sits in.
 *
 * The same fill, inset and radius as the udhar card below it and as the panels
 * on the You tab, so the screen reads as one surface with things set into it
 * rather than as a list that happens to have headings.
 */
@Composable
private fun FieldCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = 14.dp)
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer),
        content = content,
    )
}

/** Inset from the left so the rule reads as separating rows, not cutting the card. */
@Composable
private fun RowDivider() {
    HorizontalDivider(
        Modifier.padding(start = 18.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun FieldSection(
    title: String,
    fields: List<ContactFieldDto>,
    row: @Composable (ContactFieldDto) -> Unit,
) {
    if (fields.isEmpty()) return
    SectionHeading(title)
    FieldCard {
        fields.forEachIndexed { index, field ->
            if (index > 0) RowDivider()
            row(field)
        }
    }
}

@Composable
private fun FieldSection(title: String, content: @Composable () -> Unit) {
    SectionHeading(title)
    FieldCard { content() }
}

/**
 * Label above, value below, and the whole row is the target when there is
 * something to tap — a small "call" affordance beside a number is a smaller
 * touch target than the number itself, for no gain.
 */
@Composable
private fun ActionRow(label: String, value: String, onTap: (() -> Unit)?) {
    Column(
        Modifier.fillMaxWidth()
            .then(if (onTap != null) Modifier.clickable(onClick = onTap) else Modifier)
            .padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            color =
                if (onTap != null) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun subtitleOf(detail: ContactDetail): String? {
    val role = listOfNotNull(detail.jobTitle, detail.organization).filter { it.isNotBlank() }
    return role.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

internal val MONTH_NAMES =
    listOf(
        "January",
        "February",
        "March",
        "April",
        "May",
        "June",
        "July",
        "August",
        "September",
        "October",
        "November",
        "December",
    )

/**
 * "14 March 1990", or just "14 March".
 *
 * The year is omitted entirely when [PartialDate.hasYear] is false. The stored
 * date really does carry `2000` in that case — the server needs a real date to
 * put in a date column — and printing it would invent a birth year for someone
 * who never gave one.
 */
internal fun formatPartialDate(date: PartialDate): String {
    val month = MONTH_NAMES.getOrNull(date.month - 1) ?: return date.date
    val day = date.day
    return if (date.hasYear) "$day $month ${date.date.substring(0, 4)}" else "$day $month"
}
