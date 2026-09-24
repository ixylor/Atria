package `in`.binkgo.atria.vault

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/** A picked or scanned file's name and size, without reading it. */
object VaultUris {
    data class Meta(val name: String?, val size: Long)

    fun describe(resolver: ContentResolver, uri: Uri): Meta {
        if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val file = uri.path?.let(::File)
            return Meta(file?.name, file?.length() ?: -1)
        }
        return runCatching {
                resolver
                    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                    ?.use { cursor ->
                        if (!cursor.moveToFirst()) return@use Meta(null, -1)
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        Meta(
                            name = if (nameIndex >= 0) cursor.getString(nameIndex) else null,
                            size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else -1,
                        )
                    }
            }
            .getOrNull() ?: Meta(null, -1)
    }
}
