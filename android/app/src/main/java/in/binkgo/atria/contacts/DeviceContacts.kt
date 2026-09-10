package `in`.binkgo.atria.contacts

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One repeated field, in the shape the server's `contact_field` expects. */
data class DeviceField(
    /** `phone | email | address | url | im | relation | date` */
    val kind: String,
    val label: String?,
    val value: String,
    val valueDate: PartialDate? = null,
)

/** One contact as it exists on this phone. */
data class DeviceContact(
    /** `"${deviceId}:${lookupKey}"` — stable across edits and account merges. */
    val sourceKey: String,
    val displayName: String,
    val prefix: String? = null,
    val givenName: String? = null,
    val middleName: String? = null,
    val familyName: String? = null,
    val suffix: String? = null,
    val nickname: String? = null,
    val organization: String? = null,
    val jobTitle: String? = null,
    val department: String? = null,
    val birthday: PartialDate? = null,
    val anniversary: PartialDate? = null,
    val notes: String? = null,
    val fields: List<DeviceField> = emptyList(),
    /**
     * Identifies the current photo without reading it.
     *
     * `PHOTO_ID` changes whenever the picture does, so hashing it is enough to
     * notice a new one — and it costs nothing, whereas hashing the bytes would
     * mean decoding every contact's photo on every sync.
     */
    val photoFingerprint: String? = null,
    val photoUri: String? = null,
)

/**
 * Reads the phone's address book.
 *
 * Read-only by design: the sync is one-way, so this file never writes and the
 * app never asks for `WRITE_CONTACTS`. Atria is a durable copy of your phone,
 * not a second source of truth for it.
 */
object DeviceContacts {

    const val PERMISSION = android.Manifest.permission.READ_CONTACTS

    fun granted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED

    private val DATA_PROJECTION =
        arrayOf(
            ContactsContract.Data.LOOKUP_KEY,
            ContactsContract.Data.MIMETYPE,
            ContactsContract.Data.DISPLAY_NAME_PRIMARY,
            ContactsContract.Data.PHOTO_ID,
            ContactsContract.Data.PHOTO_URI,
            ContactsContract.Data.DATA1,
            ContactsContract.Data.DATA2,
            ContactsContract.Data.DATA3,
            ContactsContract.Data.DATA4,
            ContactsContract.Data.DATA5,
            ContactsContract.Data.DATA6,
        )

    /**
     * Every contact on the device, assembled from one pass over `Data`.
     *
     * One query rather than one per contact: the `Data` table is already a row
     * per field, so walking it once and grouping by lookup key is the whole job.
     * A query per contact would be thousands of cursors for a normal phone.
     */
    suspend fun read(context: Context, deviceId: String): List<DeviceContact> =
        withContext(Dispatchers.IO) {
            if (!granted(context)) return@withContext emptyList()

            val builders = LinkedHashMap<String, Builder>()

            context.contentResolver
                .query(
                    ContactsContract.Data.CONTENT_URI,
                    DATA_PROJECTION,
                    // Deleted and invisible rows are excluded by the provider
                    // already; this only drops rows with no contact to belong to.
                    "${ContactsContract.Data.LOOKUP_KEY} is not null",
                    null,
                    null,
                )
                ?.use { cursor ->
                    consume(cursor) { key ->
                        builders.getOrPut(key) { Builder(sourceKey = "$deviceId:$key") }
                    }
                }

            builders.values.mapNotNull { it.build() }
        }

    /**
     * One contact, chosen by the user from the system picker.
     *
     * Separate from [read] for one reason worth the duplication: the picker
     * grants read access to the contact it returns, so importing a single
     * person needs no `READ_CONTACTS` permission at all. Someone unwilling to
     * hand over their whole address book can still copy in the few people they
     * care about.
     *
     * [contactUri] is what `ActivityResultContracts.PickContact` hands back — a
     * `Contacts` row rather than a `Data` row, so the lookup key is read from it
     * first and the fields are then queried by that key.
     */
    suspend fun readOne(context: Context, contactUri: Uri, deviceId: String): DeviceContact? =
        withContext(Dispatchers.IO) {
            val lookupKey =
                context.contentResolver
                    .query(
                        contactUri,
                        arrayOf(ContactsContract.Contacts.LOOKUP_KEY),
                        null,
                        null,
                        null,
                    )
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                    ?: return@withContext null

            val builder = Builder(sourceKey = "$deviceId:$lookupKey")

            context.contentResolver
                .query(
                    ContactsContract.Data.CONTENT_URI,
                    DATA_PROJECTION,
                    "${ContactsContract.Data.LOOKUP_KEY} = ?",
                    arrayOf(lookupKey),
                    null,
                )
                ?.use { cursor -> consume(cursor) { builder } }

            builder.build()
        }

