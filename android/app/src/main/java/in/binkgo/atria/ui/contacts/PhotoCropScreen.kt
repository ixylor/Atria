package `in`.binkgo.atria.ui.contacts

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import `in`.binkgo.atria.ui.theme.AtriaBrand
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Which part of a picked image actually becomes the contact's photograph.
 *
 * Fractions of the source rather than pixels, so the rect survives the
 * downscale that happens on the way to a JPEG: the crop is decided against
 * whatever Coil put on screen, and applied against a bitmap decoded at a
 * completely different size. Pixels would mean the two had to agree, and they
 * never do — the decoder picks its own sample size based on how much memory
 * the device will part with.
 *
 * All four values are in `0f..1f`. [width] and [height] differ whenever the
 * source is not itself square, because the crop is square *in pixels*, which is
 * a different shape in each axis's fraction.
 */
data class CropRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    /** The larger fraction, which is what decides how much resolution the crop needs. */
    val longestFraction: Float
        get() = max(width, height)
}

/** Zooming further in than this is only ever a mistake — it is one person's face. */
private const val MAX_ZOOM = 6f

/**
 * Choosing the square that becomes someone's picture.
 *
 * This exists because the app used to upload whatever was picked, scaled but
 * never cropped, and then clipped it to a circle in the UI. A landscape
 * photograph therefore became a circle cut from the middle of it, with the
 * subject somewhere off to one side and no way to say otherwise. Cropping at
 * the moment of picking is the only point at which the person choosing knows
 * which part matters.
 *
 * Square, because both places the photograph appears want a square: the profile
 * header shows it whole and the list clips the same bytes to a circle. Cropping
 * to the header's shape and letting the list clip is one decision instead of
 * two, and the circle drawn here shows what the list will keep.
 *
 * Gestures are hand-rolled rather than borrowed from `MediaViewer` because that
 * viewer's zoom exists to inspect a photograph and may leave the frame; this
 * one may never, or the crop would contain nothing.
 */
@Composable
fun PhotoCropScreen(uri: Uri, onCancel: () -> Unit, onConfirm: (CropRect) -> Unit) {
    BackHandler(onBack = onCancel)

    val context = LocalContext.current
    var source by remember(uri) { mutableStateOf<Pair<Int, Int>?>(null) }

    // Read on IO: this opens the stream behind a content:// uri, which on a
    // cloud-backed provider can mean a download.
    LaunchedEffect(uri) { source = withContext(Dispatchers.IO) { imageBounds(context, uri) } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val bounds = source

        if (bounds == null) {
            CircularProgressIndicator(
                Modifier.align(Alignment.Center).size(28.dp),
                strokeWidth = 2.dp,
                color = AtriaBrand.OnPhotoMuted,
            )
        } else {
            CropStage(uri = uri, sourceWidth = bounds.first, sourceHeight = bounds.second) {
                confirm ->
                CropChrome(onCancel = onCancel, onDone = { onConfirm(confirm()) })
            }
        }

        // The way out has to exist even when the bounds could not be read —
        // otherwise an unreadable image is a screen with no exit from it.
        if (bounds == null) {
            CropChrome(onCancel = onCancel, onDone = null)
        }
    }
}

/**
 * The image, the frame, and the gestures that move one inside the other.
 *
 * Hands its caller a function that reads the current crop rather than a value,
 * because the chrome that calls it is composed once and the gesture state
 * changes on every frame; passing the rect down would recompose the buttons
 * with every pixel of pan.
 */
