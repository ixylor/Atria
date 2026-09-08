package `in`.binkgo.vdrive.ui.settings

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/**
 * Reads a server address off a QR code.
 *
 * Google's code scanner rather than CameraX plus ML Kit because it needs **no
 * CAMERA permission**: the preview and the shutter live in a Play Services
 * activity, and this app only ever receives the decoded string. Asking a backup
 * app for camera access to save someone typing a URL is a bad trade.
 *
 * The scanning module is downloaded by Play Services on first use, so the first
 * scan on a device can fail while that happens. That is reported as an ordinary
 * error rather than retried: the address can always be typed instead.
 */
object QrScan {

    /**
     * [onResult] receives the raw contents of the code. [onError] receives a
     * message fit to show a person — never an exception class name.
     */
    fun start(context: Context, onResult: (String) -> Unit, onError: (String) -> Unit) {
        val options =
            GmsBarcodeScannerOptions.Builder()
                // Only QR. Letting it match every symbology means a barcode on
                // a parcel can satisfy a scan for a server address.
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build()

        val task: Task<Barcode> =
            runCatching { GmsBarcodeScanning.getClient(context, options).startScan() }
                .getOrElse {
                    onError("Scanning isn't available on this device. Type the address instead.")
                    return
                }

        task.addOnSuccessListener { barcode ->
                val value = barcode.rawValue?.trim()
                if (value.isNullOrEmpty()) onError("That code was empty.") else onResult(value)
            }
            // Cancelling is a normal way to leave the scanner, so it must not
            // look like something went wrong.
            .addOnCanceledListener {}
            .addOnFailureListener {
                onError("Couldn't read that code. Try again, or type the address.")
            }
    }
}

/**
 * Turns whatever was in the code into something worth sending to the server.
 *
 * A QR code is an untrusted input that arrives in one gesture, so it is checked
 * here rather than trusted because it came from a camera. Anything that is not
 * plain http(s) is rejected — an address the app cannot talk to is a
 * misconfiguration that would otherwise present as the server being down.
 */
fun serverUrlFromScan(raw: String): String? {
    val trimmed = raw.trim().trimEnd('/')
    if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return null
    // "https://" alone parses as a URL with no host, which would be accepted
    // and then fail every request.
    val afterScheme = trimmed.substringAfter("://")
    if (afterScheme.isEmpty() || afterScheme.startsWith("/")) return null
    return trimmed
}
