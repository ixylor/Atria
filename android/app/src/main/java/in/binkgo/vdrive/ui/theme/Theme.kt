package `in`.binkgo.vdrive.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * The app's theme.
 *
 * **Dynamic colour is deliberately off.** It is the right default for a launcher
 * or a notes app, where matching the wallpaper makes the app feel like part of
 * the phone. It is the wrong default here twice over: the palette is the only
 * thing telling the user their photos are in *their* drive rather than someone
 * else's, and Signal means "safely backed up" — a meaning that survives exactly
 * as long as the colour does. Letting a wallpaper repaint the tick would leave
 * the app's one piece of reassurance saying whatever the wallpaper felt like.
 */
@Composable
fun VDriveTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) VDriveDarkColors else VDriveLightColors,
        typography = VDriveTypography,
        shapes = VDriveShapes,
        content = content,
    )
}

/**
 * Which way the status and navigation bar icons should be drawn.
 *
 * `enableEdgeToEdge` picks this once, from the system's own light/dark setting,
 * and then never changes it. That is wrong for a viewer that puts a black
 * background under the status bar while the phone is in light mode: the clock
 * and the battery are drawn dark on black and simply vanish. Screens that own
 * the full window say what is behind the bars, and this follows them.
 */
@Composable
fun SystemBarIcons(lightIcons: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return

    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).run {
            // The platform flag is named for the *bar*, not the icons: setting
            // it asks for the dark glyphs that suit a light background. Callers
            // say what they want to see, so the inversion stays here.
            isAppearanceLightStatusBars = !lightIcons
            isAppearanceLightNavigationBars = !lightIcons
        }
    }
}
