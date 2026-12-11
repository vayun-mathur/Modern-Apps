package com.vayunmathur.camera.data

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.vayunmathur.library.log.Log
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import com.vayunmathur.camera.platform.CameraViewModel

/** Where new captures are saved. */
sealed interface SaveTarget {
    /** Default: MediaStore `DCIM/Camera` via [MediaStoreSaver]. */
    data object MediaStoreDefault : SaveTarget

    /** User-chosen SAF tree; stills/video are created as documents inside it. */
    data class SafTree(val treeUri: Uri) : SaveTarget
}

/** DataStore keys for the save-location setting. */
private const val KEY_SAVE_MODE = "camera_save_mode"
private const val KEY_SAVE_TREE_URI = "camera_save_tree_uri"
private const val MODE_MEDIA_STORE = "media_store"
private const val MODE_SAF = "saf"

/**
 * Loads the persisted save target, revalidating the SAF grant: if the stored
 * tree URI lost its persisted read+write permission (revoked externally), falls
 * back to [SaveTarget.MediaStoreDefault] and clears the stale keys.
 */
internal fun CameraViewModel.loadSaveTarget() {
    if (ds.getString(KEY_SAVE_MODE) != MODE_SAF) {
        saveTargetMutable.value = SaveTarget.MediaStoreDefault
        return
    }
    val uriString = ds.getString(KEY_SAVE_TREE_URI)
    val uri = uriString?.takeIf { it.isNotBlank() }
        ?.let { runCatching { SafDocuments.asTreeUri(it.toUri()) }.getOrNull() }
    if (uri != null && SafDocuments.hasPersistedPermission(app.contentResolver, uri)) {
        saveTargetMutable.value = SaveTarget.SafTree(uri)
    } else {
        Log.status("CameraViewModel", "SAF save folder grant missing; falling back to DCIM/Camera")
        saveTargetMutable.value = SaveTarget.MediaStoreDefault
        viewModelScope.launch {
            ds.setString(KEY_SAVE_MODE, MODE_MEDIA_STORE)
            ds.setString(KEY_SAVE_TREE_URI, "")
        }
    }
}

/** Persists a newly picked SAF tree (permission must already be taken by the caller). */
fun CameraViewModel.setSaveTreeUri(uri: Uri) {
    // Some pickers hand back the tree root's document URI instead of a
    // tree URI; persist the tree form so every later lookup (tree
    // document id, relative path, permission match) sees one shape.
    val treeUri = SafDocuments.asTreeUri(uri)
    saveTargetMutable.value = SaveTarget.SafTree(treeUri)
    viewModelScope.launch {
        ds.setString(KEY_SAVE_TREE_URI, treeUri.toString())
        ds.setString(KEY_SAVE_MODE, MODE_SAF)
    }
}

/** Clears the SAF folder and returns to the MediaStore default. */
fun CameraViewModel.clearSaveTreeUri() {
    saveTargetMutable.value = SaveTarget.MediaStoreDefault
    viewModelScope.launch {
        ds.setString(KEY_SAVE_MODE, MODE_MEDIA_STORE)
        ds.setString(KEY_SAVE_TREE_URI, "")
    }
}

/** DocumentFile-free SAF helpers built on DocumentsContract + ContentResolver. */
object SafDocuments {
    /**
     * The tree form of [uri]: a tree URI passes through, a document URI
     * for a folder (what some pickers return for a tree pick) is rebuilt
     * as the tree URI for the same document, anything else is unchanged.
     */
    fun asTreeUri(uri: Uri): Uri {
        val authority = uri.authority ?: return uri
        // A tree URI, a tree/document URI for the tree root, and a plain
        // document URI all name the same folder; canonicalize to the
        // plain tree form.
        val docId = treeDocumentId(uri) ?: return uri
        return DocumentsContract.buildTreeDocumentUri(authority, docId)
    }

    /**
     * The document URI for [treeUri]'s root. Document operations must
     * use this form: a bare tree URI matches no DocumentsProvider query
     * route (`tree/&#42;/document/&#42;` only) and `getDocumentId` rejects
     * it, so querying or creating with the tree URI itself always fails.
     */
    fun documentUri(treeUri: Uri): Uri {
        if (!runCatching { DocumentsContract.isTreeUri(treeUri) }.getOrDefault(false)) return treeUri
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return treeUri
        return DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
    }

