package `in`.binkgo.vdrive.media

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * What "we can read the camera roll" means, which is version-dependent in a
 * way that bites if guessed.
 *
 * Requesting a permission that does not exist on the running version is denied
 * outright rather than ignored, so the set has to be built per API level.
 */
object MediaPermissions {

    /** The permissions to actually request on this device. */
    fun required(): Array<String> =
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                arrayOf(
                    android.Manifest.permission.READ_MEDIA_IMAGES,
                    android.Manifest.permission.READ_MEDIA_VIDEO,
                    // API 34's partial access. Asking for it alongside the full
                    // ones is what lets the system offer "Select photos" rather
                    // than only all-or-nothing.
                    android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                arrayOf(
                    android.Manifest.permission.READ_MEDIA_IMAGES,
                    android.Manifest.permission.READ_MEDIA_VIDEO,
                )
            else -> arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        }

    /**
     * True when we can read at least something.
     *
     * Deliberately not "all granted": on API 34 a user who picks a handful of
     * photos grants only `READ_MEDIA_VISUAL_USER_SELECTED`, and treating that
     * as failure would show a permission wall over a gallery that does in fact
     * have contents.
     */
    fun granted(context: Context): Boolean =
        required().any {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    /**
     * True when the user granted only a hand-picked selection, so the gallery
     * is incomplete by the user's own choice and should say so rather than
     * looking broken.
     */
    fun partialOnly(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        fun has(permission: String) =
            ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
        val full =
            has(android.Manifest.permission.READ_MEDIA_IMAGES) ||
                has(android.Manifest.permission.READ_MEDIA_VIDEO)
        return !full && has(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    }
}
