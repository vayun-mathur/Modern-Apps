package com.vayunmathur.translate.intents

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.BadParcelableException
import androidx.core.content.IntentCompat
import com.vayunmathur.library.log.Log

/**
 * Single validated contract for `MainActivity`'s exported launch intents:
 *
 * - `ACTION_PROCESS_TEXT`: reads `EXTRA_PROCESS_TEXT`, ignores recents replays,
 *   guards against malformed parcelables, strips NUL characters, and bounds
 *   length at [MAX_PROCESS_TEXT_CHARS] without splitting a UTF-16 surrogate pair.
 * - `ACTION_SEND` / `ACTION_VIEW` (images): ignores recents replays, guards
 *   against malformed parcelables, accepts only `content://` URIs, and requires
 *   an image MIME type (`"image/"` prefix) when declared.
 */
object LaunchIntentContract {
    private const val TAG = "LaunchIntentContract"

    /** Upper bound on text accepted from an external `ACTION_PROCESS_TEXT` intent. */
    const val MAX_PROCESS_TEXT_CHARS = 10_000

    /** Validated text from an `ACTION_PROCESS_TEXT` intent, or null if absent/invalid. */
    fun processText(intent: Intent?): String? {
        if (intent == null || isFromHistory(intent)) return null
        if (intent.action != Intent.ACTION_PROCESS_TEXT) return null
        val raw =
            try {
                intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            } catch (expected: BadParcelableException) {
                Log.status(TAG, "Ignoring malformed EXTRA_PROCESS_TEXT parcelable", expected)
                null
            } catch (expected: ClassCastException) {
                Log.status(TAG, "Ignoring non-text EXTRA_PROCESS_TEXT", expected)
                null
            } catch (expected: IllegalArgumentException) {
                Log.status(TAG, "Ignoring invalid EXTRA_PROCESS_TEXT", expected)
                null
            } ?: return null
        val sanitized = raw.replace("\u0000", "")
        if (sanitized.isBlank()) return null
        return truncateSafely(sanitized, MAX_PROCESS_TEXT_CHARS)
    }

    /** Validated `content://` image URI from an `ACTION_SEND` or `ACTION_VIEW` intent, or null. */
    fun imageUri(intent: Intent?): Uri? {
        if (intent == null || isFromHistory(intent)) return null
        val uri = extractImageUri(intent) ?: return null
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        val type = intent.type
        if (type != null && !type.startsWith("image/", ignoreCase = true)) return null
        return uri
    }

    private fun isFromHistory(intent: Intent): Boolean =
        intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0

    private fun extractImageUri(intent: Intent): Uri? =
        try {
            when (intent.action) {
                Intent.ACTION_SEND ->
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                Intent.ACTION_VIEW -> intent.data
                else -> null
            }
        } catch (expected: BadParcelableException) {
            Log.status(TAG, "Ignoring malformed image extra in ${intent.action}", expected)
            null
        } catch (expected: IllegalArgumentException) {
            Log.status(TAG, "Ignoring invalid image extra in ${intent.action}", expected)
            null
        }

    /** Truncates [text] to at most [maxChars] without leaving a dangling high surrogate. */
    internal fun truncateSafely(
        text: String,
        maxChars: Int,
    ): String {
        if (text.length <= maxChars) return text
        val end = if (maxChars > 0 && text[maxChars - 1].isHighSurrogate()) maxChars - 1 else maxChars
        return text.substring(0, end)
    }
}
