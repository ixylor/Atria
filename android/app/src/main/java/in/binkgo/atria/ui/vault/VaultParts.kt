package `in`.binkgo.atria.ui.vault

import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.vault.VaultImages
import `in`.binkgo.atria.vault.VaultLabels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * FLAG_SECURE for as long as this is composed: no screenshots, no screen
 * recording, and a blank Recents thumbnail. Composed once at the vault's root
 * so moving between vault screens never clears it in between.
 */
@Composable
fun SecureWindow(window: Window) {
    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

@Composable
fun TypeBadge(type: String, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            VaultLabels.badge(type),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
fun ExpiryChip(text: String, status: String) {
    val urgent = status == "expired" || status == "soon"
    Surface(
        shape = MaterialTheme.shapes.small,
        color =
            when (status) {
                "expired" -> MaterialTheme.colorScheme.errorContainer
                "soon" -> MaterialTheme.colorScheme.tertiaryContainer
                else -> MaterialTheme.colorScheme.surfaceContainerHigh
            },
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color =
                when (status) {
                    "expired" -> MaterialTheme.colorScheme.onErrorContainer
                    "soon" -> MaterialTheme.colorScheme.onTertiaryContainer
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = if (urgent) 4.dp else 3.dp),
        )
    }
}

/**
 * A preview loaded through the vault's own repository and decoded here,
 * rather than through Coil, whose disk cache would keep a scan on the phone
 * after the vault locked.
 */
@Composable
fun VaultThumbnail(
    key: String,
    load: suspend () -> ByteArray?,
    modifier: Modifier = Modifier,
    fallback: @Composable () -> Unit,
) {
    val image by
        produceState<ImageBitmap?>(initialValue = null, key) {
            val bytes = load() ?: return@produceState
            value = withContext(Dispatchers.Default) { VaultImages.decode(bytes, THUMB_EDGE)?.asImageBitmap() }
        }
    val current = image
    if (current != null) {
        Image(bitmap = current, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        fallback()
    }
}

/** What shows under the prompt, and if the prompt is dismissed some other way. */
@Composable
fun VaultLockedPane(onUnlock: () -> Unit, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(56.dp)
                .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.large),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Text("Your vault is locked", style = MaterialTheme.typography.titleMedium)
        Button(onClick = onUnlock, shape = MaterialTheme.shapes.small) { Text("Unlock") }
        TextButton(onClick = onBack) { Text("Back") }
    }
}

private const val THUMB_EDGE = 256
