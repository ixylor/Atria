package `in`.binkgo.atria.ui.mail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.mail.MailDates
import `in`.binkgo.atria.mail.MailDetail
import `in`.binkgo.atria.mail.categoryLabel

/**
 * One message, open.
 *
 * The plain-text body is shown in preference to the HTML one, which is the
 * opposite of what the web client does and deliberate. Rendering a sender's
 * HTML needs a WebView; a WebView loads the sender's remote images and scripts
 * by default, which is a tracking pixel firing and, at worst, someone else's
 * JavaScript running inside Atria. The text alternative is what almost every
 * real message carries anyway; the web client, which renders HTML inside a
 * sandboxed iframe, is the place to read the few that do not.
 */
@Composable
fun MailDetailScreen(
    detail: MailDetail?,
    loading: Boolean,
    onBack: () -> Unit,
    onMarkUnread: () -> Unit,
) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
            }
            Spacer(Modifier.width(4.dp))
            if (detail != null) {
                TextButton(onClick = onMarkUnread) { Text("Mark unread") }
            }
        }

        if (loading || detail == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (loading) CircularProgressIndicator()
                else Text("That message could not be opened.")
            }
            return@Column
        }

        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                detail.subject ?: "(no subject)",
                style = MaterialTheme.typography.headlineSmall,
            )

            Text(
                detail.fromName ?: detail.fromEmail,
                style = MaterialTheme.typography.titleSmall,
            )
            if (detail.fromName != null) {
                Text(
                    detail.fromEmail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                MailDates.detailLabel(detail.sentAt),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            detail.recipients.to.takeIf { it.isNotEmpty() }?.let { to ->
                Text(
                    "To: " + to.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val category = categoryLabel(detail.category)
            if (category != null || detail.importance != null) {
                Text(
                    listOfNotNull(category, detail.importance?.replaceFirstChar { it.uppercase() })
                        .joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (detail.attachments.isNotEmpty()) {
                Spacer(Modifier.size(4.dp))
                Text("Attachments", style = MaterialTheme.typography.titleSmall)
                for (attachment in detail.attachments) {
                    // Named but not downloadable from here yet: fetching one
                    // needs a file picker and a share target, which is its own
                    // piece of work. Knowing what came with a message is most
                    // of the value and costs nothing.
                    Text(
                        "${attachment.filename} · ${humanSize(attachment.size)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.size(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
            Spacer(Modifier.size(8.dp))

            Text(
                detail.bodyText?.takeIf { it.isNotBlank() }
                    ?: detail.snippet
                    ?: "(this message has no plain-text version)",
                style = MaterialTheme.typography.bodyMedium,
            )

            Spacer(Modifier.size(48.dp))
        }
    }
}

private fun humanSize(bytes: Long): String =
    when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
    }
