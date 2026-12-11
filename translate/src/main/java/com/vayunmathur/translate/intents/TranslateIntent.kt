package com.vayunmathur.translate.intents

import com.vayunmathur.library.intents.translate.TranslateQuery
import com.vayunmathur.library.intents.translate.TranslateResultData
import com.vayunmathur.library.util.AssistantIntent
import com.vayunmathur.translate.platform.NllbTranslator
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

/**
 * Headless assistant intent backing OpenAssistant's `translate_text` tool.
 * Validates and caps the request via [translateForAssistant] (input
 * truncated at 1,000 chars with a flag, output at 2,000 chars, languages
 * checked against the app catalogue), then translates on the on-device
 * NLLB engine. No UI and no network: when the model has not been downloaded
 * the result carries the typed `MODEL_NOT_DOWNLOADED` error instead of a
 * fabricated translation. The translator is created per call and closed
 * afterwards so no native handle outlives the request.
 */
@OptIn(InternalSerializationApi::class)
class TranslateIntent :
    AssistantIntent<TranslateQuery, TranslateResultData>(
        inputSerializer = serializer<TranslateQuery>(),
        outputSerializer = serializer<TranslateResultData>(),
    ) {
    override suspend fun performCalculation(input: TranslateQuery): TranslateResultData {
        val translator = NllbTranslator(applicationContext)
        return try {
            translateForAssistant(translator, input)
        } finally {
            translator.close()
        }
    }
}
