package com.vayunmathur.pdf.intents

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vayunmathur.library.log.Log
import com.vayunmathur.pdf.Route
import java.io.File
import java.io.IOException

/**
 * Validated IPC contract for [com.vayunmathur.pdf.MainActivity]'s exported intent surface.
 *
 * Only `ACTION_VIEW` intents carrying a permitted `content://` or `file://` URI are accepted.
 * App-private `file://` paths (this app's data, files, cache, databases, shared_prefs) and
 * virtual kernel paths (`/proc`, `/sys`, `/dev`) are rejected before any native open runs.
 */
object LaunchIntentContract {
    private const val TAG = "LaunchIntentContract"
    private const val APP_PACKAGE = "com.vayunmathur.pdf"
    private val BLOCKED_SYSTEM_PREFIXES = listOf("/proc", "/sys", "/dev")

    /**
     * Parses and validates [intent] into an allowed viewer [Uri], or `null` for plain
     * launcher starts and rejected inputs.
     */
    fun parse(
        context: Context?,
        intent: Intent?,
    ): Uri? {
        if (intent == null) return null
        if (intent.action != Intent.ACTION_VIEW) return null
        val uri = intent.data ?: return null
        return if (isAllowedUri(context, uri)) uri else null
    }

    /** Maps [intent] to a validated [Route.Viewer] or falls back to [Route.Home]. */
    fun routeFor(
        intent: Intent?,
        context: Context? = null,
    ): Route = parse(context, intent)?.let { Route.Viewer(it.toString()) } ?: Route.Home

    /** True when [intent] is an external VIEW intent carrying a URI that was rejected. */
    fun hasRejectedViewUri(
        context: Context?,
        intent: Intent?,
    ): Boolean = intent?.action == Intent.ACTION_VIEW && intent.data != null && parse(context, intent) == null

    /**
     * True when [uri] is a permitted external PDF source (`content://` outside this app's own
     * authorities, or `file://` outside app-private storage and restricted system paths).
     */
    fun isAllowedUri(
        context: Context?,
        uri: Uri,
    ): Boolean =
        when (uri.scheme?.lowercase()) {
            "content" -> isAllowedContentUri(context, uri)
            "file" -> isAllowedFileUri(context, uri)
            else -> {
                Log.status(TAG, "rejecting unsupported URI scheme: ${uri.scheme}")
                false
            }
        }

    private fun isAllowedContentUri(
        context: Context?,
        uri: Uri,
    ): Boolean {
        val authority = uri.authority
        if (authority.isNullOrBlank()) {
            Log.status(TAG, "rejecting content URI without authority")
            return false
        }
        val pkg = context?.packageName ?: APP_PACKAGE
        if (authority == pkg || authority.startsWith("$pkg.")) {
            Log.status(TAG, "rejecting app-owned content authority: $authority")
            return false
        }
        return true
    }

    private fun isAllowedFileUri(
        context: Context?,
        uri: Uri,
    ): Boolean {
        val path = uri.path
        if (path.isNullOrBlank() || path.contains('\u0000')) {
            Log.status(TAG, "rejecting invalid file URI path")
            return false
        }
        val target =
            try {
                File(path).canonicalFile
            } catch (e: IOException) {
                Log.status(TAG, "rejecting unresolvable file URI", e)
                return false
            }
        val canonicalPath = target.path
        if (isBlockedSystemPath(canonicalPath) || isBlockedAppPrivatePath(context, target, canonicalPath)) {
            Log.status(TAG, "rejecting file URI inside protected path")
            return false
        }
        return true
    }

    private fun isBlockedSystemPath(canonicalPath: String): Boolean =
        BLOCKED_SYSTEM_PREFIXES.any { prefix ->
            canonicalPath == prefix || canonicalPath.startsWith("$prefix/")
        }

    @SuppressLint("SdCardPath")
    private fun isBlockedAppPrivatePath(
        context: Context?,
        target: File,
        canonicalPath: String,
    ): Boolean {
        val pkg = context?.packageName ?: APP_PACKAGE
        if (
            canonicalPath == "/data/data/$pkg" ||
            canonicalPath.startsWith("/data/data/$pkg/") ||
            matchesMultiUserDataDir(canonicalPath, pkg)
        ) {
            return true
        }
        if (context == null) return false
        return protectedInternalDirs(context).any { dir -> isInsideDir(target, dir) }
    }

    @SuppressLint("SdCardPath")
    private fun matchesMultiUserDataDir(
        canonicalPath: String,
        pkg: String,
    ): Boolean {
        val prefix = "/data/user/"
        if (!canonicalPath.startsWith(prefix)) return false
        val rest = canonicalPath.removePrefix(prefix)
        val slash = rest.indexOf('/')
        if (slash <= 0) return false
        val userPart = rest.substring(0, slash)
        if (!userPart.all { it.isDigit() }) return false
        val afterUser = rest.substring(slash + 1)
        return afterUser == pkg || afterUser.startsWith("$pkg/")
    }

    private fun protectedInternalDirs(context: Context): List<File> {
        val appContext = context.applicationContext
        val dataDir = appContext.filesDir?.parentFile
        val rawDirs =
            buildList {
                dataDir?.let(::add)
                appContext.filesDir?.let(::add)
                appContext.cacheDir?.let(::add)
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
