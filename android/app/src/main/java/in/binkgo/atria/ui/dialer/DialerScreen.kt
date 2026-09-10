package `in`.binkgo.atria.ui.dialer

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.binkgo.atria.R
import `in`.binkgo.atria.contacts.ContactSummary
import `in`.binkgo.atria.ui.contacts.ContactAvatar
import `in`.binkgo.atria.ui.contacts.rememberContactPhotoUrl

/**
 * The keys, and the letters written under them.
 *
 * The letters are decoration, not input: they are what tells someone this is a
 * phone keypad rather than a calculator, and they are what a number printed as
 * `1-800-FLOWERS` is read against. Nothing maps them back to digits — see the
 * note on searching in [DialerViewModel].
 */
private val KEYPAD =
    listOf(
        '1' to "",
        '2' to "ABC",
        '3' to "DEF",
        '4' to "GHI",
        '5' to "JKL",
        '6' to "MNO",
        '7' to "PQRS",
        '8' to "TUV",
        '9' to "WXYZ",
        '*' to "",
        '0' to "+",
        '#' to "",
    )

/**
 * A phone dialer over Atria's address book.
 *
 * Laid out the way a dialer is: results at the top, keys at the bottom under
 * the thumb, and the call button last. The keypad never moves and never
 * collapses — a keypad that slides away as results arrive means the next digit
 * is typed into whatever has taken its place.
 *
 * The display is a real text field, so the phone's own keyboard can be used for
 * a name. Focus is never requested, though: the keypad is the point, and a soft
 * keyboard that opened on arrival would cover the keys it duplicates.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DialerScreen(
    state: DialerUiState,
    onQueryChange: (String) -> Unit,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onRetry: () -> Unit,
    /** Hands a number to the system dialer. Wired by the Activity, which owns intents. */
    onCall: (String) -> Unit,
    onClose: () -> Unit,
) {
    val photoUrl = rememberContactPhotoUrl()

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 20.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Call", style = MaterialTheme.typography.headlineSmall)
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.error != null ->
                    Message(
                        title = state.error,
                        // Said plainly, because the alternative reading — that
                        // this person is not in the address book — would have
                        // someone typing a number they already have.
                        body = "Your contacts are on the server, and this phone can't reach it.",
                        action = "Try again",
                        onAction = onRetry,
                    )

                state.query.isBlank() ->
                    Message(
                        title = "Type to find someone",
                        body = "A name, or any part of a number.",
                    )

                state.isEmpty ->
                    Message(
                        title = "No one matches “${state.query}”",
                        body = "You can still call the number as typed.",
                    )

                else ->
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.results, key = { it.id }) { contact ->
                            ResultRow(contact = contact, photoUrl = photoUrl, onCall = onCall)
                        }
                    }
            }

            // Over the results rather than in place of them: the list on screen
            // is the answer to what was typed a keystroke ago, and blanking it
            // for every letter would make the screen flicker between two
            // correct answers.
            if (state.searching) {
                CircularProgressIndicator(
                    Modifier.align(Alignment.TopEnd).padding(20.dp).size(18.dp),
                    strokeWidth = 2.dp,
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = state.query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle =
                    LocalTextStyle.current.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 30.sp,
                        textAlign = TextAlign.Center,
                    ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.weight(1f),
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (state.query.isEmpty()) {
                            Text(
                                "Name or number",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        field()
                    }
                },
            )

            // Always present, even with nothing to delete. Appearing with the
            // first digit would shift the number sideways as it is typed.
            Box(
                Modifier.size(48.dp)
                    .clip(CircleShape)
                    .combinedClickable(onClick = onBackspace, onLongClick = onClear),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_backspace),
                    contentDescription = "Delete",
                    modifier = Modifier.size(22.dp),
                    tint =
                        if (state.query.isEmpty()) MaterialTheme.colorScheme.outlineVariant
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            KEYPAD.chunked(3).forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    row.forEach { (digit, letters) ->
                        Key(
                            digit = digit,
                            letters = letters,
                            onClick = { onKey(digit) },
                            // Held for the `+` an international number needs,
                            // which is the one character on a keypad with no
                            // key of its own.
                            onLongClick = if (digit == '0') ({ onKey('+') }) else null,
                        )
                    }
                }
            }
        }

        val target = callTarget(state.query, state.results)
        Box(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            FilledIconButton(
                onClick = { target?.let(onCall) },
                enabled = target != null,
                shape = CircleShape,
                modifier = Modifier.size(64.dp),
            ) {
                Icon(Icons.Filled.Call, contentDescription = "Call", Modifier.size(26.dp))
            }
        }
    }
}

/**
 * One match, and the number tapping it will ring.
 *
 * The number is shown rather than only the name because a contact can have
 * several and this row commits to one — the server's primary, the same one the
 * People tab shows. Someone who wants the other number opens the contact.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResultRow(
    contact: ContactSummary,
    photoUrl: (String, String) -> String,
    onCall: (String) -> Unit,
) {
    val number = contact.phone

    Column(
        if (number == null) Modifier else Modifier.clickable { onCall(number) }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ContactAvatar(
                name = contact.displayName,
                url = if (contact.hasPhoto) photoUrl(contact.id, "preview") else null,
                size = 40.dp,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    contact.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    number ?: "No number",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (number != null) {
                Icon(
                    Icons.Filled.Call,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.padding(start = 74.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Key(digit: Char, letters: String, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    Box(
        Modifier.size(72.dp)
            .clip(CircleShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(digit.toString(), style = MaterialTheme.typography.headlineSmall)
            if (letters.isNotEmpty()) {
                Text(
                    letters,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The same quiet, stated answer the contacts list gives, sized for this panel. */
@Composable
private fun Message(
    title: String,
    body: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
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
