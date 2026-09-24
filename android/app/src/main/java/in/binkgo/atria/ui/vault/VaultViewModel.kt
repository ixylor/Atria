package `in`.binkgo.atria.ui.vault

import android.app.Application
import android.net.Uri
import android.util.LruCache
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.binkgo.atria.AppGraph
import `in`.binkgo.atria.ui.contacts.localIsoDate
import `in`.binkgo.atria.vault.ExpiringReport
import `in`.binkgo.atria.vault.PendingFile
import `in`.binkgo.atria.vault.UploadOutcome
import `in`.binkgo.atria.vault.VaultDraft
import `in`.binkgo.atria.vault.VaultDocument
import `in`.binkgo.atria.vault.VaultDocumentSummary
import `in`.binkgo.atria.vault.VaultFile
import `in`.binkgo.atria.vault.VaultFiles
import `in`.binkgo.atria.vault.VaultImages
import `in`.binkgo.atria.vault.VaultRepository
import `in`.binkgo.atria.vault.VaultSection
import `in`.binkgo.atria.vault.VaultSections
import `in`.binkgo.atria.vault.VaultUploadRules
import `in`.binkgo.atria.vault.VaultUris
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A full-screen image being shown. Not a data class: it holds a ByteArray. */
class VaultViewing(
    val documentId: String,
    val groupId: String,
    val bytes: ByteArray?,
    val failed: Boolean,
)

data class VaultUiState(
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val error: String? = null,
    val documents: List<VaultDocumentSummary> = emptyList(),
    val openId: String? = null,
    val open: VaultDocument? = null,
    val openError: String? = null,
    val viewing: VaultViewing? = null,
    /** Downloading originals for a share or a PDF viewer. */
    val busy: Boolean = false,
    val message: String? = null,
    /** For the Atria-tab row, read before unlock. Carries no numbers. */
    val summary: ExpiringReport? = null,
    val draft: VaultDraft? = null,
    val saving: Boolean = false,
) {
    val sections: List<VaultSection>
        get() = VaultSections.of(documents)
}

/**
 * The vault's screens. Everything read here is behind the lock, except
 * [refreshSummary], and [forget] drops it from memory when the lock closes.
 */
class VaultViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = VaultRepository(AppGraph.api(application))

    /** Previews in memory only, never on disk. A screenful is well under a couple of megabytes. */
    private val previews = LruCache<String, ByteArray>(PREVIEW_CACHE_ENTRIES)

    private val _state = MutableStateFlow(VaultUiState())
    val state: StateFlow<VaultUiState> = _state.asStateFlow()

    fun refresh() {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val documents = repository.list(localIsoDate())
            _state.update {
                if (documents == null) {
                    it.copy(loading = false, loadedOnce = true, error = "Couldn't reach Atria")
                } else {
                    it.copy(loading = false, loadedOnce = true, documents = documents)
                }
            }
        }
    }

    fun refreshSummary() {
        viewModelScope.launch {
            val report = repository.expiring(localIsoDate(), SUMMARY_WINDOW_DAYS) ?: return@launch
            _state.update { it.copy(summary = report) }
        }
    }

    fun open(id: String) {
        _state.update { it.copy(openId = id, open = null, openError = null) }
        loadOpen(id)
    }

    fun retryOpen() {
        _state.value.openId?.let(::loadOpen)
    }

    private fun loadOpen(id: String) {
        viewModelScope.launch {
            val document = repository.detail(id, localIsoDate())
            _state.update { s ->
                when {
                    s.openId != id -> s
                    document == null -> s.copy(openError = "Couldn't open this document")
                    else -> s.copy(open = document, openError = null)
                }
            }
        }
    }

    fun close() {
        _state.update { it.copy(openId = null, open = null, openError = null, viewing = null) }
    }

    suspend fun preview(documentId: String, groupId: String): ByteArray? {
        previews.get(groupId)?.let { return it }
        return repository.fileBytes(documentId, groupId, "preview")?.also { previews.put(groupId, it) }
    }

    fun view(file: VaultFile) {
        val documentId = _state.value.openId ?: return
        _state.update { it.copy(viewing = VaultViewing(documentId, file.groupId, null, failed = false)) }
        viewModelScope.launch {
            val bytes = repository.fileBytes(documentId, file.groupId, "original")
            _state.update { s ->
                if (s.viewing?.groupId != file.groupId) s
                else s.copy(viewing = VaultViewing(documentId, file.groupId, bytes, failed = bytes == null))
            }
        }
    }

    fun closeViewer() {
        _state.update { it.copy(viewing = null) }
    }

    /**
     * Downloads originals into the vault's cache folder and hands the files to
     * [onReady] on the main thread, for a viewer or a share sheet. A partial
     * download still hands over what arrived, and says the rest did not.
     */
    fun export(files: List<VaultFile>, onReady: (List<Pair<File, String>>) -> Unit) {
        val documentId = _state.value.openId ?: return
        if (_state.value.busy || files.isEmpty()) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val ready =
                files.mapNotNull { file ->
                    val bytes =
                        repository.fileBytes(documentId, file.groupId, "original") ?: return@mapNotNull null
                    val written =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                    VaultFiles.write(getApplication(), file.groupId, file.mimeType, file.fileName, bytes)
                                }
                                .getOrNull()
                        } ?: return@mapNotNull null
                    written to file.mimeType
                }
            _state.update {
                it.copy(
                    busy = false,
                    message = if (ready.size < files.size) "Couldn't download every file" else it.message,
                )
            }
            if (ready.isNotEmpty()) onReady(ready)
        }
    }

    fun deleteOpen() {
        val id = _state.value.openId ?: return
        viewModelScope.launch {
            if (repository.delete(id)) {
                close()
                _state.update { it.copy(documents = it.documents.filterNot { d -> d.id == id }, message = "Deleted") }
                refreshSummary()
            } else {
                _state.update { it.copy(message = "Couldn't delete. Try again") }
            }
        }
    }

    /**
     * Drops everything read from behind the lock. Called whenever it closes, so
     * a locked app in the background holds no numbers or scans in memory. The
     * summary stays: it is what the Atria row shows without unlocking.
     */
    fun forget() {
        previews.evictAll()
        _state.update {
            it.copy(
                documents = emptyList(),
                loadedOnce = false,
                error = null,
                openId = null,
                open = null,
                openError = null,
                viewing = null,
            )
        }
    }

    fun messageShown() {
        _state.update { it.copy(message = null) }
    }

    fun startCreate() {
        _state.update { it.copy(draft = VaultDraft()) }
    }

    fun startEdit() {
        val doc = _state.value.open ?: return
        _state.update { it.copy(draft = VaultDraft.from(doc)) }
    }

    fun updateDraft(draft: VaultDraft) {
        _state.update { it.copy(draft = draft) }
    }

    fun cancelEdit() {
        if (_state.value.saving) return
        _state.update { it.copy(draft = null) }
    }

    /**
     * Adds scanned pages or a picked file to the draft. A file that can never
     * be accepted (a GIF, a PDF over 4 MB) is refused here, with a reason,
     * rather than after the owner has pressed Save.
     */
    fun addFiles(uris: List<Uri>, fromScanner: Boolean) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            val added = mutableListOf<PendingFile>()
            var refusal: String? = null
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    val mime = resolver.getType(uri) ?: if (fromScanner) "image/jpeg" else null
                    val meta = VaultUris.describe(resolver, uri)
                    when (val decision = VaultUploadRules.decide(mime, meta.size)) {
                        is VaultUploadRules.Decision.Refuse -> refusal = decision.reason
                        else ->
                            if (mime != null) {
                                added += PendingFile(UUID.randomUUID().toString(), uri.toString(), mime, meta.name)
                            }
                    }
                }
            }
            _state.update { s ->
                s.copy(
                    draft = s.draft?.let { it.copy(pending = it.pending + added) },
                    message = refusal ?: s.message,
                )
            }
        }
    }

    /**
     * Saves the card, then its files one at a time.
     *
     * The document's id goes into the draft as soon as it exists, and each
     * file leaves the pending list as soon as it is stored. A save that fails
     * halfway can therefore be retried with the same button, and nothing is
     * duplicated. The form closes only when every file is in.
     */
    fun save() {
        val draft = _state.value.draft ?: return
        if (_state.value.saving || draft.problem != null) return
        _state.update { it.copy(saving = true) }

        viewModelScope.launch {
            val today = localIsoDate()
            val saved =
                if (draft.id == null) repository.create(draft.toInput(), today)
                else repository.update(draft.id, draft.toInput(), today)
            if (saved == null) {
                _state.update { it.copy(saving = false, message = "Couldn't save. Check your connection") }
                return@launch
            }
            _state.update { s -> s.copy(draft = s.draft?.copy(id = saved.id)) }

            for (groupId in draft.removedGroupIds) {
                if (repository.deleteFile(saved.id, groupId)) {
                    _state.update { s ->
                        s.copy(draft = s.draft?.let { d -> d.copy(removedGroupIds = d.removedGroupIds - groupId) })
                    }
                }
            }

            var refusal: String? = null
            for (file in draft.pending) {
                when (val result = uploadOne(saved.id, file)) {
                    FileResult.Stored, is FileResult.Refused -> {
                        if (result is FileResult.Refused) refusal = result.reason
                        _state.update { s ->
                            s.copy(draft = s.draft?.let { d -> d.copy(pending = d.pending.filterNot { it.id == file.id }) })
                        }
                    }
                    FileResult.Failed -> Unit
                }
            }

            val left = _state.value.draft
            val unfinished = (left?.pending?.size ?: 0) + (left?.removedGroupIds?.size ?: 0)
            if (unfinished == 0) {
                _state.update { it.copy(saving = false, draft = null, message = refusal) }
                open(saved.id)
                _state.update { it.copy(loadedOnce = false) }
                refresh()
                refreshSummary()
            } else {
                _state.update {
                    it.copy(
                        saving = false,
                        message = "$unfinished file(s) didn't upload. Tap Save to try again",
                    )
                }
            }
        }
    }

    private sealed interface FileResult {
        data object Stored : FileResult

        data object Failed : FileResult

        data class Refused(val reason: String) : FileResult
    }

    private suspend fun uploadOne(documentId: String, file: PendingFile): FileResult {
        val raw =
            withContext(Dispatchers.IO) {
                runCatching {
                        getApplication<Application>()
                            .contentResolver
                            .openInputStream(Uri.parse(file.uri))
                            ?.use { it.readBytes() }
                    }
                    .getOrNull()
            } ?: return FileResult.Failed

        val bytes: ByteArray
        val mime: String
        when (val decision = VaultUploadRules.decide(file.mimeType, raw.size.toLong())) {
            is VaultUploadRules.Decision.Refuse -> return FileResult.Refused(decision.reason)
            VaultUploadRules.Decision.Shrink -> {
                val shrunk =
                    withContext(Dispatchers.Default) { VaultImages.shrinkToFit(raw, VaultUploadRules.MAX_FILE_BYTES) }
                        ?: return FileResult.Refused("Couldn't make this photo small enough for the vault")
                bytes = shrunk.bytes
                mime = "image/jpeg"
            }
            VaultUploadRules.Decision.AsIs -> {
                bytes = raw
                mime = file.mimeType
            }
        }

        val isImage = mime.startsWith("image/")
        val size = if (isImage) VaultImages.dimensions(bytes) else null
        when (
            withRetry {
                repository.uploadFile(documentId, file.id, "original", mime, bytes, file.name, size?.first, size?.second)
            }
        ) {
            UploadOutcome.Stored -> Unit
            UploadOutcome.TooLarge -> return FileResult.Refused("This file is too large for the vault")
            UploadOutcome.Unsupported -> return FileResult.Refused("Only photos and PDFs can go in the vault")
            else -> return FileResult.Failed
        }

        // A missing preview costs a tile its thumbnail, not the file, so its
        // failure is not the save's failure.
        if (isImage) {
            val preview = withContext(Dispatchers.Default) { VaultImages.preview(bytes) }
            if (preview != null) {
                withRetry {
                    repository.uploadFile(
                        documentId,
                        file.id,
                        "preview",
                        "image/jpeg",
                        preview.bytes,
                        null,
                        preview.width,
                        preview.height,
                    )
                }
            }
        }
        return FileResult.Stored
    }

    /**
     * Honours Telegram's own wait. A ten-page scan is twenty messages into one
     * channel, which is well past Telegram's per-chat pace. Guessing a delay
     * instead of using the one given is how a single 429 turns into a run of
     * them.
     */
    private suspend fun withRetry(call: suspend () -> UploadOutcome): UploadOutcome {
        repeat(MAX_UPLOAD_ATTEMPTS - 1) {
            val outcome = call()
            if (outcome !is UploadOutcome.RateLimited) return outcome
            delay(outcome.retryAfterSeconds.coerceIn(1, 60) * 1000)
        }
        return call()
    }

    private companion object {
        const val PREVIEW_CACHE_ENTRIES = 48
        const val MAX_UPLOAD_ATTEMPTS = 4

        /** A year ahead, so the Atria row can name a passport due in March. */
        const val SUMMARY_WINDOW_DAYS = 365
    }
}
