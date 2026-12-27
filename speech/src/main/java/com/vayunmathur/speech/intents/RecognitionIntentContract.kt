package com.vayunmathur.speech.intents

import android.content.Intent
import android.media.AudioFormat
import android.os.BadParcelableException
import android.os.Build
import android.os.ParcelFileDescriptor
import android.speech.RecognizerIntent
import com.vayunmathur.library.log.Log
import java.io.IOException
import java.util.Locale

/** Validated external PCM audio source passed via `RecognizerIntent.EXTRA_AUDIO_SOURCE`. */
data class AudioSourceConfig(
    val descriptor: ParcelFileDescriptor,
    val sampleRate: Int,
    val channelCount: Int,
    val encoding: Int,
)

/** Validated recognition parameters extracted from an exported [RecognizerIntent]. */
data class RecognitionRequest(
    /** Normalized Whisper ISO-639-1 language code, or null for automatic detection. */
    val language: String?,
    /** Validated external PCM stream (`EXTRA_AUDIO_SOURCE`), or null for live microphone capture. */
    val audioSource: AudioSourceConfig? = null,
    /** True when `EXTRA_SEGMENTED_SESSION` requests segmented delivery driven by `EXTRA_AUDIO_SOURCE`. */
    val segmentedSession: Boolean = false,
    /** True when `EXTRA_AUDIO_SOURCE` was supplied but malformed or configured with unsupported PCM format extras. */
    val invalidAudioSource: Boolean = false,
)

/**
 * Validated IPC contract for [com.vayunmathur.speech.service.WhisperRecognitionService].
 *
 * Isolates untrusted `Intent` extra extraction (including malformed Parcelables), normalizes
 * BCP-47 language tags to a bounded, ASCII-only Whisper language code, and validates optional
 * `EXTRA_AUDIO_SOURCE` PCM descriptor/format extras.
 */
object RecognitionIntentContract {
    private const val TAG = "RecognitionIntent"

    /** RFC 5646 / BCP-47 language tags are well under 35 characters. */
    const val MAX_LANGUAGE_TAG_LENGTH = 35
    private const val MIN_PRIMARY_SUBTAG_LEN = 2
    private const val MAX_PRIMARY_SUBTAG_LEN = 3

    /** Matches `RecognizerIntent.EXTRA_AUDIO_SOURCE` (API 33+ constant, safe on API 31+). */
    const val EXTRA_AUDIO_SOURCE = "android.speech.extra.AUDIO_SOURCE"

    /** Matches `RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT`. */
    const val EXTRA_AUDIO_SOURCE_CHANNEL_COUNT = "android.speech.extra.AUDIO_SOURCE_CHANNEL_COUNT"

    /** Matches `RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING`. */
    const val EXTRA_AUDIO_SOURCE_ENCODING = "android.speech.extra.AUDIO_SOURCE_ENCODING"

    /** Matches `RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE`. */
    const val EXTRA_AUDIO_SOURCE_SAMPLING_RATE = "android.speech.extra.AUDIO_SOURCE_SAMPLING_RATE"

    /** Matches `RecognizerIntent.EXTRA_SEGMENTED_SESSION`. */
    const val EXTRA_SEGMENTED_SESSION = "android.speech.extra.SEGMENTED_SESSION"

    const val DEFAULT_SAMPLE_RATE = 16_000
    const val MIN_SAMPLE_RATE = 8_000
    const val MAX_SAMPLE_RATE = 96_000
    const val DEFAULT_CHANNEL_COUNT = 1
    const val MIN_CHANNEL_COUNT = 1
    const val MAX_CHANNEL_COUNT = 8
    const val DEFAULT_ENCODING = AudioFormat.ENCODING_PCM_16BIT

    private val SUPPORTED_ENCODINGS =
        setOf(
            AudioFormat.ENCODING_PCM_16BIT,
            AudioFormat.ENCODING_PCM_8BIT,
            AudioFormat.ENCODING_PCM_FLOAT,
        )