    /** Tree-root document id of [uri] in tree or document form, else null. */
    fun treeDocumentId(uri: Uri): String? =
        if (runCatching { DocumentsContract.isTreeUri(uri) }.getOrDefault(false)) {
            runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        } else {
            runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        }

    fun hasPersistedPermission(resolver: android.content.ContentResolver, treeUri: Uri): Boolean {
        // Match on authority + document id, not Uri equality: a grant
        // persisted from the picker's document-form URI (or a URI that
        // differs only in encoding/user-id) is the same folder, and an
        // equality check silently dropped it and reset the setting.
        // Write is the permission capture needs; the folder name falls
        // back to the document-id leaf, so read is not required here.
        val wantedId = treeDocumentId(treeUri) ?: return false
        return resolver.persistedUriPermissions.any {
            it.isWritePermission && it.uri.authority == treeUri.authority &&
                treeDocumentId(it.uri) == wantedId
        }
    }

    /**
     * Takes the persistable grant for [uri]; [modeFlags] must be the
     * read/write modes the picker actually granted (asking for a mode
     * that was not granted throws and the folder is lost). Returns
     * whether a write grant was taken.
     */
    fun takePersistablePermission(
        resolver: android.content.ContentResolver,
        treeUri: Uri,
        modeFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
    ): Boolean {
        if (modeFlags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION == 0) return false
        return try {
            resolver.takePersistableUriPermission(treeUri, modeFlags)
            true
        } catch (e: SecurityException) {
            Log.status("SafDocuments", "takePersistableUriPermission failed for $treeUri", e)
            false
        }
    }

    /** Delay before retrying SAF createDocument after a frozen ExternalStorageProvider error. */
    const val FROZEN_PROVIDER_RETRY_DELAY_MS = 150L

    /** Result of one SAF document creation attempt with optional single frozen-provider retry. */
    data class CreateDocResult(
        val uri: Uri?,
        val retriedAfterFrozenError: Boolean,
        val failureReason: String? = null,
    )

    private data class CreateAttempt(
        val uri: Uri?,
        val retryable: Boolean,
        val reason: String? = null,
        val error: Throwable? = null,
    )

    fun createImageDoc(
        resolver: android.content.ContentResolver,
        treeUri: Uri,
        displayName: String,
    ): Uri? = createImageDoc(resolver, treeUri, displayName, "image/jpeg")

    fun createImageDoc(
        resolver: android.content.ContentResolver,
        treeUri: Uri,
        displayName: String,
        mimeType: String,
    ): Uri? = createImageDocWithRetry(resolver, treeUri, displayName, mimeType).uri

    fun createImageDocWithRetry(
        resolver: android.content.ContentResolver,
        treeUri: Uri,
        displayName: String,
        mimeType: String,
    ): CreateDocResult = createDocumentWithRetry(displayName = displayName) {
        DocumentsContract.createDocument(resolver, documentUri(treeUri), mimeType, displayName)
    }

    fun createVideoDoc(
        resolver: android.content.ContentResolver,
        treeUri: Uri,
        displayName: String,
    ): Uri? = createDocumentWithRetry(displayName = displayName) {
        DocumentsContract.createDocument(resolver, documentUri(treeUri), "video/mp4", displayName)
    }.uri

