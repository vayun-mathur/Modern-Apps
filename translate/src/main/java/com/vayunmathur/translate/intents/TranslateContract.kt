package com.vayunmathur.translate.intents

import com.vayunmathur.library.intents.translate.TRANSLATE_ERROR_MODEL_NOT_DOWNLOADED
import com.vayunmathur.library.intents.translate.TRANSLATE_ERROR_UNAVAILABLE
import com.vayunmathur.library.intents.translate.TRANSLATE_MAX_INPUT_CHARS
import com.vayunmathur.library.intents.translate.TRANSLATE_MAX_OUTPUT_CHARS
import com.vayunmathur.library.intents.translate.TranslateQuery
import com.vayunmathur.library.intents.translate.TranslateResultData
import com.vayunmathur.translate.domain.Languages
import com.vayunmathur.translate.domain.TranslationEngine

/**
 * Validated form of a [TranslateQuery]: non-blank text truncated to
 * [TRANSLATE_MAX_INPUT_CHARS], and language codes that provably name entries
 * in [Languages] (the app's language set). [sourceLang] is null for
 * auto-detection; it is never the `auto` sentinel itself.
 */
data class ValidatedTranslateRequest(
    val text: String,
    val sourceLang: String?,
    val targetLang: String,
    val inputTruncated: Boolean,
)

/** Outcome of [validateTranslateQuery]: a validated request or an error string. */
sealed interface TranslateValidation {
    /** Request passed catalogue and text validation. */
    data class Valid(
        val request: ValidatedTranslateRequest,
    ) : TranslateValidation

    /** Request failed validation with a caller-facing [error] reason. */
    data class Invalid(
        val error: String,
    ) : TranslateValidation
}

/**
 * Provider-side validation for assistant translation requests. This is the
 * enforcement point — the OpenAssistant tool description is model-facing
 * text, not a guarantee — so every rule is checked here against [Languages]:
 *
 * - blank text is rejected;
 * - [TranslateQuery.targetLang] must be a catalogue code and may not be
 *   `auto` (auto is a source-only sentinel);
 * - [TranslateQuery.sourceLang] must be a catalogue code, `auto`, or absent;
 * - text longer than [TRANSLATE_MAX_INPUT_CHARS] is truncated and flagged,
 *   so the caller can tell the user the tail was not translated.
 *
 * Codes are the catalogue's BCP-47 codes (`en`, `zh-Hans`); flores codes
 * (`eng_Latn`) and unknown codes are rejected instead of silently falling
 * back to English the way the picker's lookup does.
 */
fun validateTranslateQuery(query: TranslateQuery): TranslateValidation {
    if (query.text.isBlank()) return TranslateValidation.Invalid("text must not be blank")
    val target = query.targetLang.trim()
    if (target == Languages.AUTO.code) {
        return TranslateValidation.Invalid("target language must not be auto")
    }
    if (Languages.ALL.none { it.code == target }) {
        return TranslateValidation.Invalid("unsupported target language: ${query.targetLang}")
    }
    val sourceRaw = query.sourceLang?.trim().orEmpty()
    val source: String? =
        when {
            sourceRaw.isEmpty() || sourceRaw == Languages.AUTO.code -> null
            Languages.ALL.any { it.code == sourceRaw } -> sourceRaw
            else -> return TranslateValidation.Invalid("unsupported source language: ${query.sourceLang}")
        }
    return TranslateValidation.Valid(
        ValidatedTranslateRequest(
            text = LaunchIntentContract.truncateSafely(query.text, TRANSLATE_MAX_INPUT_CHARS),
            sourceLang = source,
            targetLang = target,
            inputTruncated = query.text.length > TRANSLATE_MAX_INPUT_CHARS,
        ),
    )
}

/** Caps translated output at [TRANSLATE_MAX_OUTPUT_CHARS], reporting whether it cut. */
fun capTranslateOutput(translated: String): Pair<String, Boolean> =
    if (translated.length > TRANSLATE_MAX_OUTPUT_CHARS) {
        LaunchIntentContract.truncateSafely(translated, TRANSLATE_MAX_OUTPUT_CHARS) to true
    } else {
        translated to false
    }

/**
 * Runs a [TranslateQuery] against [engine] under the validated contract:
 * validation errors and a missing model come back as typed [TranslateResultData.error]
 * values, and a successful translation is output-capped. Never throws for
 * bad input and never fabricates a translation when the engine is unavailable.
 */
suspend fun translateForAssistant(
    engine: TranslationEngine,
    query: TranslateQuery,
): TranslateResultData {
    val request =
        when (val validation = validateTranslateQuery(query)) {
            is TranslateValidation.Invalid -> return TranslateResultData("", error = validation.error)
            is TranslateValidation.Valid -> validation.request
        }
    if (!engine.isAvailable()) {
        return TranslateResultData(
            "",
            inputTruncated = request.inputTruncated,
            error = TRANSLATE_ERROR_MODEL_NOT_DOWNLOADED,
        )
    }
    val detected = if (request.sourceLang == null) engine.detectLanguage(request.text) else null
    val translated =
        engine.translate(request.text, request.sourceLang, request.targetLang)
            ?: return TranslateResultData(
                "",
                detectedLang = detected,
                inputTruncated = request.inputTruncated,
                error = TRANSLATE_ERROR_UNAVAILABLE,
            )
    val (capped, outputTruncated) = capTranslateOutput(translated)
    return TranslateResultData(
        translatedText = capped,
        detectedLang = detected,
        inputTruncated = request.inputTruncated,
        outputTruncated = outputTruncated,
    )
}
