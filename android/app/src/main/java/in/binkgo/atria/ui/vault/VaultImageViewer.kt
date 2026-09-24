package `in`.binkgo.atria.ui.vault

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import `in`.binkgo.atria.vault.VaultImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One page, full screen, pinch to zoom: enough to read a number off a card. */
@Composable
fun VaultImageViewer(viewing: VaultViewing, onClose: () -> Unit) {
    val image by
        produceState<ImageBitmap?>(initialValue = null, viewing.bytes) {
            val bytes = viewing.bytes ?: return@produceState
            value = withContext(Dispatchers.Default) { VaultImages.decode(bytes, VIEWER_EDGE)?.asImageBitmap() }
        }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 5f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val current = image
        when {
            current != null ->
                Image(
                    bitmap = current,
                    contentDescription = "Document page",
                    contentScale = ContentScale.Fit,
                    modifier =
                        Modifier.fillMaxSize().transformable(transform).graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        },
                )
            viewing.failed -> Text("Couldn't open this page", color = Color.White, modifier = Modifier.align(Alignment.Center))
            else -> CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
        }
        IconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.statusBars).padding(8.dp),
        ) {
            Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
        }
    }
}

private const val VIEWER_EDGE = 2048