    /**
     * Runs [createOnce] and retries ONCE after [retryDelayMs] when Android 14+'s
     * frozen `ExternalStorageProvider` rejects the first Binder call (`BR_FROZEN_REPLY` /
     * `DeadObjectException` / `NullPointerException` / null URI). The first transaction
     * wakes the provider out of the app freezer so the retry succeeds cleanly.
     */
    internal fun createDocumentWithRetry(
        displayName: String,
        retryDelayMs: Long = FROZEN_PROVIDER_RETRY_DELAY_MS,
        sleepFn: (Long) -> Unit = { Thread.sleep(it) },
        createOnce: () -> Uri?,
    ): CreateDocResult {
        val first = runCreateAttempt(createOnce)
        if (first.uri != null) {
            return CreateDocResult(uri = first.uri, retriedAfterFrozenError = false)
        }
        if (!first.retryable) {
            Log.status(
                "SafDocuments",
                "createDocument failed (non-retryable: ${first.reason}) for $displayName",
                first.error,
            )
            return CreateDocResult(uri = null, retriedAfterFrozenError = false, failureReason = first.reason)
        }
        Log.status(
            "SafDocuments",
            "createDocument hit frozen/null provider (${first.reason}) for $displayName; " +
                "retrying once after ${retryDelayMs}ms",
            first.error,
        )
        try {
            sleepFn(retryDelayMs)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            Log.status("SafDocuments", "SAF retry sleep interrupted for $displayName", e)
            return CreateDocResult(uri = null, retriedAfterFrozenError = true, failureReason = "interrupted")
        }
        val second = runCreateAttempt(createOnce)
        if (second.uri != null) {
            Log.status("SafDocuments", "createDocument retry succeeded for $displayName after waking provider")
            return CreateDocResult(uri = second.uri, retriedAfterFrozenError = true)
        }
        Log.status(
            "SafDocuments",
            "createDocument retry failed (${second.reason}) for $displayName; falling back to MediaStore",
            second.error,
        )
        return CreateDocResult(uri = null, retriedAfterFrozenError = true, failureReason = second.reason)
    }

    /** True when [error] indicates a frozen or dead DocumentsProvider worth a single wake-up retry. */
    internal fun isFrozenProviderError(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (isFrozenOrDeadThrowable(current)) return true
            current = current.cause
        }
        return false
    }

    private fun isFrozenOrDeadThrowable(error: Throwable): Boolean {
        if (error is NullPointerException) return true
        if (error is android.os.DeadObjectException || error is android.os.RemoteException) return true
        val msg = error.message ?: return false
        return msg.contains("BR_FROZEN_REPLY", ignoreCase = true) ||
            msg.contains("frozen", ignoreCase = true) ||
            msg.contains("DeadObject", ignoreCase = true)
    }

    private fun runCreateAttempt(createOnce: () -> Uri?): CreateAttempt = try {
        val uri = createOnce()
        if (uri != null) {
            CreateAttempt(uri = uri, retryable = false)
        } else {
            CreateAttempt(uri = null, retryable = true, reason = "null_uri")
        }
    } catch (e: RuntimeException) {
        CreateAttempt(
            uri = null,
            retryable = isFrozenProviderError(e),
            reason = e.javaClass.simpleName,
            error = e,
        )
    } catch (e: java.io.FileNotFoundException) {
        CreateAttempt(
            uri = null,
            retryable = isFrozenProviderError(e),
            reason = e.javaClass.simpleName,
            error = e,
        )
    } catch (e: android.os.RemoteException) {
        CreateAttempt(
            uri = null,
            retryable = true,
            reason = e.javaClass.simpleName,
            error = e,
        )
    }

    /** Human-readable folder name for the settings row, e.g. "TestCam". */
    fun displayName(resolver: android.content.ContentResolver, treeUri: Uri): String? {
        val queried = try {
            resolver.query(documentUri(treeUri), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: RuntimeException) {
            Log.status("SafDocuments", "displayName query failed for $treeUri", e)
            null
        }
        // A provider that cannot be queried still leaves the folder
        // identifiable from its document id ("primary:Pictures/TestCam");
        // returning null made the settings row show the default instead.
        return queried?.takeIf { it.isNotBlank() } ?: leafName(treeUri)
    }

    /** Last path segment of [uri]'s document id, e.g. "TestCam". */
    fun leafName(treeUri: Uri): String? =
        treeDocumentId(treeUri)?.substringAfter(':', "")?.trim('/')?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() }

    /**
     * Best-effort absolute path when the tree lives on primary external storage
     * (e.g. `/storage/emulated/0/Pictures/TestCam`), for media-scan indexing.
     * Null for exotic providers (SD card via SAF, cloud) — callers skip the scan.
     */
    fun primaryPath(treeUri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return null
        // ExternalStorageProvider ids look like "primary:Pictures/TestCam".
        val (volume, path) = docId.split(":", limit = 2).let {
            if (it.size == 2) it[0] to it[1] else return null
        }
        if (volume != "primary") return null
        val clean = path.trim('/').replace(Regex("[^A-Za-z0-9 _./-]"), "_")
        if (clean.isEmpty() || clean.contains("..")) return null
        return Environment.getExternalStorageDirectory().absolutePath + "/" + clean
    }
}
