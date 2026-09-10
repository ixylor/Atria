package `in`.binkgo.atria.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.R
import `in`.binkgo.atria.auth.SignedInUser
import `in`.binkgo.atria.drive.ManifestSummary
import `in`.binkgo.atria.mail.MailAccount
import `in`.binkgo.atria.media.Album
import `in`.binkgo.atria.ui.gallery.GalleryState
import `in`.binkgo.atria.ui.settings.QrScan
import `in`.binkgo.atria.ui.settings.serverUrlFromScan

/**
 * The "You" tab: who is signed in, what is on the server, and what the backup
 * queue is doing right now.
 *
 * The background-activity block is the reason this tab exists. Uploads run in
 * the view model rather than in the gallery screen, so they keep going while
 * the user is on another tab — and without somewhere to report that, the work
 * would be invisible the moment they navigate away.
 *
 * Three different shapes of thing, given three different treatments rather than
 * four identical cards: the queue is a filled panel because it is the live one,
 * the totals are a plain list because they are facts, and the server sits in an
 * outlined box because it is the only thing here that can break the app.
 *
 * **Why it is grouped.** Those treatments were enough while the tab was short.
 * It is not short any more — identity, the live queue, two auto-backup
 * switches, a folder list, contacts, the stored totals and the server address
 * are now one continuous scroll, and a flat scroll is only scannable while it
 * fits on a screen. Past that, "which knob was it?" turns into reading every
 * row in order. So the page is cut into named groups — Account, Photos &
 * backup, Contacts, Mail, Storage, Advanced — each headed by the same
 * [SectionLabel] the screen already used, via [SettingsGroup]. The heading
 * carries the category, the subtitle says what lives under it, and the panels
 * keep their existing treatments: the grouping is navigation, not a new visual
 * language, which is why nothing gained a card. Sign out stays outside the
 * groups, at the bottom, because it is not a setting.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    user: SignedInUser?,
    summary: ManifestSummary,
    gallery: GalleryState,
    serverUrl: String,
    onRetryFailed: () -> Unit,
    onCancelAll: () -> Unit,
    onAutoBackupEnabledChange: (Boolean) -> Unit,
    onAutoBackupWifiOnlyChange: (Boolean) -> Unit,
    onAutoBackupFolderToggle: (Long) -> Unit,
    onSignOut: () -> Unit,
    onServerUrlChange: (String) -> Unit,
    onServerUrlReset: () -> Unit,
    /** Null while the permission has not been decided yet. */
    contactsPermissionGranted: Boolean,
    onGrantContacts: () -> Unit,
    onSyncContacts: () -> Unit,
    onResyncContacts: () -> Unit,
    mailAccounts: List<MailAccount>,
    /** Opens the browser at Google's consent screen. Null days means all mail. */
    onConnectMail: (Int?) -> Unit,
    onSyncMail: () -> Unit,
    onDisconnectMail: (String) -> Unit,
    /** Re-reads the storage figures. Wired to the pull gesture. */
    refreshing: Boolean,
    onRefresh: () -> Unit,
    padding: PaddingValues,
) {
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = onRefresh,
        // Inset out here rather than on the column: this box places the
        // indicator at its own top edge, and inside the inset that put the
        // spinner behind the status bar and started the drag at the screen
        // edge, where the system notification shade takes it instead.
        modifier =
            Modifier.fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(WindowInsets.statusBars),
    ) {
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(32.dp),
    ) {
        Text("You", style = MaterialTheme.typography.headlineMedium)

        SettingsGroup("Account", "The Telegram account this phone is signed in as.") {
            AccountIdentity(user)
        }

        SettingsGroup(
            "Photos & backup",
            "What is uploading right now, and what goes up on its own.",
        ) {
            BackupPanel(gallery = gallery, onRetryFailed = onRetryFailed, onCancelAll = onCancelAll)

            AutoBackupPanel(
                gallery = gallery,
                onEnabledChange = onAutoBackupEnabledChange,
                onWifiOnlyChange = onAutoBackupWifiOnlyChange,
                onFolderToggle = onAutoBackupFolderToggle,
            )
        }

        SettingsGroup("Contacts", "Keeping a copy of your phone's address book in Atria.") {
            ContactsPanel(
                granted = contactsPermissionGranted,
                onGrant = onGrantContacts,
                onSync = onSyncContacts,
                onResync = onResyncContacts,
            )
        }

        SettingsGroup("Mail", "Mailboxes Atria pulls in and sorts for you.") {
            MailPanel(
                accounts = mailAccounts,
                onConnect = onConnectMail,
                onSync = onSyncMail,
                onDisconnect = onDisconnectMail,
            )
        }

        SettingsGroup("Storage", "What Atria is holding for you.") {
            Column {
                FactRow("Files", summary.fileCount.toString())
                FactRow("Stored", formatBytes(summary.totalBytes))
                FactRow("Loaded from this device", gallery.media.size.toString())
            }
        }

        SettingsGroup("Advanced", "Where this phone looks for Atria.") {
            ServerSettings(
                serverUrl = serverUrl,
                onServerUrlChange = onServerUrlChange,
                onServerUrlReset = onServerUrlReset,
            )
        }

        SignOut(onSignOut = onSignOut, outstanding = gallery.outstandingCount)
    }
    }
}

