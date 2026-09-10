package `in`.binkgo.atria.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * The palette, derived from the mark in `ui/brand/AtriaLogo.kt`.
 *
 * Atria is a room, not a network. Every storage product is blue — this app's
 * own first identity was — so the ground here is the deep green-black of a
 * shaded courtyard, and the one warm colour is the light coming through the
 * opening in the roof.
 *
 * Three colours do all the work, and each has a job it does not share:
 *
 * - **Ink** is the ground and the voice — the dark surface, and anything read.
 * - **Lumen** is intent, and the light in the mark's basin. It marks a control
 *   the user can press to make something happen, and nothing else. Spent more
 *   freely it stops reading as light and starts reading as gilding.
 * - **Signal** is proof, and *only* proof. It marks an item safely in Atria.
 *   Reassurance is half of what this app is for, so it keeps a colour of its
 *   own rather than sharing one with buttons; a tick the same colour as every
 *   other affordance is a tick nobody reads.
 *
 * Everything else is a green-cool neutral mixed toward Ink rather than a pure
 * grey, so the chrome agrees with the mark instead of sitting on its own axis.
 */
object AtriaBrand {
    val Ink = Color(0xFF101E19)
    val Lumen = Color(0xFFE0A94A)
    val Signal = Color(0xFF5FD3A0)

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
    val SignalOnPhoto = Color(0xF244C089)
    val DangerOnPhoto = Color(0xF2B4514C)
}

/**
 * Light is the courtyard at noon: a warm-neutral plaster ground rather than
 * white, so the amber has something to sit against that is not glare.
 */
internal val AtriaLightColors =
    lightColorScheme(
        // Lumen is a light colour, so anything on top of it must be the dark
        // ground; white on amber fails contrast outright.
        primary = Color(0xFF7A5410),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFF7E3BC),
        onPrimaryContainer = Color(0xFF2A1C00),
        secondary = Color(0xFF4C6156),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDCE7DF),
        onSecondaryContainer = Color(0xFF0C1F18),
        // Signal, darkened just enough to clear 4.5:1 as text on the light
        // surface. The full-strength value would be decorative mint here.
        tertiary = Color(0xFF00694B),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFB4EFD3),
        onTertiaryContainer = Color(0xFF002114),
        error = Color(0xFF9A322E),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFF9DEDC),
        onErrorContainer = Color(0xFF410E0B),
        background = Color(0xFFFAFAF6),
        onBackground = Color(0xFF171D1A),
        surface = Color(0xFFFAFAF6),
        onSurface = Color(0xFF171D1A),
        surfaceVariant = Color(0xFFE4EAE3),
        onSurfaceVariant = Color(0xFF4A5751),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF4F5F0),
        surfaceContainer = Color(0xFFEFF1EB),
        surfaceContainerHigh = Color(0xFFE9ECE5),
        surfaceContainerHighest = Color(0xFFE3E7DF),
        outline = Color(0xFFAFB9B2),
        outlineVariant = Color(0xFFDDE3DC),
        inverseSurface = Color(0xFF1B302A),
        inverseOnSurface = Color(0xFFEFF1EB),
        inversePrimary = AtriaBrand.Lumen,
        scrim = Color(0xFF000000),
    )

/**
 * Dark is the room the mark is drawn from, and the app's real setting.
 *
 * A neutral #111 would make the brand disappear after dark; holding the mark's
 * green in the darkest surfaces keeps the app recognisable at night and stops
 * the photographs looking like they float on nothing.
 */
internal val AtriaDarkColors =
    darkColorScheme(
        primary = AtriaBrand.Lumen,
        onPrimary = Color(0xFF241A00),
        primaryContainer = Color(0xFF5C3F00),
        onPrimaryContainer = Color(0xFFF7E3BC),
        secondary = Color(0xFFB6C9BC),
        onSecondary = Color(0xFF21352C),
        secondaryContainer = Color(0xFF374B41),
        onSecondaryContainer = Color(0xFFD2E5D8),
        tertiary = AtriaBrand.Signal,
        onTertiary = Color(0xFF003825),
        tertiaryContainer = Color(0xFF005138),
        onTertiaryContainer = Color(0xFFB4EFD3),
        error = Color(0xFFF2B8B5),
        onError = Color(0xFF601410),
        errorContainer = Color(0xFF8C1D18),
        onErrorContainer = Color(0xFFF9DEDC),
        background = AtriaBrand.Ink,
        onBackground = Color(0xFFECEEE8),
        surface = AtriaBrand.Ink,
        onSurface = Color(0xFFECEEE8),
        surfaceVariant = Color(0xFF24463B),
        onSurfaceVariant = Color(0xFF90A79A),
        surfaceContainerLowest = Color(0xFF0A1511),
        surfaceContainerLow = Color(0xFF152722),
        surfaceContainer = Color(0xFF1B342C),
        surfaceContainerHigh = Color(0xFF203D33),
        surfaceContainerHighest = Color(0xFF27473B),
        outline = Color(0xFF5C7568),
        outlineVariant = Color(0xFF2B4A3E),
        inverseSurface = Color(0xFFECEEE8),
        inverseOnSurface = Color(0xFF171D1A),
        inversePrimary = Color(0xFF7A5410),
        scrim = Color(0xFF000000),
    )
