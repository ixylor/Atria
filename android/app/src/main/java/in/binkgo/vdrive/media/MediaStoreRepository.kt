package `in`.binkgo.vdrive.media

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One item from the device's camera roll.
 *
 * [name] and [size] are the two fields backup matching uses, so they are the
 * two that must come straight from MediaStore rather than being derived.
 */
data class LocalMedia(
    val id: Long,
    val uri: Uri,
    val name: String,
    val size: Long,
    val mimeType: String,
    /** Seconds since epoch, MediaStore's own unit. */
    val dateModified: Long,
    val isVideo: Boolean,
)

/** One page of the camera roll, plus whether asking again would return more. */
data class MediaPage(val items: List<LocalMedia>, val hasMore: Boolean)

/**
 * One on-device folder — MediaStore's "bucket", which is really just the
 * directory the file sits in: Camera, Screenshots, WhatsApp Images, Download.
 *
 * [coverUri] is the newest item in the folder rather than a stored thumbnail,
 * because MediaStore has no concept of an album cover and the newest item is
 * what every gallery app shows.
 */
data class Album(
    val id: Long,
    val name: String,
    val count: Int,
    val coverUri: Uri,
    val coverIsVideo: Boolean,
)

/**
 * Reads images and videos from MediaStore, newest first, one page at a time.
 *
 * One query over `MediaStore.Files` rather than separate image and video
 * queries: a Google-Photos-style grid interleaves both in date order, and
 * merging two separately-paged cursors to get that is strictly more work than
 * filtering on `MEDIA_TYPE` here.
 *
 * Paged rather than read whole. A device with tens of thousands of photos would
 * otherwise spend seconds and tens of megabytes building a list the user sees
 * the first screenful of, and the first screenful is what makes the app feel
 * alive.
 */
class MediaStoreRepository(private val context: Context) {

    companion object {
        /**
         * Roughly five screenfuls in a four-column grid — enough that scrolling
         * rarely catches up with loading, small enough that the first page is
         * effectively instant.
         */
        const val PAGE_SIZE = 120

        /**
         * How many items one automatic sweep will look at per folder.
         *
         * A bound on memory and on cursor work, not on what gets backed up:
         * MediaStore returns newest first, so a folder larger than this is
         * covered over successive runs as the newest items become backed up
         * and stop being candidates.
         */
        const val AUTO_SCAN_CAP = 2_000
    }