/**
 * One named group of the page: the existing [SectionLabel], an optional line
 * saying what is under it, then whatever the group holds.
 *
 * Deliberately not a card. The screen already distinguishes its panels by
 * treatment — filled for the live queue, outlined for the server, bare rows for
 * facts — and boxing each group would put a second border around borders that
 * already mean something. A heading and space are enough to say "this is a
 * different subject".
 */
@Composable
private fun SettingsGroup(
    title: String,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column {
            SectionLabel(title)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        content()
    }
}

/** Who the session belongs to. A name and how it was proved — no more. */
@Composable
private fun AccountIdentity(user: SignedInUser?) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            user?.name?.takeIf { it.isNotBlank() } ?: "Signed in",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            "Signed in with Telegram",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Last on the page, and quiet.
 *
 * Signing out is rare and destructive enough to warrant naming its consequence
 * rather than assuming it is understood: it ends the session on this phone and
 * drops anything still waiting to back up. Files already in Atria are
 * untouched, which is the part worth saying out loud — otherwise "you will lose
 * the queue" reads as "you will lose your photos".
 */
@Composable
private fun SignOut(onSignOut: () -> Unit, outstanding: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(
            onClick = onSignOut,
            colors =
                ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                ),
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp),
        ) {
            Text("Sign out")
        }
        Text(
            if (outstanding > 0) {
                "Ends this session and drops the $outstanding still waiting to back up. " +
                    "Anything already in Atria stays there."
            } else {
                "Ends this session on this phone. Anything already in Atria stays there."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The live one, so it is the one that gets filled.
 *
 * When there is nothing to do it says so in Signal and stops asking for
 * attention: an idle queue is the state the user wants to be in, and it should
 * look like a result rather than an empty widget.
 */
@Composable
private fun BackupPanel(gallery: GalleryState, onRetryFailed: () -> Unit, onCancelAll: () -> Unit) {
    val outstanding = gallery.outstandingCount

    Column(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (outstanding > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(
                    // One at a time is deliberate — the server has a single
                    // Telegram storage channel — so this reads as "1 of N",
                    // not "N at once".
                    if (outstanding == 1) "1 still to back up" else "$outstanding still to back up",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                // Low emphasis on purpose. Stopping is always available but it
                // is never the thing the user came here to do.
                TextButton(onClick = onCancelAll) { Text("Stop backing up") }
            }

            gallery.activeProgress?.let { progress ->
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(MaterialTheme.shapes.small),
                )
                Text(
                    "Current file ${(progress * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "Nothing waiting to back up",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }

        if (gallery.doneThisSessionCount > 0) {
            Text(
                "${gallery.doneThisSessionCount} backed up since you opened the app",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (gallery.failedCount > 0) {
            HorizontalDivider(
                Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Text(
                if (gallery.failedCount == 1) "1 didn't upload"
                else "${gallery.failedCount} didn't upload",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
            OutlinedButton(
                onClick = onRetryFailed,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.padding(top = 4.dp),
            ) {
                Text("Try again")
            }
        }
    }
}

@Composable
private fun ServerSettings(
    serverUrl: String,
    onServerUrlChange: (String) -> Unit,
    onServerUrlReset: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = MaterialTheme.shapes.large,
            )
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // The group heading above already says "Advanced"; this box only has to
        // say what the address is for.
        Text(
            // Editable rather than just displayed: the address is otherwise
            // compiled into the APK, so a tunnel URL change or a build from the
            // IDE silently strands the app on an address it cannot reach.
            "Change this when the tunnel address changes, instead of reinstalling.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        var draft by remember(serverUrl) { mutableStateOf(serverUrl) }
        var scanError by remember { mutableStateOf<String?>(null) }
        val context = LocalContext.current

        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            label = { Text("Server address") },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            // Scanning fills the field rather than saving straight away, so a
            // mis-scan is visible and correctable before it signs the user out
            // of a working server.
            trailingIcon = {
                IconButton(
                    onClick = {
                        scanError = null
                        QrScan.start(
                            context = context,
                            onResult = { raw ->
                                val url = serverUrlFromScan(raw)
                                if (url == null) {
                                    scanError = "That code isn't a web address."
                                } else {
                                    draft = url
                                }
                            },
                            onError = { scanError = it },
                        )
                    }
                ) {
                    Icon(
                        painterResource(R.drawable.ic_qr_scan),
                        contentDescription = "Scan a QR code",
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )

        scanError?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 2.dp),
        ) {
            Button(
                onClick = { onServerUrlChange(draft) },
                shape = MaterialTheme.shapes.small,
                // A blank field would resolve to the build default, which looks
                // like the save silently did nothing.
                enabled = draft.isNotBlank() && draft.trimEnd('/') != serverUrl,
            ) {
                Text("Save and reconnect")
            }
            OutlinedButton(onClick = onServerUrlReset, shape = MaterialTheme.shapes.small) {
                Text("Reset")
            }
        }

        Text(
            "Saving signs you out — a session on one server means nothing on another.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Copying the phone's address book into Atria.
 *
 * Read-only, and it says so: people are reasonably suspicious of an app asking
 * for their contacts, and "nothing is ever written back to your phone" is the
 * fact that answers the suspicion. It is also literally true — the app holds no
 * WRITE_CONTACTS permission, so it could not write even if it tried.
 *
 * "Sync now" and "Resync everything" are separate because they answer different
 * doubts. The first is impatience; the second is "something looks wrong", and
 * it ignores the change hashes entirely — which is the escape hatch that makes
 * trusting those hashes safe in the first place.
 */
@Composable
private fun ContactsPanel(
    granted: Boolean,
    onGrant: () -> Unit,
    onSync: () -> Unit,
    onResync: () -> Unit,
) {
    Column {
        if (!granted) {
            Text(
                "Atria can keep a copy of your phone's contacts, so they survive a lost " +
                    "phone. It only ever reads them — nothing is written back.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onGrant, shape = MaterialTheme.shapes.small) {
                Text("Allow contacts")
            }
            return@Column
        }

        Text(
            "Synced once a day. Nothing is ever written back to your phone, and a contact " +
                "you delete there stays here.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onSync, shape = MaterialTheme.shapes.small) { Text("Sync now") }
            OutlinedButton(onClick = onResync, shape = MaterialTheme.shapes.small) {
                Text("Resync everything")
            }
        }
    }
}

/**
 * Connecting a mailbox, and what is connected already.
 *
 * The connect button opens a browser rather than doing anything in-app,
 * because Google's consent screen is a browser flow and Atria is not going to
 * embed a WebView to hold someone's Google password. The phone's browser does
 * not share the app's session cookie, so the server sends it to the Atria
 * login page first — which is worth saying on screen rather than letting it
 * surprise anyone.
 *
 * Disconnecting is offered here and reading is not: this is the tab for
 * settings, and the mail itself has a tab of its own.
 */
@Composable
private fun MailPanel(
    accounts: List<MailAccount>,
    onConnect: (Int?) -> Unit,
    onSync: () -> Unit,
    onDisconnect: (String) -> Unit,
) {
    // 90 days is the default for the reason the web client uses it: enough
    // mail to judge the sorting by, small enough that the first sync and the
    // first classification bill are both modest.
    var windowDays by rememberSaveable { mutableStateOf<Int?>(90) }

    Column {
        for (account in accounts) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(account.email, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        when {
                            account.status == "reauth_required" -> "Needs reconnecting"
                            !account.backfillDone -> "First sync still running"
                            else -> "Syncing"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color =
                            if (account.status == "reauth_required")
                                MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { onDisconnect(account.id) }) { Text("Disconnect") }
            }
        }

        if (accounts.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(14.dp))
            Button(onClick = onSync, shape = MaterialTheme.shapes.small) { Text("Sync now") }
            Spacer(Modifier.height(20.dp))
        }

        Text(
            if (accounts.isEmpty())
                "Connect Gmail and Atria will pull your mail in, sort it, and show only what " +
                    "matters. This opens your browser to sign in with Google."
            else "Connect another mailbox.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(12.dp))
        Text("How much history to fetch", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(6.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in HISTORY_OPTIONS) {
                FilterChip(
                    selected = windowDays == option.days,
                    onClick = { windowDays = option.days },
                    label = { Text(option.label) },
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Button(onClick = { onConnect(windowDays) }, shape = MaterialTheme.shapes.small) {
            Text("Connect Gmail")
        }
    }
}

/** Null days is all mail, which is a real choice rather than a missing one. */
private data class HistoryOption(val label: String, val days: Int?)

private val HISTORY_OPTIONS =
    listOf(
        HistoryOption("30 days", 30),
        HistoryOption("90 days", 90),
        HistoryOption("A year", 365),
        HistoryOption("All", null),
    )

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

/** Label left, number right, hairline between. A fact is not a card. */
@Composable
private fun FactRow(label: String, value: String) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

private fun formatBytes(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 1) return "%.2f GB".format(gb)
    val mb = bytes / (1024.0 * 1024.0)
    if (mb >= 1) return "%.1f MB".format(mb)
    return "%d KB".format(bytes / 1024)
}

/**
 * Auto backup: the switch, the network choice, and which folders it watches.
 *
 * The folder list is drawn only once auto backup is on. Off, the folders
 * answer a question nobody asked, and ticked folders beside a switch that is
 * off read as a promise the app is not keeping.
 */
@Composable
private fun AutoBackupPanel(
    gallery: GalleryState,
    onEnabledChange: (Boolean) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onFolderToggle: (Long) -> Unit,
) {
    val settings = gallery.autoBackup

    Column(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SwitchRow(
            title = "Back up automatically",
            subtitle =
                if (settings.enabled) "New photos in the folders below go up on their own"
                else "New photos are only backed up when you pick them",
            checked = settings.enabled,
            onChange = onEnabledChange,
        )

        if (!settings.enabled) return@Column

        SwitchRow(
            title = "Wi-Fi only",
            subtitle =
                if (settings.wifiOnly) "Waits for Wi-Fi before uploading"
                else "Will use mobile data — this can be expensive",
            checked = settings.wifiOnly,
            onChange = onWifiOnlyChange,
        )

        Text(
            "Folders to back up",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
        )

        if (gallery.albums.isEmpty()) {
            Text(
                "No folders found on this device yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        // Called out rather than left to look like a configuration the user
        // meant: nothing is being backed up, and the switch above says the
        // opposite.
        if (settings.folderIds.isEmpty()) {
            Text(
                "Pick at least one folder — nothing is being backed up yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        gallery.albums.forEach { album -> FolderRow(album, settings.folderIds, onFolderToggle) }
    }
}

@Composable
private fun FolderRow(album: Album, chosen: Set<Long>, onToggle: (Long) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onToggle(album.id) }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(album.name, style = MaterialTheme.typography.bodyMedium)
            Text(
                if (album.count == 1) "1 item" else "${album.count} items",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Checkbox(checked = album.id in chosen, onCheckedChange = { onToggle(album.id) })
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