    /**
     * Walks a `Data` cursor into builders.
     *
     * [builderFor] maps a lookup key to the builder that should receive the row,
     * which is the only thing that differs between reading the whole book and
     * reading one contact — so the mime-type dispatch below exists once rather
     * than twice, and the two paths cannot drift into disagreeing about what a
     * contact is.
     */
    private fun consume(cursor: Cursor, builderFor: (String) -> Builder?) {
        val lookupKey = cursor.getColumnIndexOrThrow(ContactsContract.Data.LOOKUP_KEY)
        val mimeType = cursor.getColumnIndexOrThrow(ContactsContract.Data.MIMETYPE)
        val displayName = cursor.getColumnIndexOrThrow(ContactsContract.Data.DISPLAY_NAME_PRIMARY)
        val photoId = cursor.getColumnIndexOrThrow(ContactsContract.Data.PHOTO_ID)
        val photoUri = cursor.getColumnIndexOrThrow(ContactsContract.Data.PHOTO_URI)
        val data1 = cursor.getColumnIndexOrThrow(ContactsContract.Data.DATA1)
        val data2 = cursor.getColumnIndexOrThrow(ContactsContract.Data.DATA2)
        val data3 = cursor.getColumnIndexOrThrow(ContactsContract.Data.DATA3)
        val data4 = cursor.getColumnIndexOrThrow(ContactsContract.Data.DATA4)
        val data5 = cursor.getColumnIndexOrThrow(ContactsContract.Data.DATA5)
        val data6 = cursor.getColumnIndexOrThrow(ContactsContract.Data.DATA6)

        while (cursor.moveToNext()) {
            val key = cursor.getString(lookupKey) ?: continue
            val builder = builderFor(key) ?: continue

            // Carried on every row of a contact, so the first row that has them
            // wins and later rows do not overwrite with a null.
            if (builder.displayName == null) builder.displayName = cursor.getString(displayName)
            if (builder.photoFingerprint == null) {
                builder.photoFingerprint = cursor.getString(photoId)?.takeIf { it != "0" }
            }
            if (builder.photoUri == null) builder.photoUri = cursor.getString(photoUri)

            when (cursor.getString(mimeType)) {
                CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE -> {
                    builder.givenName = cursor.getString(data2)
                    builder.familyName = cursor.getString(data3)
                    builder.prefix = cursor.getString(data4)
                    builder.middleName = cursor.getString(data5)
                    builder.suffix = cursor.getString(data6)
                }

                CommonDataKinds.Nickname.CONTENT_ITEM_TYPE ->
                    builder.nickname = cursor.getString(data1)

                CommonDataKinds.Organization.CONTENT_ITEM_TYPE -> {
                    builder.organization = cursor.getString(data1)
                    builder.jobTitle = cursor.getString(data4)
                    builder.department = cursor.getString(data5)
                }

                CommonDataKinds.Note.CONTENT_ITEM_TYPE -> builder.notes = cursor.getString(data1)

                CommonDataKinds.Phone.CONTENT_ITEM_TYPE ->
                    builder.field(
                        "phone",
                        phoneLabel(cursor.getInt(data2), cursor.getString(data3)),
                        cursor.getString(data1),
                    )

                CommonDataKinds.Email.CONTENT_ITEM_TYPE ->
                    builder.field(
                        "email",
                        emailLabel(cursor.getInt(data2), cursor.getString(data3)),
                        cursor.getString(data1),
                    )

                CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE ->
                    builder.field("address", cursor.getString(data3), cursor.getString(data1))

                CommonDataKinds.Website.CONTENT_ITEM_TYPE ->
                    builder.field("url", null, cursor.getString(data1))

                CommonDataKinds.Im.CONTENT_ITEM_TYPE ->
                    builder.field("im", cursor.getString(data5), cursor.getString(data1))

                CommonDataKinds.Relation.CONTENT_ITEM_TYPE ->
                    builder.field("relation", cursor.getString(data3), cursor.getString(data1))

                CommonDataKinds.Event.CONTENT_ITEM_TYPE ->
                    builder.event(
                        cursor.getInt(data2),
                        cursor.getString(data1),
                        cursor.getString(data3),
                    )
            }
        }
    }