@Composable
private fun CropStage(
    uri: Uri,
    sourceWidth: Int,
    sourceHeight: Int,
    chrome: @Composable (confirm: () -> CropRect) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val side = minOf(maxWidth, maxHeight)
        val sidePx = with(density) { side.toPx() }

        /**
         * The scale `ContentScale.Crop` is already applying inside the frame.
         *
         * Every calculation below is in the frame's pixels, so it has to know
         * the factor Compose used to fill the frame before the user's own zoom
         * is applied on top of it.
         */
        val base = max(sidePx / sourceWidth, sidePx / sourceHeight)

        var zoom by remember(uri) { mutableFloatStateOf(1f) }
        var offset by remember(uri) { mutableStateOf(Offset.Zero) }

        /**
         * How far the image may be pushed before the frame would show past its
         * edge. Clamping here rather than after the fact is what keeps the
         * frame full at all times — a crop containing a strip of nothing is not
         * a crop anyone asked for.
         */
        fun bound(scale: Float, extentPx: Float): Float =
            ((extentPx * base * scale) - sidePx).coerceAtLeast(0f) / 2f

        Box(
            Modifier.size(side)
                .clipToBounds()
                .pointerInput(uri, base, sidePx) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        val next = (zoom * gestureZoom).coerceIn(1f, MAX_ZOOM)
                        // Panning is scaled by the zoom so a drag moves the
                        // picture under the finger by the distance the finger
                        // actually travelled, not by that distance magnified.
                        val moved = offset + pan
                        zoom = next
                        offset =
                            Offset(
                                moved.x.coerceIn(
                                    -bound(next, sourceWidth.toFloat()),
                                    bound(next, sourceWidth.toFloat()),
                                ),
                                moved.y.coerceIn(
                                    -bound(next, sourceHeight.toFloat()),
                                    bound(next, sourceHeight.toFloat()),
                                ),
                            )
                    }
                }
        ) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current).data(uri).build(),
                contentDescription = "The picture being cropped",
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom
                        scaleY = zoom
                        translationX = offset.x
                        translationY = offset.y
                    },
            )

            // What the contact list will keep. Drawn inside the square rather
            // than instead of it, because the profile header shows the square:
            // both shapes are real, and only showing the circle would hide half
            // of what is being decided here.
            Box(
                Modifier.fillMaxSize()
                    .border(1.dp, AtriaBrand.OnPhotoMuted.copy(alpha = 0.5f), CircleShape)
            )
        }

        chrome {
            cropRectFor(
                zoom = zoom,
                offset = offset,
                base = base,
                sidePx = sidePx,
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight,
            )
        }
    }
}

/**
 * Turns the frame's position over the image into fractions of the image.
 *
 * The frame is fixed and the picture moves under it, so this runs the transform
 * backwards: it asks which source pixel is currently under each corner of the
 * frame. Both axes are computed independently because a non-square source has a
 * different fraction in each, even though the region is square in pixels.
 */
private fun cropRectFor(
    zoom: Float,
    offset: Offset,
    base: Float,
    sidePx: Float,
    sourceWidth: Int,
    sourceHeight: Int,
): CropRect {
    val scale = base * zoom
    // The frame's own width, expressed in source pixels.
    val visible = sidePx / scale

    val left = ((-sidePx / 2f - offset.x) / scale) + sourceWidth / 2f
    val top = ((-sidePx / 2f - offset.y) / scale) + sourceHeight / 2f

    // Rounding in the maths above can put an edge a fraction of a pixel outside
    // the image; clamped here rather than trusted, because the value ends up as
    // an argument to `Bitmap.createBitmap`, which throws rather than forgives.
    val leftFraction = (left / sourceWidth).coerceIn(0f, 1f)
    val topFraction = (top / sourceHeight).coerceIn(0f, 1f)

    return CropRect(
        left = leftFraction,
        top = topFraction,
        width = (visible / sourceWidth).coerceIn(0f, 1f - leftFraction),
        height = (visible / sourceHeight).coerceIn(0f, 1f - topFraction),
    )
}

/**
 * Cancel, an instruction, and Done.
 *
 * The instruction is there because a picture that fills the screen with no
 * visible frame edge does not look like a control, and people tapped Done
 * without discovering they could move it at all.
 */
@Composable
private fun CropChrome(onCancel: () -> Unit, onDone: (() -> Unit)?) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp).height(52.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(
                onClick = onCancel,
                colors = ButtonDefaults.textButtonColors(contentColor = AtriaBrand.OnPhoto),
            ) {
                Text("Cancel")
            }

            if (onDone != null) {
                TextButton(
                    onClick = onDone,
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.primary
                        ),
                ) {
                    Text("Use photo")
                }
            }
        }

        Box(Modifier.weight(1f))

        Text(
            "Drag to move · pinch to zoom",
            style = MaterialTheme.typography.bodySmall,
            color = AtriaBrand.OnPhotoMuted,
            textAlign = TextAlign.Center,
            modifier =
                Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 24.dp),
        )
    }
}

/**
 * The picked image's pixel dimensions, without decoding it.
 *
 * `inJustDecodeBounds` reads the header only, which matters because this runs
 * before anything knows how big the image is — and a 12 MP photo decoded to
 * find out would be roughly 48 MB of bitmap for two integers.
 *
 * Null when the stream cannot be opened or the file is not an image the
 * platform decoder recognises. The caller shows a way out rather than a crop.
 */
private fun imageBounds(context: Context, uri: Uri): Pair<Int, Int>? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
        }
        .getOrNull()

    val width = options.outWidth
    val height = options.outHeight
    return if (width > 0 && height > 0) width to height else null
}
