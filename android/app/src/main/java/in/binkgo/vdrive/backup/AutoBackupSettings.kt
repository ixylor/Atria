package `in`.binkgo.vdrive.backup

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Which connections a backup run is allowed to use. */
enum class RequiredNetwork {
    /** Wi-Fi and other connections the system does not consider metered. */
    Unmetered,

    /** Anything connected, mobile data included. */
    Any,
}

/**
 * What the user asked auto backup to do.
 *
 * A plain value with the decision rules on it, deliberately holding no Android
 * types. The rule that matters — which photos qualify — is then testable
 * without a device, and [AutoBackupStore] below is left with nothing but
 * persistence.
 */
data class AutoBackupSettings(
    val enabled: Boolean,
    val wifiOnly: Boolean,
    /** MediaStore bucket ids of the folders the user chose. */
    val folderIds: Set<Long>,
) {
    val requiredNetwork: RequiredNetwork
        get() = if (wifiOnly) RequiredNetwork.Unmetered else RequiredNetwork.Any

    /**
     * Whether a photo in [bucketId] should be backed up without being asked
     * for.
     *
     * An empty [folderIds] means nothing qualifies. Reading it as "everything"
     * would upload a user's entire library the instant they turned the switch
     * on and before they chose a folder, which is exactly the surprise this
     * feature must not spring.
     */
    fun shouldBackUp(bucketId: Long?): Boolean =
        enabled && bucketId != null && bucketId in folderIds

    companion object {
        /**
         * Off, and Wi-Fi only for when it is switched on. Both halves are
         * deliberate: auto backup is opt-in, and the first run must not spend
         * a mobile data allowance nobody offered.
         */
        val Default = AutoBackupSettings(enabled = false, wifiOnly = true, folderIds = emptySet())
    }
}

private val Context.autoBackupDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "auto_backup")

private val ENABLED = booleanPreferencesKey("enabled")
private val WIFI_ONLY = booleanPreferencesKey("wifi_only")

/**
 * Bucket ids are `Long`, and DataStore Preferences has no long-set key — so
 * they are stored as strings and parsed back. Anything unparseable is dropped
 * rather than throwing: a corrupt entry should cost one folder, not the
 * feature.
 */
private val FOLDERS = stringSetPreferencesKey("folder_ids")

/** Persistence for [AutoBackupSettings], and nothing else. */
class AutoBackupStore(context: Context) {
    private val store = context.applicationContext.autoBackupDataStore

    val settings: Flow<AutoBackupSettings> =
        store.data.map { prefs ->
            AutoBackupSettings(
                enabled = prefs[ENABLED] ?: AutoBackupSettings.Default.enabled,
                wifiOnly = prefs[WIFI_ONLY] ?: AutoBackupSettings.Default.wifiOnly,
                folderIds = prefs[FOLDERS].orEmpty().mapNotNull(String::toLongOrNull).toSet(),
            )
        }

    suspend fun setEnabled(enabled: Boolean) {
        store.edit { it[ENABLED] = enabled }
    }

    suspend fun setWifiOnly(wifiOnly: Boolean) {
        store.edit { it[WIFI_ONLY] = wifiOnly }
    }

    suspend fun setFolders(folderIds: Set<Long>) {
        store.edit { prefs -> prefs[FOLDERS] = folderIds.map(Long::toString).toSet() }
    }

    suspend fun toggleFolder(folderId: Long) {
        store.edit { prefs ->
            val current = prefs[FOLDERS].orEmpty()
            val key = folderId.toString()
            prefs[FOLDERS] = if (key in current) current - key else current + key
        }
    }
}