    /** Parse and validate an incoming recognition [intent]. Never throws on malformed extras. */
    fun parse(intent: Intent?): RecognitionRequest {
        val language = normalizeLanguage(extractStringExtra(intent, RecognizerIntent.EXTRA_LANGUAGE))
        if (intent == null || !hasExtraSafely(intent, EXTRA_AUDIO_SOURCE)) {
            return RecognitionRequest(language = language)
        }
        val descriptor = extractAudioSourceDescriptor(intent)
        val sampleRate = extractIntExtra(intent, EXTRA_AUDIO_SOURCE_SAMPLING_RATE, DEFAULT_SAMPLE_RATE)
        val channelCount = extractIntExtra(intent, EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, DEFAULT_CHANNEL_COUNT)
        val encoding = extractIntExtra(intent, EXTRA_AUDIO_SOURCE_ENCODING, DEFAULT_ENCODING)
        val validFormat =
            descriptor != null &&
                sampleRate in MIN_SAMPLE_RATE..MAX_SAMPLE_RATE &&
                channelCount in MIN_CHANNEL_COUNT..MAX_CHANNEL_COUNT &&
                encoding in SUPPORTED_ENCODINGS
        if (!validFormat) {
            closeQuietly(descriptor)
            return RecognitionRequest(language = language, invalidAudioSource = true)
        }
        val segmented = extractStringExtra(intent, EXTRA_SEGMENTED_SESSION) == EXTRA_AUDIO_SOURCE
        return RecognitionRequest(
            language = language,
            audioSource =
                AudioSourceConfig(
                    descriptor = descriptor,
                    sampleRate = sampleRate,
                    channelCount = channelCount,
                    encoding = encoding,
                ),
            segmentedSession = segmented,
        )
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

    private fun hasExtraSafely(
        intent: Intent,
        key: String,
    ): Boolean =
        try {
            intent.hasExtra(key)
        } catch (e: BadParcelableException) {
            Log.status(TAG, "malformed recognition intent extras", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "invalid recognition intent extras", e)
            false
        }

    private fun extractStringExtra(
        intent: Intent?,
        key: String,
    ): String? {
        if (intent == null) return null
        return try {
            intent.getStringExtra(key)
        } catch (e: BadParcelableException) {
            Log.status(TAG, "malformed recognition intent extras", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "invalid recognition intent extras", e)
            null
        } catch (e: ClassCastException) {
            Log.status(TAG, "unexpected type for $key", e)
            null
        }
    }

    private fun extractIntExtra(
        intent: Intent,
        key: String,
        defaultValue: Int,
    ): Int =
        try {
            intent.getIntExtra(key, defaultValue)
        } catch (e: BadParcelableException) {
            Log.status(TAG, "malformed recognition intent extras", e)
            -1
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "invalid recognition intent extras", e)
            -1
        } catch (e: ClassCastException) {
            Log.status(TAG, "unexpected type for $key", e)
            -1
        }

    private fun extractAudioSourceDescriptor(intent: Intent): ParcelFileDescriptor? =
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(EXTRA_AUDIO_SOURCE, ParcelFileDescriptor::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_AUDIO_SOURCE) as? ParcelFileDescriptor
            }
        } catch (e: BadParcelableException) {
            Log.status(TAG, "malformed EXTRA_AUDIO_SOURCE", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "invalid EXTRA_AUDIO_SOURCE", e)
            null
        } catch (e: ClassCastException) {
            Log.status(TAG, "unexpected type for EXTRA_AUDIO_SOURCE", e)
            null
        }

    private fun closeQuietly(descriptor: ParcelFileDescriptor?) {
        if (descriptor == null) return
        try {
            descriptor.close()
        } catch (e: IOException) {
            Log.debug(TAG, "failed closing rejected audio source descriptor", e)
        }
    }
}
