package com.vayunmathur.music.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vayunmathur.library.log.Log
import java.io.File

/**
 * Validates external audio URIs entering exported components ([AudioPreviewActivity],
 * [com.vayunmathur.music.service.PlaybackService]).
 *
 * Only `content://` and `file://` URIs are accepted, and `file://` paths are canonicalized
 * before rejecting anything inside this app's private data directories or pseudo-filesystems
 * (`/proc`, `/dev`) so an external caller cannot probe app-private storage or symlinks into it.
 */
object AudioPreviewUriValidator {
    private const val TAG = "AudioPreviewUriValidator"
    private val ALLOWED_SCHEMES = setOf("content", "file")

    /** Validates an incoming [AudioPreviewActivity] intent and returns its safe [Uri], or null. */
    fun validate(
        context: Context,
        action: String?,
        uri: Uri?,
    ): Uri? {
        if (action != Intent.ACTION_VIEW) return null
        return uri?.takeIf { isSafeExternalMediaUri(context, it) }
    }

    /** Returns true when [uri] uses an allowed scheme and does not target app-private files. */
    fun isSafeExternalMediaUri(
        context: Context,
        uri: Uri?,
    ): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme !in ALLOWED_SCHEMES) return false
        return when (scheme) {
            "content" -> isSafeContentAuthority(uri.authority, context.packageName)
            "file" -> isSafeFileUri(context, uri)
            else -> false
        }
    }

    private fun isSafeContentAuthority(
        authority: String?,
        packageName: String,
    ): Boolean {
        if (authority.isNullOrBlank()) return false
        return authority != packageName && !authority.startsWith("$packageName.")
    }

    private fun isSafeFileUri(
        context: Context,
        uri: Uri,
    ): Boolean {
        val rawPath = uri.path?.takeIf { it.isNotBlank() } ?: return false
        val canonical =
            runCatching { File(rawPath).canonicalPath }
                .onFailure { Log.status(TAG, "Failed to canonicalize file URI path", it) }
                .getOrNull() ?: return false
        return isAllowedFilePath(canonical, context.packageName, privateRoots(context))
    }

    private fun privateRoots(context: Context): Set<String> {
        val candidates =
            listOfNotNull(
                context.dataDir,
                context.filesDir,
                context.filesDir?.parentFile,
                context.cacheDir,
                context.codeCacheDir,
                context.noBackupFilesDir,
            )
        return candidates.mapNotNull { dir ->
            runCatching { dir.canonicalPath }.getOrNull() ?: dir.absolutePath
        }.toSet()
    }

    /** Pure path check over an already-canonicalized path, split out for host unit tests. */
    internal fun isAllowedFilePath(
        canonicalPath: String,
        packageName: String,
        privateRoots: Collection<String>,
    ): Boolean {
        if (canonicalPath.isBlank()) return false
        if (canonicalPath == "/proc" || canonicalPath.startsWith("/proc/")) return false
        if (canonicalPath == "/dev" || canonicalPath.startsWith("/dev/")) return false
        val escapedPkg = Regex.escape(packageName)
        val androidDataPattern = Regex("^/data/(?:data|user/\\d+|user_de/\\d+)/$escapedPkg(?:/|$)")
        if (androidDataPattern.containsMatchIn(canonicalPath)) return false
        return privateRoots.none { root ->
            val cleanRoot = root.trimEnd('/')
            cleanRoot.isNotEmpty() &&
                (canonicalPath == cleanRoot || canonicalPath.startsWith("$cleanRoot/"))
        }
    }
}
