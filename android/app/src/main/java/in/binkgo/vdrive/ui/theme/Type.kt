package `in`.binkgo.vdrive.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp

/**
 * One family, used at deliberate weights.
 *
 * No custom typeface is bundled: a downloadable font needs Play Services at
 * runtime and a font provider at build time, and a bundled one is half a
 * megabyte of APK for a screen that is mostly photographs. The personality is
 * carried by weight, tracking and scale instead — which is also what the
 * wordmark does, so the interface and the logo are set the same way.
 *
 * Three rules run through the scale:
 *
 * - Headings are SemiBold with negative tracking, matching the wordmark. Large
 *   text set at default tracking looks loose, and looseness reads as unfinished.
 * - Body text is a touch larger than Material's default (15sp, not 14) and more
 *   leaded. This app is read at arm's length in one hand.
 * - Labels are SemiBold at default tracking rather than tracked-out capitals.
 *   Small caps in an interface are decoration pretending to be hierarchy.
 */
private val Sans = FontFamily.Default

/** Trims the extra leading the platform adds above the first line and below the last. */
private val Trim =
    LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None,
    )

private fun style(
    size: Int,
    lineHeight: Int,
    weight: FontWeight,
    tracking: Float,
) = TextStyle(
    fontFamily = Sans,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    fontWeight = weight,
    letterSpacing = tracking.sp,
    lineHeightStyle = Trim,
)

internal val VDriveTypography =
    Typography(
        displayLarge = style(52, 58, FontWeight.SemiBold, -1.6f),
        displayMedium = style(42, 48, FontWeight.SemiBold, -1.3f),
        displaySmall = style(34, 40, FontWeight.SemiBold, -1.0f),
        headlineLarge = style(30, 36, FontWeight.SemiBold, -0.7f),
        headlineMedium = style(25, 31, FontWeight.SemiBold, -0.5f),
        headlineSmall = style(21, 27, FontWeight.SemiBold, -0.4f),
        titleLarge = style(19, 25, FontWeight.SemiBold, -0.3f),
        titleMedium = style(16, 22, FontWeight.Medium, -0.1f),
        titleSmall = style(14, 20, FontWeight.SemiBold, 0f),
        bodyLarge = style(16, 24, FontWeight.Normal, 0.1f),
        bodyMedium = style(15, 22, FontWeight.Normal, 0.1f),
        bodySmall = style(13, 19, FontWeight.Normal, 0.1f),
        labelLarge = style(14, 18, FontWeight.SemiBold, 0.1f),
        labelMedium = style(12, 16, FontWeight.SemiBold, 0.2f),
        labelSmall = style(11, 14, FontWeight.SemiBold, 0.3f),
    )
