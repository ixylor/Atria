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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.binkgo.atria.ui.theme.AtriaBrand

/**
 * The Atria mark.
 *
 * A tick with an overshooting right arm: kept, accounted for, safe. It was
 * originally drawn as the "v" of the app's old name doing double duty as a
 * tick; the letter is gone from the name but the tick reads on its own, so the
 * geometry is deliberately unchanged rather than redrawn for its own sake.
 *
 * Deliberately not a cloud. Every backup product draws one, and the app's own
 * notification already uses a cloud silhouette where a generic glyph is the
 * right answer; the brand mark is where it would stop being generic and start
 * being anonymous.
 *
 * Drawn rather than shipped as a vector asset so it stays sharp at any size and
 * can take a theme colour later without a second file.
 */
private val Volt = AtriaBrand.Volt
private val Signal = AtriaBrand.Signal

@Composable
fun AtriaMark(modifier: Modifier = Modifier, size: Dp = 44.dp) {
    Canvas(modifier.size(size)) {
        val edge = this.size.minDimension
        val radius = edge * 0.28f

        drawRoundRect(
            brush =
                Brush.linearGradient(
                    colors = listOf(Volt, Signal),
                    start = androidx.compose.ui.geometry.Offset(0f, 0f),
                    end = androidx.compose.ui.geometry.Offset(edge, edge),
                ),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
        )

        // Normalised so the shape is identical at every size. The right arm
        // ends higher than the left and further out: that asymmetry is what
        // turns a "v" into a tick without stopping it being a "v".
        val glyph =
            Path().apply {
                moveTo(edge * 0.26f, edge * 0.33f)
                lineTo(edge * 0.46f, edge * 0.71f)
                lineTo(edge * 0.79f, edge * 0.24f)
            }

        drawPath(
            path = glyph,
            color = Color.White,
            style =
                Stroke(
                    width = edge * 0.125f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
        )
    }
}

/**
 * Mark plus wordmark.
 *
 * Tightly tracked, and capitalised exactly as `app_name` is — the logo has to
 * spell the product the same way the rest of the interface does, or the two
 * disagree wherever they appear together.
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
                    fontSize = (markSize.value * 0.62f).sp,
                    fontWeight = FontWeight.SemiBold,
                    // Negative tracking pulls the wordmark into a single unit
                    // rather than three loose syllables next to a symbol.
                    letterSpacing = (-0.03f * markSize.value).sp,
                    // The theme's own text colour, not a hand-picked pair. Both
                    // its light and dark values are mixed toward Ink, so the
                    // wordmark stays a brand colour while following whatever
                    // surface it has been dropped onto.
                    color = MaterialTheme.colorScheme.onSurface,
                ),
        )
    }
}
