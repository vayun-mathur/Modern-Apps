package com.vayunmathur.speech.intents

import android.speech.tts.SynthesisRequest
import com.vayunmathur.speech.domain.SupertonicLanguage
import com.vayunmathur.speech.domain.SupertonicVoices

/** Validated synthesis input produced by [TtsIntentContract.parse]. */
sealed interface TtsSynthesisInput {
    /** Validated text, language, and style ready for synthesis. */
    data class Valid(
        val text: String,
        val language: SupertonicLanguage,
        val voice: String,
    ) : TtsSynthesisInput

    /** Request rejected due to unsupported locale/voice or out-of-bounds IPC payload. */
    data object Invalid : TtsSynthesisInput
}

/**
 * Validated IPC contract for [com.vayunmathur.speech.service.SupertonicTtsService].
 *
 * Enforces text length and locale-field bounds on exported `TextToSpeechService` requests and
 * validates language and voice style independently so an unsupported field cannot silently fall
 * back to another field or to the previously loaded selection.
 */
object TtsIntentContract {
    /**
     * Upper bound on input characters per synthesis request, matching Android's
     * [android.speech.tts.TextToSpeech.getMaxSpeechInputLength].
     */
    const val MAX_TEXT_LENGTH = 4_000

    /** Upper bound on individual locale/voice IPC metadata fields. */
    const val MAX_LOCALE_FIELD_LENGTH = 64

    /** Whether [voiceName] is within length bounds and names a bundled language and voice style. */
    fun isValidVoiceName(voiceName: String?): Boolean {
        if (voiceName == null || voiceName.length > MAX_LOCALE_FIELD_LENGTH) return false
        if (SupertonicVoices.resolve(voiceName = voiceName) == null) return false
        if (SupertonicVoices.namesAStyle(voiceName) && SupertonicVoices.styleIn(voiceName) == null) {
            return false
        }
        return true
    }

    /**
     * Validate a [SynthesisRequest] against the bundled catalog and payload limits.
     *
     * Fields left null/empty inherit [fallbackLanguage] and [fallbackVoice]. Any named field
     * that is unsupported or exceeds bounds yields [TtsSynthesisInput.Invalid].
     */
    fun parse(
        request: SynthesisRequest,
        fallbackLanguage: SupertonicLanguage,
        fallbackVoice: String,
    ): TtsSynthesisInput {
        val text = request.charSequenceText?.toString().orEmpty()
        if (text.length > MAX_TEXT_LENGTH) return TtsSynthesisInput.Invalid

        val lang = request.language
        val country = request.country
        val variant = request.variant
        val voiceName = request.voiceName
        if (!fieldsWithinBounds(lang, country, variant, voiceName)) {
            return TtsSynthesisInput.Invalid
        }
        if (hasUnsupportedSelection(lang, country, variant, voiceName)) {
            return TtsSynthesisInput.Invalid
        }

        val resolvedLanguage =
            SupertonicVoices.resolve(
                lang = lang,
                country = country,
                variant = variant,
                voiceName = voiceName,
            )
        val resolvedStyle = SupertonicVoices.styleIn(voiceName)
        return TtsSynthesisInput.Valid(
            text = text,
            language = resolvedLanguage ?: fallbackLanguage,
            voice = resolvedStyle ?: fallbackVoice,
        )
    }

    private fun fieldsWithinBounds(
        lang: String?,
        country: String?,
        variant: String?,
        voiceName: String?,
    ): Boolean =
        (lang == null || lang.length <= MAX_LOCALE_FIELD_LENGTH) &&
            (country == null || country.length <= MAX_LOCALE_FIELD_LENGTH) &&
            (variant == null || variant.length <= MAX_LOCALE_FIELD_LENGTH) &&
            (voiceName == null || voiceName.length <= MAX_LOCALE_FIELD_LENGTH)

    private fun hasUnsupportedSelection(
        lang: String?,
        country: String?,
        variant: String?,
        voiceName: String?,
    ): Boolean {
        val unsupportedLanguage =
            !lang.isNullOrEmpty() &&
                SupertonicVoices.resolve(lang = lang, country = country, variant = variant) == null
        val unsupportedVoice =
            !voiceName.isNullOrEmpty() &&
                SupertonicVoices.resolve(voiceName = voiceName) == null
        val unsupportedStyle =
            SupertonicVoices.namesAStyle(voiceName) &&
                SupertonicVoices.styleIn(voiceName) == null
        return unsupportedLanguage || unsupportedVoice || unsupportedStyle
    }
}