    /**
     * The user's own label wins over the type when they set one — a number
     * labelled "Landline" should not come back as "Other".
     */
    private fun phoneLabel(type: Int, custom: String?): String? =
        custom?.takeIf { it.isNotBlank() }
            ?: when (type) {
                CommonDataKinds.Phone.TYPE_MOBILE -> "mobile"
                CommonDataKinds.Phone.TYPE_HOME -> "home"
                CommonDataKinds.Phone.TYPE_WORK -> "work"
                CommonDataKinds.Phone.TYPE_MAIN -> "main"
                CommonDataKinds.Phone.TYPE_FAX_HOME,
                CommonDataKinds.Phone.TYPE_FAX_WORK -> "fax"
                else -> null
            }

    private fun emailLabel(type: Int, custom: String?): String? =
        custom?.takeIf { it.isNotBlank() }
            ?: when (type) {
                CommonDataKinds.Email.TYPE_HOME -> "home"
                CommonDataKinds.Email.TYPE_WORK -> "work"
                else -> null
            }

    private class Builder(val sourceKey: String) {
        var displayName: String? = null
        var prefix: String? = null
        var givenName: String? = null
        var middleName: String? = null
        var familyName: String? = null
        var suffix: String? = null
        var nickname: String? = null
        var organization: String? = null
        var jobTitle: String? = null
        var department: String? = null
        var notes: String? = null
        var birthday: PartialDate? = null
        var anniversary: PartialDate? = null
        var photoFingerprint: String? = null
        var photoUri: String? = null
        val fields = mutableListOf<DeviceField>()

        fun field(kind: String, label: String?, value: String?) {
            val trimmed = value?.trim().orEmpty()
            if (trimmed.isEmpty()) return
            fields += DeviceField(kind, label?.trim()?.takeIf { it.isNotEmpty() }, trimmed)
        }

        /**
         * Birthday and anniversary get their own columns; anything else the
         * user saved as a date becomes a `date` field, keeping its label.
         */
        fun event(type: Int, raw: String?, customLabel: String?) {
            val parsed = PartialDate.parse(raw) ?: return
            when (type) {
                CommonDataKinds.Event.TYPE_BIRTHDAY -> birthday = parsed
                CommonDataKinds.Event.TYPE_ANNIVERSARY -> anniversary = parsed
                else ->
                    fields +=
                        DeviceField(
                            kind = "date",
                            label = customLabel?.trim()?.takeIf { it.isNotEmpty() } ?: "Date",
                            value = parsed.toWire(),
                            valueDate = parsed,
                        )
            }
        }

        /**
         * Null when there is nothing to name the contact by.
         *
         * The provider does hold rows like this — a stray entry from a synced
         * account with only an account type on it. Sending one would be a row
         * the owner can never find again, and the server refuses it anyway.
         */
        fun build(): DeviceContact? {
            val name =
                displayName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: listOfNotNull(givenName, middleName, familyName)
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .joinToString(" ")
                        .takeIf { it.isNotEmpty() }
                    ?: nickname?.trim()?.takeIf { it.isNotEmpty() }
                    ?: organization?.trim()?.takeIf { it.isNotEmpty() }
                    ?: fields.firstOrNull()?.value
                    ?: return null

            return DeviceContact(
                sourceKey = sourceKey,
                displayName = name,
                prefix = prefix,
                givenName = givenName,
                middleName = middleName,
                familyName = familyName,
                suffix = suffix,
                nickname = nickname,
                organization = organization,
                jobTitle = jobTitle,
                department = department,
                birthday = birthday,
                anniversary = anniversary,
                notes = notes,
                fields = fields.toList(),
                photoFingerprint = photoFingerprint,
                photoUri = photoUri,
            )
        }
    }
}
