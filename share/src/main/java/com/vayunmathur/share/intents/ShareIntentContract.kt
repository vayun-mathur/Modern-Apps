package com.vayunmathur.share.intents

import android.content.Intent
import android.net.Uri
import android.os.Build
import com.vayunmathur.library.log.Log

private const val TAG = "ShareIntentContract"

/**
 * Validated contract for exported `ACTION_SEND` / `ACTION_SEND_MULTIPLE` share intents
 * delivered to [com.vayunmathur.share.ui.SharePopupActivity].
 *
 * Rejects disallowed URI schemes, enforces count and text-length bounds, and strips
 * non-`Uri` elements from erased-generic pre-API-33 extras so downstream code only
 * consumes validated values.
 */
object ShareIntentContract {
    /** Maximum number of URIs accepted from a single `ACTION_SEND_MULTIPLE` intent. */
    const val MAX_SHARED_URIS = 200

    /** Maximum character count accepted from `Intent.EXTRA_TEXT` before rejection. */
    const val MAX_SHARED_TEXT_CHARS = 1_000_000

    private val ALLOWED_SCHEMES = setOf("content", "file")

    /** Validated payload extracted from an incoming share intent. */
    sealed interface Payload {
        /** One or more validated content/file URIs to stage and send. */
        data class Files(
            val uris: List<Uri>,
        ) : Payload

        /** Bounded plain text to stage as a `.txt` file and send. */
        data class Text(
            val text: String,
        ) : Payload
    }

    /** Parse and validate [intent], returning null when the action or payload is unusable. */
    fun parse(intent: Intent?): Payload? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> parseSingle(intent)
            Intent.ACTION_SEND_MULTIPLE -> parseMultiple(intent)
            else -> null
        }
    }

    /** True when [uri] uses an allowed local scheme (`content` or `file`). */
    fun isAllowedUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme !in ALLOWED_SCHEMES) return false
        return if (scheme == "file") {
            !uri.path.isNullOrBlank()
        } else {
            !uri.authority.isNullOrBlank()
        }
    }

    private fun parseSingle(intent: Intent): Payload? {
        val uri =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
            }
        if (uri != null) {
            return if (isAllowedUri(uri)) {
                Payload.Files(listOf(uri))
            } else {
                Log.status(TAG, "rejected disallowed share URI scheme: ${uri.scheme}")
                null
            }
        }
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() } ?: return null
        if (text.length > MAX_SHARED_TEXT_CHARS) {
            Log.status(TAG, "rejected oversized EXTRA_TEXT (${text.length} chars > $MAX_SHARED_TEXT_CHARS)")
            return null
        }
        return Payload.Text(text)
    }

    private fun parseMultiple(intent: Intent): Payload? {
        val rawUris =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                // The deprecated overload is erased-generic: any app can send an
                // ArrayList<String> in this extra, and the first element use would
                // throw ClassCastException. Keep only real Uris.
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                    ?.filterIsInstance<Uri>()
            }
        if (rawUris.isNullOrEmpty()) return null
        val allowed = rawUris.filter(::isAllowedUri)
        if (allowed.size < rawUris.size) {
            Log.status(TAG, "dropped ${rawUris.size - allowed.size} disallowed share URI(s)")
        }
        if (allowed.isEmpty()) return null
        val bounded =
            if (allowed.size > MAX_SHARED_URIS) {
                Log.status(TAG, "truncated ACTION_SEND_MULTIPLE from ${allowed.size} to $MAX_SHARED_URIS URIs")
                allowed.take(MAX_SHARED_URIS)
            } else {
                allowed
            }
        return Payload.Files(bounded)
    }
}
