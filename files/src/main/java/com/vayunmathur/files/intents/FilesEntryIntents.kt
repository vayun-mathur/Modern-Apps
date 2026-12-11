package com.vayunmathur.files.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import com.vayunmathur.files.platform.isPathWithin
import com.vayunmathur.files.platform.sanitizedFileName
import com.vayunmathur.library.log.Log
import java.io.File
import java.io.IOException

private const val TAG_INTENTS = "FilesIntents"
private const val DEFAULT_UNTITLED_NAME = "untitled"
private const val MAX_MIME_FILTERS = 64
private const val MAX_MIME_LENGTH = 128

/** Validated launch mode for `DocumentPickerActivity`. */
enum class PickerMode { OPEN, GET_CONTENT, TREE, CREATE }

/** Validated contract for `DocumentPickerActivity` intents. */
data class ValidatedPickerRequest(
    val mode: PickerMode,
    val allowMultiple: Boolean,
    val mimeFilters: List<String>,
    val initialName: String,
)

/** Validated contract for `TextEditorActivity` intents. */
data class ValidatedTextEditorRequest(
    val uri: Uri,
)

/**
 * Parses and validates intents delivered to the exported `TextEditorActivity`.
 *
 * Only `content://` and external `file://` URIs are accepted; any `file://` URI that
 * resolves inside this app's private storage directories (including via symlinks) is
 * refused so an external caller cannot read or overwrite private preferences or caches.
 */
object TextEditorIntentContract {
    fun parse(
        context: Context,
        intent: Intent?,
    ): ValidatedTextEditorRequest? {
        if (intent == null) return null
        val action = intent.action
        val validAction = action == null || action == Intent.ACTION_VIEW || action == Intent.ACTION_EDIT
        if (!validAction) {
            Log.status(TAG_INTENTS, "Rejected TextEditor intent with unsupported action: $action")
            return null
        }
        val uri = intent.data ?: return null
        if (!isSafeDocumentUri(context, uri)) {
            Log.status(TAG_INTENTS, "Rejected unsafe TextEditor URI scheme=${uri.scheme}")
            return null
        }
        return ValidatedTextEditorRequest(uri)
    }
}

/**
 * Parses and validates `ACTION_SEND` / `ACTION_SEND_MULTIPLE` intents delivered to `MainActivity`.
 *
 * Filters out unsupported URI schemes and any `file://` URI pointing inside app-private storage.
 */
object ShareIntoFilesIntentContract {
    fun parse(
        context: Context,
        intent: Intent?,
    ): List<Uri> {
        intent?.takeIf { it.type != null } ?: return emptyList()
        val raw =
            when (intent.action) {
                Intent.ACTION_SEND ->
                    listOfNotNull(
                        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java),
                    )
                Intent.ACTION_SEND_MULTIPLE ->
                    IntentCompat
                        .getParcelableArrayListExtra(
                            intent,
                            Intent.EXTRA_STREAM,
                            Uri::class.java,
                        ).orEmpty()
                else -> return emptyList()
            }
        return raw.filter { uri ->
            val safe = isSafeDocumentUri(context, uri)
            if (!safe) {
                Log.status(TAG_INTENTS, "Dropped unsafe shared URI scheme=${uri.scheme}")
            }
            safe
        }
    }
}

/**
 * Parses and validates SAF picker intents delivered to the exported `DocumentPickerActivity`.
 */
object DocumentPickerIntentContract {
    fun parse(intent: Intent?): ValidatedPickerRequest? {
        val mode =
            when (intent?.action) {
                Intent.ACTION_OPEN_DOCUMENT -> PickerMode.OPEN
                Intent.ACTION_GET_CONTENT -> PickerMode.GET_CONTENT
                Intent.ACTION_OPEN_DOCUMENT_TREE -> PickerMode.TREE
                Intent.ACTION_CREATE_DOCUMENT -> PickerMode.CREATE
                else -> return null
            }
        val allowMultiple =
            (mode == PickerMode.OPEN || mode == PickerMode.GET_CONTENT) &&
                intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
        // EXTRA_MIME_TYPES wins over the bare type when present, matching SAF semantics.
        val rawMimes =
            intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList()
                ?: intent.type?.let { listOf(it) }
                ?: emptyList()
        val mimeFilters =
            rawMimes
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && it.length <= MAX_MIME_LENGTH && '\u0000' !in it }
                .take(MAX_MIME_FILTERS)
                .toList()
        val initialName =
            sanitizedFileName(intent.getStringExtra(Intent.EXTRA_TITLE))
                ?: DEFAULT_UNTITLED_NAME
        return ValidatedPickerRequest(
            mode = mode,
            allowMultiple = allowMultiple,
            mimeFilters = mimeFilters,
            initialName = initialName,
        )
    }
}

/**
 * True when [uri] uses `content://` or a `file://` path outside this app's private storage.
 */
internal fun isSafeDocumentUri(
    context: Context,
    uri: Uri,
): Boolean {
    val scheme = uri.scheme?.lowercase() ?: return false
    if (scheme == "content") return true
    if (scheme != "file") return false
    val path = uri.path ?: return false
    if (path.isBlank() || '\u0000' in path) return false
    return !isAppPrivateFile(context, File(path))
}

/**
 * True when [uri] is a `file://` URI pointing inside this app's private data directories.
 */
internal fun isAppPrivateFileUri(
    context: Context,
    uri: Uri,
): Boolean {
    if (!uri.scheme.equals("file", ignoreCase = true)) return false
    val path = uri.path ?: return true
    if (path.isBlank() || '\u0000' in path) return true
    return isAppPrivateFile(context, File(path))
}

private fun isAppPrivateFile(
    context: Context,
    file: File,
): Boolean {
    val canonicalTarget =
        try {
            file.canonicalPath
        } catch (e: IOException) {
            Log.status(TAG_INTENTS, "Could not canonicalize file URI target", e)
            return true
        } catch (e: SecurityException) {
            Log.status(TAG_INTENTS, "Security check failed for file URI target", e)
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
