package `in`.binkgo.atria.vault

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * The one place vault bytes touch the disk: `cacheDir/vault/<groupId>/<name>`.
 *
 * Only for handing a file to another app (a PDF viewer, a share target), which
 * needs a real file behind a FileProvider URI. The whole folder is deleted
 * whenever the vault locks and on a fresh app start, so a scan never lingers
 * after the owner has walked away.
 */
object VaultFiles {
    private const val DIR = "vault"
    private const val AUTHORITY_SUFFIX = ".vaultfiles"
    private val UNSAFE = Regex("[/\\\\\\u0000-\\u001f\\u007f]")

    fun dir(context: Context): File = File(context.cacheDir, DIR).apply { mkdirs() }

    /** A folder per group, so the file can keep its real name and two same-named scans cannot collide. */
    fun write(context: Context, groupId: String, mimeType: String, fileName: String?, bytes: ByteArray): File {
        val folder = File(dir(context), groupId.replace(UNSAFE, "")).apply { mkdirs() }
        return File(folder, safeName(fileName, mimeType)).apply { writeBytes(bytes) }
    }

    fun uri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)

    fun clear(context: Context) {
        File(context.cacheDir, DIR).deleteRecursively()
    }

    fun safeName(fileName: String?, mimeType: String): String {
        val cleaned = fileName?.replace(UNSAFE, "")?.trim().orEmpty()
        val base = cleaned.ifEmpty { "document" }
        val ext = extension(mimeType)
        return if (base.lowercase().endsWith(".$ext")) base else "$base.$ext"
    }

    fun extension(mimeType: String): String =
        when (mimeType) {
            "application/pdf" -> "pdf"
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> "jpg"
        }
}
