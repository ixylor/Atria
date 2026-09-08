package `in`.binkgo.vdrive.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * The palette, derived from the mark in `ui/brand/VDriveLogo.kt`.
 *
 * Three colours do all the work, and each one has a job it does not share:
 *
 * - **Ink** is the voice — text, the dark ground, anything the user reads.
 * - **Volt** is intent — a control the user can press to make something happen.
 * - **Signal** is proof — and *only* proof. It marks an item that is safely in
 *   v-drive and appears nowhere else. Reassurance is the app's whole job, so it
 *   gets a colour of its own rather than sharing one with buttons; a tick the
 *   same colour as every other affordance is a tick nobody trusts.
 *
 * Everything else is a cool neutral mixed toward Ink rather than a pure grey,
 * so the chrome agrees with the mark instead of sitting on a different axis.
 */
object VDriveBrand {
    val Ink = Color(0xFF1B2559)
    val Volt = Color(0xFF2B3FA8)
    val Signal = Color(0xFF00B3A4)

    /**
     * Values used on top of photographs, where the theme's scheme does not
     * apply: a photo is neither a light nor a dark surface, so tokens meant for
     * one or the other are the wrong tool. These are picked to stay legible
     * against both a white sky and a black shadow.
     */
    val OnPhoto = Color(0xFFFFFFFF)
    val OnPhotoMuted = Color(0xB3FFFFFF)
    val PhotoScrim = Color(0x99000000)

    /** Signal, opaque enough to read as a solid chip over any photograph. */
    val SignalOnPhoto = Color(0xF200A99B)
    val DangerOnPhoto = Color(0xF2C0362C)
}

internal val VDriveLightColors =
    lightColorScheme(
        primary = VDriveBrand.Volt,
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFDDE2FA),
        onPrimaryContainer = Color(0xFF101B4F),
        secondary = Color(0xFF4A5578),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFE1E4EF),
        onSecondaryContainer = VDriveBrand.Ink,
        // Signal, darkened just enough to clear 4.5:1 as text on the light
        // surface. The full-strength value would be a decorative teal here.
        tertiary = Color(0xFF007D74),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFBFEFE9),
        onTertiaryContainer = Color(0xFF00332F),
        error = Color(0xFFA3271F),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFF9DEDC),
        onErrorContainer = Color(0xFF410E0B),
        background = Color(0xFFFBFBFD),
        onBackground = Color(0xFF191E42),
        surface = Color(0xFFFBFBFD),
        onSurface = Color(0xFF191E42),
        surfaceVariant = Color(0xFFE7E9F2),
        onSurfaceVariant = Color(0xFF5A6081),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF6F7FB),
        surfaceContainer = Color(0xFFF1F2F8),
        surfaceContainerHigh = Color(0xFFEBEDF5),
        surfaceContainerHighest = Color(0xFFE5E7F1),
        outline = Color(0xFFB9BDD2),
        outlineVariant = Color(0xFFE0E2EE),
        inverseSurface = Color(0xFF22264A),
        inverseOnSurface = Color(0xFFF1F2F8),
        inversePrimary = Color(0xFFB4C0F5),
        scrim = Color(0xFF000000),
    )

/**
 * Dark is an ink ground, not a black one.
 *
 * The grid is the content and wants a recessive backdrop, but a neutral #111
 * would make the brand disappear after dark. Holding a little of the mark's
 * blue in the darkest surfaces keeps the app recognisable at night and stops
 * the photos looking like they are floating on nothing.
 */
internal val VDriveDarkColors =
    darkColorScheme(
        primary = Color(0xFFAFBDFF),
        onPrimary = Color(0xFF14205C),
        primaryContainer = VDriveBrand.Volt,
        onPrimaryContainer = Color(0xFFDDE2FA),
        secondary = Color(0xFFBFC5DE),
        onSecondary = Color(0xFF29304F),
        secondaryContainer = Color(0xFF3B4266),
        onSecondaryContainer = Color(0xFFDCE1F6),
        tertiary = Color(0xFF4FD8CA),
        onTertiary = Color(0xFF00352F),
        tertiaryContainer = Color(0xFF00655D),
        onTertiaryContainer = Color(0xFFA9F2E9),
        error = Color(0xFFF2B8B5),
        onError = Color(0xFF601410),
        errorContainer = Color(0xFF8C1D18),
        onErrorContainer = Color(0xFFF9DEDC),
        background = Color(0xFF0D0F22),
        onBackground = Color(0xFFE4E6F2),
        surface = Color(0xFF0D0F22),
        onSurface = Color(0xFFE4E6F2),
        surfaceVariant = Color(0xFF262B4C),
        onSurfaceVariant = Color(0xFFA9AECC),
        surfaceContainerLowest = Color(0xFF08091A),
        surfaceContainerLow = Color(0xFF13152B),
        surfaceContainer = Color(0xFF171A33),
        surfaceContainerHigh = Color(0xFF1F2340),
        surfaceContainerHighest = Color(0xFF282D4D),
        outline = Color(0xFF5C6288),
        outlineVariant = Color(0xFF2A2F52),
        inverseSurface = Color(0xFFE4E6F2),
        inverseOnSurface = Color(0xFF191E42),
        inversePrimary = VDriveBrand.Volt,
        scrim = Color(0xFF000000),
    )
