package com.vayunmathur.wallet.platform

import android.app.Application
import android.net.Uri
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.IdentityDocument
import com.vayunmathur.wallet.data.IdentityPhotoFiles
import com.vayunmathur.wallet.data.WalletPrefs
import com.vayunmathur.wallet.data.WalletRepository
import com.vayunmathur.wallet.domain.IdentityCategory
import com.vayunmathur.wallet.domain.IdentityCodec
import com.vayunmathur.wallet.domain.IdentityFields
import com.vayunmathur.wallet.domain.IdentityRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Editable draft values for saving a strictly typed [IdentityDocument]. */
data class IdentityDocumentDraft(
    val existingId: String? = null,
    val fields: IdentityFields,
    val frontPhotoFileName: String = "",
    val backPhotoFileName: String = "",
    val notes: String = "",
)

/** Persistence, lock-gate state, and app-private photo operations for Identity documents. */
class WalletIdentityOps internal constructor(
    private val app: Application,
    private val repository: WalletRepository,
    private val prefs: WalletPrefs,
    private val photoFiles: IdentityPhotoFiles,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
) {
    /** Live stream of all stored identity documents (never synced to Wear). */
    val documents: StateFlow<List<IdentityDocument>> =
        repository
            .observeIdentityDocuments()
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    /** User preference for locking the Identity tab with biometrics / device credential. */
    val lockEnabled: StateFlow<Boolean> =
        prefs.lockIdentityTab.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), true)

    private val _unlocked = MutableStateFlow(false)

    /** In-memory unlock flag for the current session; reset by [setUnlocked](false). */
    val unlocked: StateFlow<Boolean> = _unlocked.asStateFlow()

    private val _searchQuery = MutableStateFlow("")

    /** Active search query inside the unlocked Identity tab. */
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _activeCategory = MutableStateFlow(IdentityCategory.ALL)

    /** Active category chip inside the unlocked Identity tab. */
    val activeCategory: StateFlow<IdentityCategory> = _activeCategory.asStateFlow()

    private val pendingAamvaLicense = MutableStateFlow<IdentityFields.DriversLicense?>(null)

    fun documentFlow(id: String): Flow<IdentityDocument?> = repository.observeIdentityDocument(id)

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setCategory(category: IdentityCategory) {
        _activeCategory.value = category
    }

    fun clearFilters() {
        _searchQuery.value = ""
        _activeCategory.value = IdentityCategory.ALL
    }

    fun setLockEnabled(enabled: Boolean) {
        scope.launch {
            prefs.setLockIdentityTab(enabled)
            if (!enabled) _unlocked.value = true
        }
    }

    fun setUnlocked(unlocked: Boolean) {
        _unlocked.value = unlocked
    }

    fun setPendingAamvaLicense(fields: IdentityFields.DriversLicense) {
        pendingAamvaLicense.value = fields
    }

    fun consumePendingAamvaLicense(): IdentityFields.DriversLicense? {
        val current = pendingAamvaLicense.value
        pendingAamvaLicense.value = null
        return current
    }

    fun photoFile(fileName: String): File? = photoFiles.photoFile(fileName)

    /** Saves a new or updated [IdentityDocument] and cleans up any replaced private photo files. */
    fun saveDocument(
        draft: IdentityDocumentDraft,
        onSaved: (String) -> Unit,
    ) {
        scope.launch {
            val saved = persistDocument(draft)
            val msgRes = if (draft.existingId == null) R.string.identity_doc_added else R.string.identity_doc_updated
            AppMessages.show(app.getString(msgRes))
            onSaved(saved.id)
        }
    }

    /** Copies an image URI strictly into app-private `files/identity_photos/<uuid>.jpg`. */
    fun importPrivatePhoto(
        uri: Uri,
        onImported: (String?) -> Unit,
    ) {
        scope.launch {
            val fileName = withContext(ioDispatcher) { photoFiles.importPhoto(uri) }
            if (fileName == null) {
                AppMessages.show(app.getString(R.string.identity_photo_import_failed))
            }
            onImported(fileName)
        }
    }

    /** Deletes [document] from Room and removes its app-private front/back photo files. */
    fun deleteDocument(document: IdentityDocument) {
        scope.launch {
            runCatching {
                withContext(ioDispatcher) {
                    repository.deleteIdentityDocument(document.id)
                    photoFiles.deleteDocumentPhotos(document)
                }
            }.onSuccess {
                AppMessages.show(app.getString(R.string.identity_doc_deleted))
            }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.error(TAG, "failed deleting identity document ${document.id}", e)
                AppMessages.show(app.getString(R.string.identity_doc_delete_failed))
            }
        }
    }

    /** Toggles pinned state for an identity document. */
    fun togglePin(document: IdentityDocument) {
        scope.launch {
            val next = !document.isPinned
            withContext(ioDispatcher) {
                repository.setIdentityPinned(document.id, next, System.currentTimeMillis())
            }
            AppMessages.show(app.getString(if (next) R.string.pass_pinned else R.string.pass_unpinned))
        }
    }

    private suspend fun persistDocument(draft: IdentityDocumentDraft): IdentityDocument =
        withContext(ioDispatcher) {
            val now = System.currentTimeMillis()
            val existing = draft.existingId?.let { repository.getIdentityDocument(it) }
            val id = existing?.id ?: "id-${UUID.randomUUID()}"
            val entity =
                IdentityDocument(
                    id = id,
                    type = draft.fields.documentType.name,
                    title = IdentityRules.summaryTitle(draft.fields),
                    subtitle = IdentityRules.summarySubtitle(draft.fields),
                    fieldsJson = IdentityCodec.encode(draft.fields),
                    frontPhotoFileName = draft.frontPhotoFileName,
                    backPhotoFileName = draft.backPhotoFileName,
                    isPinned = existing?.isPinned ?: false,
                    notes = draft.notes.trim(),
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                )
            repository.upsertIdentityDocument(entity)
            if (existing != null) {
                if (existing.frontPhotoFileName.isNotBlank() &&
                    existing.frontPhotoFileName != draft.frontPhotoFileName
                ) {
                    photoFiles.deletePhoto(existing.frontPhotoFileName)
                }
                if (existing.backPhotoFileName.isNotBlank() &&
                    existing.backPhotoFileName != draft.backPhotoFileName
                ) {
                    photoFiles.deletePhoto(existing.backPhotoFileName)
                }
            }
            entity
        }

    private companion object {
        const val TAG = "WalletIdentityOps"
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