    private val collection: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    private val projection =
        arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
        )

    private val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"

    private val selectionArgs =
        arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )

    private val sortOrder = "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"

    /**
     * [offset] items in, at most [limit] items out.
     *
     * `hasMore` is derived by asking for one extra row and dropping it, rather
     * than by comparing the returned count to the limit. Rows are skipped
     * (a zero-byte file, a null name), so a short page does not by itself mean
     * the end of the collection — and treating it that way would silently
     * truncate the gallery.
     */
    /**
     * Every item in one folder, paged through to the end.
     *
     * For the automatic sweep, which must consider the whole folder rather
     * than the first screenful — a photo taken while the app was closed can
     * sit anywhere in it. [AUTO_SCAN_CAP] bounds the work: a folder larger
     * than that is swept newest-first over successive runs rather than held
     * in memory all at once.
     */
    suspend fun allIn(bucketId: Long, cap: Int = AUTO_SCAN_CAP): List<LocalMedia> {
        val collected = ArrayList<LocalMedia>()
        var offset = 0

        while (collected.size < cap) {
            val page = page(offset, PAGE_SIZE, bucketId)
            collected += page.items
            if (!page.hasMore) break
            // Advance by the page size, not by items returned: skipped rows
            // (a zero-byte file, a null name) would otherwise make the offset
            // drift backwards and re-read the same rows forever.
            offset += PAGE_SIZE
        }

        return if (collected.size > cap) collected.subList(0, cap).toList() else collected
    }
    suspend fun page(offset: Int, limit: Int = PAGE_SIZE, bucketId: Long? = null): MediaPage =
        withContext(Dispatchers.IO) {
            val items = ArrayList<LocalMedia>(limit)
            var rawRows = 0

            queryPage(offset, limit + 1, bucketId)?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameColumn =
                    cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val mimeColumn =
                    cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val dateColumn =
                    cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val typeColumn =
                    cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)

                while (cursor.moveToNext()) {
                    rawRows++
                    // The (limit + 1)th row is the sentinel we asked for purely
                    // to learn whether more exist. Never emit it.
                    if (rawRows > limit) break

                    val size = cursor.getLong(sizeColumn)
                    val name = cursor.getString(nameColumn) ?: continue

                    // A zero-byte row is a MediaStore entry whose file is still
                    // being written or has been deleted underneath it.
                    // Uploading it would create an empty node.
                    if (size <= 0L) continue

                    val id = cursor.getLong(idColumn)
                    items.add(
                        LocalMedia(
                            id = id,
                            uri = ContentUris.withAppendedId(collection, id),
                            name = name,
                            size = size,
                            mimeType =
                                cursor.getString(mimeColumn) ?: "application/octet-stream",
                            dateModified = cursor.getLong(dateColumn),
                            isVideo =
                                cursor.getInt(typeColumn) ==
                                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
                        )
                    )
                }

                // Having seen the sentinel is the signal. A short `items` list
                // does not mean the end — rows get skipped — so counting items
                // here would silently truncate the gallery.
                MediaPage(items, hasMore = rawRows > limit)
            } ?: MediaPage(emptyList(), hasMore = false)
        }

    /**
     * Limit and offset reach SQLite two different ways depending on version.
     *
     * API 26 added the query-args Bundle, which is the supported route. Below
     * that the only way is appending a LIMIT clause to the sort order string,
     * which MediaStore passes through to SQLite — undocumented but the standard
     * pre-26 approach, and this app supports API 24.
     */
    private fun queryPage(offset: Int, limit: Int, bucketId: Long?): Cursor? {
        val resolver = context.contentResolver
        // The bucket clause is appended rather than parameterised into the
        // shared constant so an unfiltered page keeps the exact query it had.
        val where =
            if (bucketId == null) selection
            else "$selection AND ${MediaStore.Files.FileColumns.BUCKET_ID} = ?"
        val whereArgs =
            if (bucketId == null) selectionArgs else selectionArgs + bucketId.toString()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val args =
                Bundle().apply {
                    putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Files.FileColumns.DATE_MODIFIED))
                    putInt(
                        ContentResolver.QUERY_ARG_SORT_DIRECTION,
                        ContentResolver.QUERY_SORT_DIRECTION_DESCENDING,
                    )
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, whereArgs)
                    putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
                    putInt(ContentResolver.QUERY_ARG_OFFSET, offset)
                }
            resolver.query(collection, projection, args, null)
        } else {
            resolver.query(
                collection,
                projection,
                where,
                whereArgs,
                "$sortOrder LIMIT $limit OFFSET $offset",
            )
        }
    }

    /**
     * Every folder on the device that holds media, newest-first within each.
     *
     * Aggregated in Kotlin rather than with SQL `GROUP BY`, which MediaStore
     * stopped honouring in the query-args Bundle from API 29 — the documented
     * replacement is to read the rows and group them yourself. The read is
     * cheap because the projection is five small columns and no bitmap is ever
     * decoded; the expensive part of a gallery is images, not rows.
     *
     * The first row seen for a bucket becomes its cover, which is correct
     * precisely because the cursor is sorted newest-first.
     */
    suspend fun albums(): List<Album> =
        withContext(Dispatchers.IO) {
            val projection =
                arrayOf(
                    MediaStore.Files.FileColumns._ID,
                    MediaStore.Files.FileColumns.BUCKET_ID,
                    MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME,
                    MediaStore.Files.FileColumns.MEDIA_TYPE,
                    MediaStore.Files.FileColumns.SIZE,
                )

            // Insertion-ordered, so folders come out with the most recently
            // updated first — the same ordering the photo grid uses.
            val found = LinkedHashMap<Long, Album>()

            context.contentResolver
                .query(collection, projection, selection, selectionArgs, sortOrder)
                ?.use { cursor ->
                    val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                    val bucketColumn =
                        cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_ID)
                    val nameColumn =
                        cursor.getColumnIndexOrThrow(
                            MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME
                        )
                    val typeColumn =
                        cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                    val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)

                    while (cursor.moveToNext()) {
                        // Same skip rule as the photo grid: a zero-byte row is a
                        // file still being written or already deleted, and
                        // counting it would make an album's total disagree with
                        // what opening it shows.
                        if (cursor.getLong(sizeColumn) <= 0L) continue
                        if (cursor.isNull(bucketColumn)) continue

                        val bucketId = cursor.getLong(bucketColumn)
                        val existing = found[bucketId]
                        if (existing != null) {
                            found[bucketId] = existing.copy(count = existing.count + 1)
                            continue
                        }

                        val id = cursor.getLong(idColumn)
                        found[bucketId] =
                            Album(
                                id = bucketId,
                                // A folder with no display name is possible and
                                // is not worth hiding the album over.
                                name = cursor.getString(nameColumn) ?: "Unnamed folder",
                                count = 1,
                                coverUri = ContentUris.withAppendedId(collection, id),
                                coverIsVideo =
                                    cursor.getInt(typeColumn) ==
                                        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
                            )
                    }
                }

            found.values.toList()
        }
}
