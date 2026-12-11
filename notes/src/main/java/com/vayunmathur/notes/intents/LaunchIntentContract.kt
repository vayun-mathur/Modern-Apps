package com.vayunmathur.notes.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.IntentHelper
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import com.vayunmathur.notes.sync.RelayNoteProvider
import java.io.File
import java.io.IOException

/** Validated action parsed from an incoming launch/VIEW/EDIT/SEND/open-on-phone intent. */
sealed interface LaunchIntentRequest {
    /** Nothing actionable in the intent (normal launcher start or rejected input). */
    data object None : LaunchIntentRequest

    /** Open the note identified by its validated [syncId] (from watch "Open on phone"). */
    data class OpenBySyncId(
        val syncId: String,
    ) : LaunchIntentRequest

    /** Open one or more validated external file/content URIs in the standalone editor. */
    data class OpenExternal(
        val uris: List<Uri>,
    ) : LaunchIntentRequest
}

/**
 * Validated IPC contract for [com.vayunmathur.notes.MainActivity]'s exported intent surface.
 *
 * Filters incoming deep-link sync IDs and external VIEW/EDIT/SEND URIs before the activity
 * or ViewModel consumes them: only `content://` (excluding this app's private relay provider)
 * and `file://` URIs outside this app's sensitive private directories (`filesDir`, `databases`,
 * `shared_prefs`, `noBackupFilesDir`, `codeCacheDir`) are accepted.
 */
object LaunchIntentContract {
    private const val TAG = "LaunchIntentContract"
    private const val MAX_SYNC_ID_LENGTH = 128

    /** Parses and validates [intent] into a [LaunchIntentRequest]. */
    fun parse(
        context: Context,
        intent: Intent?,
    ): LaunchIntentRequest {
        if (intent == null) return LaunchIntentRequest.None
        val rawSyncId = intent.getStringExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID)?.trim().orEmpty()
        if (rawSyncId.isNotEmpty()) {
            return if (isValidSyncId(rawSyncId)) {
                LaunchIntentRequest.OpenBySyncId(rawSyncId)
            } else {
                Log.status(TAG, "rejecting invalid open-on-phone syncId")
                LaunchIntentRequest.None
            }
        }
        val candidates = IntentHelper.getUrisFromIntent(intent).ifEmpty { listOfNotNull(intent.data) }
        val validUris = candidates.filter { isAllowedExternalUri(context, it) }
        return if (validUris.isNotEmpty()) {
            LaunchIntentRequest.OpenExternal(validUris)
        } else {
            LaunchIntentRequest.None
        }
    }

    internal fun isValidSyncId(syncId: String): Boolean =
        syncId.isNotBlank() &&
            syncId.length <= MAX_SYNC_ID_LENGTH &&
            syncId.none { it.isISOControl() }

    /**
     * True when [uri] is a permitted external note source (`content://` outside this app's
     * relay authority, or `file://` outside this app's sensitive internal data directories).
     */
    fun isAllowedExternalUri(
        context: Context,
        uri: Uri,
    ): Boolean =
        when (uri.scheme?.lowercase()) {
            "content" -> isAllowedContentUri(uri)
            "file" -> isAllowedFileUri(context, uri)
            else -> {
                Log.status(TAG, "rejecting unsupported URI scheme: ${uri.scheme}")
                false
            }
        }

    private fun isAllowedContentUri(uri: Uri): Boolean {
        val authority = uri.authority
        if (authority.isNullOrBlank()) return false
        if (authority == RelayNoteProvider.AUTHORITY) {
            Log.status(TAG, "rejecting internal relay authority URI")
            return false
        }
        return true
    }

    private fun isAllowedFileUri(
        context: Context,
        uri: Uri,
    ): Boolean {
        val path = uri.path ?: return false
        val target =
            try {
                File(path).canonicalFile
            } catch (e: IOException) {
                Log.status(TAG, "rejecting unresolvable file URI", e)
                return false
            }
        val protectedDirs = protectedInternalDirs(context)
        if (protectedDirs.any { dir -> isInsideDir(target, dir) }) {
            Log.status(TAG, "rejecting file URI inside private app storage")
            return false
        }
        return true
    }

    private fun protectedInternalDirs(context: Context): List<File> {
        val appContext = context.applicationContext
        val dataDir = appContext.filesDir.parentFile
        val rawDirs =
            buildList {
                add(appContext.filesDir)
                appContext.noBackupFilesDir?.let(::add)
                appContext.codeCacheDir?.let(::add)
                if (dataDir != null) {
                    add(File(dataDir, "databases"))
                    add(File(dataDir, "shared_prefs"))
                }
            }
        return rawDirs.mapNotNull { dir ->
            try {
                dir.canonicalFile
            } catch (e: IOException) {
                Log.status(TAG, "failed resolving protected dir ${dir.name}", e)
                null
            }
        }
    }

    private fun isInsideDir(
        candidate: File,
        dir: File,
    ): Boolean {
        val dirPath = dir.path
        val candidatePath = candidate.path
        return candidatePath == dirPath || candidatePath.startsWith("$dirPath${File.separator}")
    }
}
