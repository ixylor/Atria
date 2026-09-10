package `in`.binkgo.atria.ui.brand

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.binkgo.atria.ui.theme.AtriaBrand

/**
 * The Atria mark: the impluvium.
 *
 * A Roman atrium is the central court of a house, open to the sky through an
 * opening in the roof, with a basin below catching what falls through it. The
 * mark is that room seen head-on: a frame broken open at the top, and the basin
 * resting inside.
 *
 * The break in the top edge is the whole idea, and the only thing keeping this
 * from being a generic rounded square — a space open to its owner that holds
 * what they put in. It replaces the tick this app was born with, which promised
 * "backed up": true, but far narrower than what Atria now is.
 *
 * Drawn rather than shipped as a vector asset so it stays sharp at any size and
 * follows the theme. The frame takes the surface's own text colour while the
 * basin keeps Lumen, so the mark carries the palette's one warm note wherever
 * it lands.
 */
@Composable
fun AtriaMark(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    frameColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Canvas(modifier.size(size)) {
        val edge = this.size.minDimension
        val l = edge * 0.125f
        val t = l
        val r = edge - l
        val b = edge - l
        val radius = edge * 0.1875f
        val d = radius * 2f

        // Plotted as one open path rather than a rounded rect with the gap
        // clipped away. Clipping would slice the stroke flat where it meets the
        // opening; the mark wants round caps there, because the gap is the
        // subject and a cut end reads as damage rather than as an opening.
        val frame =
            Path().apply {
                moveTo(edge * 0.625f, t)
                lineTo(r - radius, t)
                arcTo(Rect(r - d, t, r, t + d), -90f, 90f, false)
                lineTo(r, b - radius)
                arcTo(Rect(r - d, b - d, r, b), 0f, 90f, false)
                lineTo(l + radius, b)
                arcTo(Rect(l, b - d, l + d, b), 90f, 90f, false)
                lineTo(l, t + radius)
                arcTo(Rect(l, t, l + d, t + d), 180f, 90f, false)
                lineTo(edge * 0.375f, t)
            }

        drawPath(
            path = frame,
            color = frameColor,
            style = Stroke(width = edge * 0.0875f, cap = StrokeCap.Round),
        )

        // The basin: what the room has caught. Wide and low, sitting in the
        // bottom third where water would actually stand.
        drawRoundRect(
            color = AtriaBrand.Lumen,
            topLeft = Offset(edge * 0.28f, edge * 0.594f),
            size = Size(edge * 0.44f, edge * 0.125f),
            cornerRadius = CornerRadius(edge * 0.0625f, edge * 0.0625f),
        )
    }
}

/**
 * Mark plus wordmark.
 *
 * The wordmark is the one place the app uses a serif — it is a name, and a name
 * deserves a voice that a button does not. `FontFamily.Serif` rather than a
 * bundled face for the reason given in `ui/theme/Type.kt`: no typeface is worth
 * half a megabyte of APK on a screen that is mostly photographs.
 */
@Composable
fun AtriaLogo(modifier: Modifier = Modifier, markSize: Dp = 44.dp) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AtriaMark(size = markSize)
        Text(
            "Atria",
            style =
                TextStyle(
                    fontFamily = FontFamily.Serif,
                    fontSize = (markSize.value * 0.72f).sp,
                    fontWeight = FontWeight.Normal,
                    letterSpacing = (-0.015f * markSize.value).sp,
                    color = MaterialTheme.colorScheme.onSurface,
                ),
        )
    }
}
