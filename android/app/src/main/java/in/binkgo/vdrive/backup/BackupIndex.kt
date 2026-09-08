package `in`.binkgo.vdrive.backup

import `in`.binkgo.vdrive.drive.ManifestEntry
import `in`.binkgo.vdrive.media.LocalMedia

/**
 * Answers "is this local photo already on the server?" for every tile in the
 * grid, without a network call per tile.
 *
 * The match is filename plus exact byte count. That is a deliberate
 * approximation with a known false positive: two genuinely different files that
 * share a name AND an exact size read as the same file, and `IMG_0001.JPG`
 * recurring across devices is the realistic way to hit it. The full design
 * pairs this cheap filter with a SHA-256 confirmation cached per MediaStore id,
 * which removes the false positive; that cache is not built yet, so today a
 * collision means a photo is shown as backed up when it is not.
 *
 * Chosen anyway because the alternative on a first run is hashing every file on
 * the device — gigabytes of reads — before the grid can say anything at all.
 * The hash is computed during upload regardless, so the confirmation step is
 * additive rather than a rewrite.
 */
class BackupIndex private constructor(private val keys: Set<String>) {

    fun isBackedUp(media: LocalMedia): Boolean = isBackedUp(media.name, media.size)

    /**
     * The same question asked without a [LocalMedia]. The backup queue stores
     * primitives so its logic stays testable off-device, and building a
     * throwaway [LocalMedia] just to ask this would drag `android.net.Uri` back
     * into that path.
     */
    fun isBackedUp(name: String, size: Long): Boolean = key(name, size) in keys

    /** A copy of this index with one more file counted as present. */
    fun plus(media: LocalMedia): BackupIndex = BackupIndex(keys + key(media.name, media.size))

    companion object {
        val EMPTY = BackupIndex(emptySet())

        fun from(entries: List<ManifestEntry>): BackupIndex =
            BackupIndex(entries.mapTo(HashSet()) { key(it.name, it.size) })

        /**
         * Newline as the separator: a filename cannot contain one, and the size
         * is digits, so no two distinct (name, size) pairs can spell the same
         * key.
         */
        private fun key(name: String, size: Long) = name + "\n" + size
    }
}
