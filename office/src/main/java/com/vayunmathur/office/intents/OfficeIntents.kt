package com.vayunmathur.office.intents

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import java.io.File

/**
 * Validated incoming-intent contract for [com.vayunmathur.office.MainActivity].
 *
 * Every exported intent entry point (`ACTION_VIEW` for `office://join` or documents,
 * `ACTION_SEND` for shared documents) is parsed and validated here before the
 * activity or ViewModel touches any URI or identifier.
 */
object OfficeIntents {
    private const val MAX_ID_LENGTH = 128
    private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9._-]+$")
    private val ALLOWED_DOC_SCHEMES = setOf("content", "file")

    /** Validated result of parsing an incoming launch or new-intent. */
    sealed interface Incoming {
        /** No actionable external payload (launcher start or rejected/malformed intent). */
        data object None : Incoming

        /** Validated `office://join/<docId>?owner=<ownerId>` collaboration request. */
        data class JoinLink(
            val docId: String,
            val ownerId: String,
        ) : Incoming

        /** Validated local (`file://` outside private app data) or `content://` document URI. */
        data class OpenDocument(
            val uri: Uri,
        ) : Incoming
    }

    /** Parses and validates [intent] against [context]'s private storage boundary. */
    fun parse(
        context: Context,
        intent: Intent?,
    ): Incoming {
        if (intent == null) return Incoming.None
        parseJoinLink(intent)?.let { return it }
        val docUri = extractDocumentUri(intent) ?: return Incoming.None
        return if (isAllowedDocumentUri(context, docUri)) {
            Incoming.OpenDocument(docUri)
        } else {
            Incoming.None
        }
    }

    internal fun parseJoinLink(intent: Intent?): Incoming.JoinLink? {
        val data = intent?.data ?: return null
        if (data.scheme != "office" || data.host != "join") return null
        val docId = data.lastPathSegment?.takeIf { isValidIdentifier(it) } ?: return null
        val ownerId = data.getQueryParameter("owner")?.takeIf { isValidIdentifier(it) } ?: return null
        return Incoming.JoinLink(docId, ownerId)
    }

    private fun isValidIdentifier(value: String): Boolean =
        value.isNotEmpty() &&
            value.length <= MAX_ID_LENGTH &&
            value != "." &&
            value != ".." &&
            SAFE_ID_REGEX.matches(value)

    private fun extractDocumentUri(intent: Intent): Uri? =
        when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data
            else -> null
        }

    internal fun isAllowedDocumentUri(
        context: Context,
        uri: Uri,
    ): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme !in ALLOWED_DOC_SCHEMES) return false
        if (scheme == "content") return true
        val rawPath = uri.path?.takeIf { it.isNotBlank() } ?: return false
        return isSafeExternalFilePath(context, rawPath)
    }

    /**
     * Rejects `file://` URIs that resolve inside the app's private data directory
     * (e.g. `shared_prefs/`, `files/datastore/`, `databases/`), except the app's
     * own `files/documents/` folder, preventing external apps from exfiltrating
     * private preferences or sync keys via `ACTION_VIEW`/`ACTION_SEND`.
     */
    private fun isSafeExternalFilePath(
        context: Context,
        rawPath: String,
    ): Boolean {
        val target = runCatching { File(rawPath).canonicalPath }.getOrNull() ?: return false
        val filesDir = runCatching { context.filesDir.canonicalFile }.getOrNull()
        val docsDir = filesDir?.let { runCatching { File(it, "documents").canonicalPath }.getOrNull() }
        if (docsDir != null && (target == docsDir || target.startsWith("$docsDir/"))) return true

        val privateRoots =
            buildList {
                filesDir?.parentFile?.canonicalPath?.let { add(it) }
                context.applicationInfo?.dataDir?.let { d ->
                    runCatching { File(d).canonicalPath }.getOrNull()?.let { add(it) }
                }
            }
        return privateRoots.none { root -> target == root || target.startsWith("$root/") }
    }
}
