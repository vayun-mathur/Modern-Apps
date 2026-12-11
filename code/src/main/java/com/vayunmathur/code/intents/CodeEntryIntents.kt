package com.vayunmathur.code.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vayunmathur.library.log.Log
import java.io.File
import java.io.IOException

private const val TAG = "CodeEntryIntents"

/** Validated file-open request delivered to the exported `MainActivity`. */
data class ValidatedOpenFileRequest(
    val uri: Uri,
)

/**
 * Parses and validates `ACTION_VIEW` / `ACTION_EDIT` intents delivered to `MainActivity`.
 *
 * Accepts `content://` URIs (excluding this app's own authorities) and `file://` URIs that
 * resolve outside this app's private storage directories (including via symlinks), so external
 * callers cannot coerce the editor into opening or overwriting private preferences or caches.
 */
object OpenFileIntentContract {
    fun parse(
        context: Context,
        intent: Intent?,
    ): ValidatedOpenFileRequest? {
        if (intent == null) return null
        val action = intent.action
        if (action != Intent.ACTION_VIEW && action != Intent.ACTION_EDIT) return null
        val uri = intent.data ?: return null
        if (!isSafeExternalFileUri(context, uri)) {
            Log.error(TAG, "Rejected unsafe file-open URI with scheme=${uri.scheme}")
            return null
        }
        return ValidatedOpenFileRequest(uri)
    }
}

/**
 * Returns true when [uri] is a safe external `content://` or non-private `file://` URI.
 */
internal fun isSafeExternalFileUri(
    context: Context,
    uri: Uri,
): Boolean {
    val scheme = uri.scheme?.lowercase() ?: return false
    if (scheme == "content") {
        val authority = uri.authority?.lowercase().orEmpty()
        val pkg = context.packageName.lowercase()
        return authority != pkg && !authority.startsWith("$pkg.")
    }
    if (scheme != "file") return false
    val path = uri.path ?: return false
    if (path.isBlank() || '\u0000' in path) return false
    return !isAppPrivateFile(context, File(path))
}

internal fun isAppPrivateFile(
    context: Context,
    file: File,
): Boolean {
    val canonicalTarget =
        try {
            file.canonicalPath
        } catch (e: IOException) {
            Log.error(TAG, "Could not canonicalize file URI target", e)
            return true
        } catch (e: SecurityException) {
            Log.error(TAG, "Security check failed for file URI target", e)
            return true
        }
    val privateRoots =
        buildList {
            context.dataDir?.let(::add)
            context.filesDir?.let {
                add(it)
                it.parentFile?.let(::add)
            }
            context.cacheDir?.let {
                add(it)
                it.parentFile?.let(::add)
            }
            context.noBackupFilesDir?.let(::add)
            context.codeCacheDir?.let(::add)
        }
    return privateRoots.any { root ->
        val rootCanon = runCatching { root.canonicalPath }.getOrDefault(root.absolutePath)
        isPathWithin(rootCanon, canonicalTarget) || isPathWithin(root.absolutePath, canonicalTarget)
    }
}

private fun isPathWithin(
    rootPath: String,
    targetPath: String,
): Boolean {
    val normalizedRoot = rootPath.trimEnd(File.separatorChar)
    if (normalizedRoot.isEmpty()) return false
    return targetPath == normalizedRoot || targetPath.startsWith(normalizedRoot + File.separatorChar)
}
