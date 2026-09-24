package `in`.binkgo.atria.ui.contacts

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.contacts.ContactHash
import `in`.binkgo.atria.contacts.ContactSyncScheduler
import `in`.binkgo.atria.contacts.ContactSyncWorker
import `in`.binkgo.atria.contacts.ContactsRepository
import `in`.binkgo.atria.contacts.DeviceContacts
import `in`.binkgo.atria.contacts.DeviceIdStore
import `in`.binkgo.atria.contacts.DuplicateReport
import `in`.binkgo.atria.contacts.SyncEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the last backup run did, as the worker reported it. */
data class BackupRunSummary(
    val total: Int,
    val created: Int,
    val updated: Int,
    val alreadyBackedUp: Int,
    val skipped: Int,
)

data class ContactBackupState(
    /** Counting what is on the phone against what the server has. */
    val checking: Boolean = false,
    val checkFailed: Boolean = false,
    val onPhone: Int? = null,
    val backedUp: Int? = null,
    /** New or changed on the phone since the last backup. */
    val toUpload: Int? = null,
    /** A backup is queued or running. What makes the button a spinner. */
    val syncing: Boolean = false,
    /** Queued but held by the network constraint — worth saying, or it looks stuck. */
    val waitingForNetwork: Boolean = false,
    val progressDone: Int = 0,
    val progressOf: Int = 0,
    val lastRun: BackupRunSummary? = null,
    val duplicates: DuplicateReport? = null,
    val findingDuplicates: Boolean = false,
    val removingDuplicates: Boolean = false,
    val message: String? = null,
)

/**
 * The contact backup page: how much of the phone is already in Atria, the
 * backup itself, and cleaning up people stored twice.
 *
 * The backup still runs in [ContactSyncWorker] rather than here, so leaving
 * the page — or the app — mid-run does not abandon it. This only watches that
 * work, which is what lets the button show a real loading state instead of a
 * toast that says "started" and nothing after.
 */
class ContactBackupViewModel(application: Application) : AndroidViewModel(application) {

    private val contacts = ContactsRepository(AppGraph.api(application))

    private val _state = MutableStateFlow(ContactBackupState())
    val state: StateFlow<ContactBackupState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            WorkManager.getInstance(application)
                .getWorkInfosForUniqueWorkFlow(ContactSyncWorker.UNIQUE_NAME)
                .collect { infos -> onWork(infos.firstOrNull()) }
        }
    }

    private fun onWork(info: WorkInfo?) {
        if (info == null) {
            _state.update { it.copy(syncing = false, waitingForNetwork = false) }
            return
        }

        when (info.state) {
            WorkInfo.State.ENQUEUED,
            WorkInfo.State.BLOCKED ->
                _state.update { it.copy(syncing = true, waitingForNetwork = true) }

            WorkInfo.State.RUNNING ->
                _state.update {
                    it.copy(
                        syncing = true,
                        waitingForNetwork = false,
                        progressDone = info.progress.getInt(ContactSyncWorker.PROGRESS_DONE, 0),
                        progressOf = info.progress.getInt(ContactSyncWorker.PROGRESS_OF, 0),
                    )
                }

            WorkInfo.State.SUCCEEDED -> {
                val out = info.outputData
                val run =
                    BackupRunSummary(
                        total = out.getInt(ContactSyncWorker.OUT_TOTAL, 0),
                        created = out.getInt(ContactSyncWorker.OUT_CREATED, 0),
                        updated = out.getInt(ContactSyncWorker.OUT_UPDATED, 0),
                        alreadyBackedUp = out.getInt(ContactSyncWorker.OUT_ALREADY, 0),
                        skipped = out.getInt(ContactSyncWorker.OUT_SKIPPED, 0),
                    )
                // Only a run this page watched is announced. A finished run
                // found on opening is history — shown as the last backup, not
                // reported as if it had just happened.
                val watched = _state.value.syncing
                _state.update {
                    it.copy(
                        syncing = false,
                        waitingForNetwork = false,
                        lastRun = run,
                        message = if (watched) describe(run) else it.message,
                    )
                }
                if (watched) check()
            }

            WorkInfo.State.FAILED,
            WorkInfo.State.CANCELLED -> {
                val wasSyncing = _state.value.syncing
                _state.update {
                    it.copy(
                        syncing = false,
                        waitingForNetwork = false,
                        message = if (wasSyncing) "Backup didn't finish. Try again." else it.message,
                    )
                }
            }
        }
    }

    private fun describe(run: BackupRunSummary): String =
        when {
            run.created == 0 && run.updated == 0 ->
                "All ${run.total} contacts were already backed up. Nothing was added."
            else ->
                buildList {
                    if (run.created > 0) add("${run.created} added")
                    if (run.updated > 0) add("${run.updated} updated")
                    add("${run.alreadyBackedUp} already backed up")
                }.joinToString(" · ")
        }

    /**
     * Counts the phone against the server using the same plan call a backup
     * starts with, so "already backed up" here means exactly what the backup
     * will skip. Sends hashes only — no contact leaves the phone for this.
     */
    fun check() {
        val context = getApplication<Application>()
        if (!DeviceContacts.granted(context)) return

        viewModelScope.launch {
            _state.update { it.copy(checking = true, checkFailed = false) }

            val device = DeviceContacts.read(context, DeviceIdStore.get(context))
            val plan =
                if (device.isEmpty()) null
                else
                    runCatching {
                            contacts.planSync(
                                device.map { SyncEntry(it.sourceKey, ContactHash.of(it)) }
                            )
                        }
                        .getOrNull()

            _state.update {
                when {
                    device.isEmpty() ->
                        it.copy(checking = false, onPhone = 0, backedUp = 0, toUpload = 0)
                    plan == null -> it.copy(checking = false, checkFailed = true)
                    else ->
                        it.copy(
                            checking = false,
                            onPhone = device.size,
                            backedUp = device.size - plan.stale.size,
                            toUpload = plan.stale.size,
                        )
                }
            }
        }
    }

    fun backUp(force: Boolean) {
        val context = getApplication<Application>()
        if (!DeviceContacts.granted(context)) return

        // Marked syncing straight away, before WorkManager's first emission,
        // so a second tap in that gap cannot land on an idle-looking button.
        _state.update { it.copy(syncing = true, progressDone = 0, progressOf = 0) }
        ContactSyncScheduler.syncNow(context, force = force)
    }

    fun findDuplicates() {
        viewModelScope.launch {
            _state.update { it.copy(findingDuplicates = true) }
            val report = runCatching { contacts.duplicates() }.getOrNull()
            _state.update {
                it.copy(
                    findingDuplicates = false,
                    duplicates = report ?: it.duplicates,
                    message = if (report == null) "Couldn't check for duplicates." else it.message,
                )
            }
        }
    }

    fun removeDuplicates() {
        viewModelScope.launch {
            _state.update { it.copy(removingDuplicates = true) }
            val removed = runCatching { contacts.removeDuplicates() }.getOrNull()
            _state.update {
                it.copy(
                    removingDuplicates = false,
                    duplicates = if (removed == null) it.duplicates else DuplicateReport(),
                    message =
                        when (removed) {
                            null -> "Couldn't remove duplicates."
                            0 -> "No duplicates to remove."
                            1 -> "Removed 1 duplicate."
                            else -> "Removed $removed duplicates."
                        },
                )
            }
            if (removed != null && removed > 0) check()
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }
}
