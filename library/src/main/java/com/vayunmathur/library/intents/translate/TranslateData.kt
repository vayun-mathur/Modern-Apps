package com.vayunmathur.library.intents.translate

import kotlinx.serialization.Serializable

/** Maximum [TranslateQuery.text] length the Translate provider translates. */
const val TRANSLATE_MAX_INPUT_CHARS = 1_000

/** Maximum [TranslateResultData.translatedText] length returned to a caller. */
const val TRANSLATE_MAX_OUTPUT_CHARS = 2_000

/** Typed error: the on-device translation model has not been downloaded yet. */
const val TRANSLATE_ERROR_MODEL_NOT_DOWNLOADED = "MODEL_NOT_DOWNLOADED"

/** Typed error: the engine was available but produced no translation. */
const val TRANSLATE_ERROR_UNAVAILABLE = "TRANSLATION_UNAVAILABLE"

/**
 * Cross-app request for the Translate app's `TranslateIntent`, used by
 * OpenAssistant's `translate_text` tool.
 *
 * [text] is capped provider-side at [TRANSLATE_MAX_INPUT_CHARS]: longer input
 * is truncated (never translated whole) and the truncation is reported back
 * via [TranslateResultData.inputTruncated]. [targetLang] is required and must
 * name a language in the Translate app's catalogue (its BCP-47 code, e.g.
 * `es` or `zh-Hans`); [sourceLang] is the same kind of code, or null/`auto`
 * to detect the source language. Language validation happens provider-side
 * against that catalogue, not just in the tool description.
 */
@Serializable
data class TranslateQuery(
    val text: String,
    val targetLang: String,
    val sourceLang: String? = null,
)

/**
 * Result of a [TranslateQuery]. [translatedText] is capped provider-side at
 * [TRANSLATE_MAX_OUTPUT_CHARS]; [outputTruncated] says whether that cap cut
 * it. [detectedLang] is the BCP-47 code detected when the query asked for
 * auto-detection, when known. [error] is non-null (and [translatedText]
 * empty) when translation did not happen — a validation failure or a typed
 * engine error such as [TRANSLATE_ERROR_MODEL_NOT_DOWNLOADED]; callers check
 * it first.
 */
@Serializable
data class TranslateResultData(
    val translatedText: String,
    val detectedLang: String? = null,
    val inputTruncated: Boolean = false,
    val outputTruncated: Boolean = false,
    val error: String? = null,
)
