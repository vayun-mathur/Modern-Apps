package com.vayunmathur.wallet.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.IntentHelper
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract
import java.io.File
import java.io.IOException

/** Validated action parsed from an incoming launch/VIEW/SEND/open-on-phone intent. */
sealed interface LaunchIntentRequest {
    /** Nothing actionable in the intent (normal launcher start or rejected input). */
    data object None : LaunchIntentRequest

    /** Open the pass identified by its validated [passId] (from watch "Open on phone"). */
    data class OpenPass(
        val passId: String,
    ) : LaunchIntentRequest

    /** Import one or more validated external `.pkpass` URIs. */
    data class ImportUris(
        val uris: List<Uri>,
    ) : LaunchIntentRequest
}

/**
 * Validated IPC contract for [com.vayunmathur.wallet.MainActivity]'s exported intent surface.
 *
 * Filters incoming deep-link pass IDs and external VIEW/SEND URIs before the activity or
 * ViewModel consumes them: only `content://` (excluding this app's own FileProvider authority)
 * and `file://` URIs outside this app's private data directories (`filesDir`, `cacheDir`,
 * `noBackupFilesDir`, `codeCacheDir`, `databases`, `shared_prefs`) are accepted.
 */
object LaunchIntentContract {
    private const val TAG = "LaunchIntentContract"
    private const val MAX_PASS_ID_LENGTH = 256

    /** Authority of this app's [androidx.core.content.FileProvider]. */
    const val FILE_PROVIDER_AUTHORITY = "com.vayunmathur.wallet.fileprovider"

    /** Parses and validates [intent] into a [LaunchIntentRequest]. */
    fun parse(
        context: Context,
        intent: Intent?,
    ): LaunchIntentRequest {
        if (intent == null) return LaunchIntentRequest.None
        val rawPassId = intent.getStringExtra(OpenOnPhoneContract.EXTRA_ENTITY_ID)?.trim().orEmpty()
        if (rawPassId.isNotEmpty()) {
            return if (isValidPassId(rawPassId)) {
                LaunchIntentRequest.OpenPass(rawPassId)
            } else {
                safeLog("rejecting invalid open-on-phone passId")
                LaunchIntentRequest.None
            }
        }
        val candidates = IntentHelper.getUrisFromIntent(intent)
        val validUris = candidates.filter { isAllowedExternalUri(context, it) }
        return if (validUris.isNotEmpty()) {
            LaunchIntentRequest.ImportUris(validUris)
        } else {
            LaunchIntentRequest.None
        }
    }

    /** True when [passId] is non-blank, bounded, and free of ISO control characters. */
    fun isValidPassId(passId: String): Boolean =
        passId.isNotBlank() &&
            passId.length <= MAX_PASS_ID_LENGTH &&
            passId.none { it.isISOControl() }

    /**
     * True when [uri] is a permitted external pass source (`content://` outside this app's
     * FileProvider authority, or `file://` outside this app's private data directories).
     */
    fun isAllowedExternalUri(
        context: Context,
        uri: Uri,
    ): Boolean =
        when (uri.scheme?.lowercase()) {
            "content" -> isAllowedContentAuthority(uri.authority)
            "file" -> isAllowedFileUri(context, uri)
            else -> {
                safeLog("rejecting unsupported URI scheme: ${uri.scheme}")
                false
            }
        }

    internal fun isAllowedContentAuthority(authority: String?): Boolean {
        if (authority.isNullOrBlank()) return false
        if (authority == FILE_PROVIDER_AUTHORITY) {
            safeLog("rejecting internal FileProvider authority URI")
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
                safeLog("rejecting unresolvable file URI", e)
                return false
            }
        val protectedDirs = protectedInternalDirs(context)
        if (!isPathOutsideProtectedDirs(target, protectedDirs)) {
            safeLog("rejecting file URI inside private app storage")
            return false
        }
        return true
    }

    internal fun isPathOutsideProtectedDirs(
        candidate: File,
        protectedDirs: List<File>,
    ): Boolean = protectedDirs.none { dir -> isInsideDir(candidate, dir) }

    private fun protectedInternalDirs(context: Context): List<File> {
        val appContext = context.applicationContext
        val dataDir = appContext.filesDir.parentFile
        val rawDirs =
            buildList {
                add(appContext.filesDir)
                add(appContext.cacheDir)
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
                safeLog("failed resolving protected dir ${dir.name}", e)
                null
            }
        }
    }

    private fun safeLog(
        message: String,
        tr: Throwable? = null,
    ) {
        runCatching {
            if (tr == null) Log.status(TAG, message) else Log.status(TAG, message, tr)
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
