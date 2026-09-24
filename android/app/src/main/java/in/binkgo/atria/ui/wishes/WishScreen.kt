package `in`.binkgo.atria.ui.wishes

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.contacts.ContactFieldDto
import `in`.binkgo.atria.contacts.Occasion
import `in`.binkgo.atria.ui.contacts.ContactAvatar
import `in`.binkgo.atria.ui.contacts.rememberContactPhotoUrl

/**
 * Sending one wish: who, why ("turns 30 today"), a message picked from a
 * template or typed by hand, and how it leaves the phone.
 *
 * Draws only — every button here fires a callback rather than an intent, so
 * `MainActivity` stays the one place that opens WhatsApp, SMS or the
 * clipboard, and this screen can be previewed and reasoned about without an
 * Android context.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WishScreen(
    state: WishUiState,
    onBack: () -> Unit,
    onSwitch: (Occasion) -> Unit,
    onTemplate: (Int) -> Unit,
    onMessage: (String) -> Unit,
    onPhone: (String) -> Unit,
    onRetry: () -> Unit,
    onWhatsApp: () -> Unit,
    onSms: () -> Unit,
    onCopy: () -> Unit,
) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 20.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Send a wish", style = MaterialTheme.typography.headlineSmall)
        }

        if (state.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Header(state)

            if (state.others.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.others.forEach { occasion ->
                        FilterChip(
                            selected = false,
                            onClick = { onSwitch(occasion) },
                            label = { Text(occasion.displayName) },
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.templates.forEachIndexed { index, template ->
                        FilterChip(
                            selected = index == state.templateIndex,
                            onClick = { onTemplate(index) },
                            label = { Text(template.chip) },
                        )
                    }
                }

                OutlinedTextField(
                    value = state.message,
                    onValueChange = onMessage,
                    minLines = 4,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            SendTo(state, onPhone, onRetry)

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onWhatsApp,
                    enabled = state.whatsAppDigits != null,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text("WhatsApp")
                }
                OutlinedButton(
                    onClick = onSms,
                    enabled = state.phone != null,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text("SMS")
                }
                TextButton(onClick = onCopy, enabled = state.message.isNotBlank()) { Text("Copy") }
            }
        }
    }
}

@Composable
private fun Header(state: WishUiState) {
    val photoUrl = rememberContactPhotoUrl()
    val avatarUrl =
        state.target?.contactId?.takeIf { state.hasPhoto }?.let { photoUrl(it, "preview") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        ContactAvatar(state.displayName, url = avatarUrl, size = 64.dp)
        Column(Modifier.padding(start = 14.dp)) {
            Text(state.displayName, style = MaterialTheme.typography.headlineSmall)
            if (state.occasionLine.isNotEmpty()) {
                Text(
                    state.occasionLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SendTo(state: WishUiState, onPhone: (String) -> Unit, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Send to", style = MaterialTheme.typography.titleSmall)
        when {
            state.phones.size > 1 -> PhonePicker(state.phones, state.phone, onPhone)
            state.phones.size == 1 ->
                Text(state.phones.first().value, style = MaterialTheme.typography.bodyMedium)
            // Checked before loadFailed/no-number below: those two answer
            // "how did the load end", and while it's still in flight neither
            // has an answer yet — showing one anyway is what flashed "No
            // number saved" for an instant on every open.
            state.loading -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            state.loadFailed ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Couldn't load their number.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRetry) { Text("Retry") }
                }
            else ->
                Text(
                    "No number saved for ${state.firstName}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhonePicker(
    phones: List<ContactFieldDto>,
    selected: String?,
    onPhone: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = { field: ContactFieldDto -> field.label?.let { "$it: ${field.value}" } ?: field.value }

    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = phones.firstOrNull { it.value == selected }?.let(label) ?: selected.orEmpty(),
            onValueChange = {},
            readOnly = true,
            shape = MaterialTheme.shapes.small,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            phones.forEach { field ->
                DropdownMenuItem(
                    text = { Text(label(field)) },
                    onClick = {
                        onPhone(field.value)
                        expanded = false
                    },
                )
            }
        }
    }
}
