package com.vayunmathur.speech.intents

import android.content.Intent
import android.os.BadParcelableException
import android.speech.RecognizerIntent
import com.vayunmathur.library.log.Log
import java.util.Locale

/** Validated recognition parameters extracted from an exported [RecognizerIntent]. */
data class RecognitionRequest(
    /** Normalized Whisper ISO-639-1 language code, or null for automatic detection. */
    val language: String?,
)

/**
 * Validated IPC contract for [com.vayunmathur.speech.service.WhisperRecognitionService].
 *
 * Isolates untrusted `Intent` extra extraction (including malformed Parcelables) and normalizes
 * BCP-47 language tags to a bounded, ASCII-only Whisper language code.
 */
object RecognitionIntentContract {
    private const val TAG = "RecognitionIntent"

    /** RFC 5646 / BCP-47 language tags are well under 35 characters. */
    const val MAX_LANGUAGE_TAG_LENGTH = 35
    private const val MIN_PRIMARY_SUBTAG_LEN = 2
    private const val MAX_PRIMARY_SUBTAG_LEN = 3

    /** Parse and validate an incoming recognition [intent]. Never throws on malformed extras. */
    fun parse(intent: Intent?): RecognitionRequest {
        val raw = extractLanguageExtra(intent)
        return RecognitionRequest(language = normalizeLanguage(raw))
    }

    /** Normalize an untrusted language tag into a lowercase 2-3 letter code, or null to auto-detect. */
    fun normalizeLanguage(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > MAX_LANGUAGE_TAG_LENGTH) return null
        val primary =
            trimmed
                .replace('_', '-')
                .substringBefore('-')
                .lowercase(Locale.ROOT)
        if (primary == "auto") return null
        val validLength = primary.length in MIN_PRIMARY_SUBTAG_LEN..MAX_PRIMARY_SUBTAG_LEN
        if (!validLength || !primary.all { it in 'a'..'z' }) return null
        return primary
    }

    private fun extractLanguageExtra(intent: Intent?): String? {
        if (intent == null) return null
        return try {
            intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE)
        } catch (e: BadParcelableException) {
            Log.status(TAG, "malformed recognition intent extras", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "invalid recognition intent extras", e)
            null
        } catch (e: ClassCastException) {
            Log.status(TAG, "unexpected type for EXTRA_LANGUAGE", e)
            null
        }
    }
}
