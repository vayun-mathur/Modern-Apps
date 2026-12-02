package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.intents.translate.TRANSLATE_ERROR_MODEL_NOT_DOWNLOADED
import com.vayunmathur.library.intents.translate.TRANSLATE_MAX_OUTPUT_CHARS
import com.vayunmathur.library.intents.translate.TranslateResultData
import com.vayunmathur.openassistant.domain.ASSISTANT_TOOL_SPECS
import com.vayunmathur.openassistant.domain.ToolRisk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the host side of `translate_text`: the spec shape and the summarizer's
 * 2,000-char re-cap plus truncation notices, so a partial translation is
 * never presented to the model (and thus the user) as complete.
 */
class TranslateToolTest {

    @Test fun `translate_text is a read tool with text and language params`() {
        val spec = ASSISTANT_TOOL_SPECS.first { it.name == "translate_text" }
        assertEquals(ToolRisk.READ, spec.risk)
        assertEquals(listOf("text", "target_lang", "source_lang"), spec.params.map { it.name })
        assertEquals(listOf(true, true, false), spec.params.map { it.required })
    }

    @Test fun `summary returns the translation and the detected source`() {
        val summary = summarizeTranslateResult(
            TranslateResultData("hola", detectedLang = "en"),
        )
        assertEquals("hola (detected source: en)", summary)
    }

    @Test fun `summary appends notices for truncated input and output`() {
        val summary = summarizeTranslateResult(
            TranslateResultData("hola", inputTruncated = true, outputTruncated = true),
        )
        assertTrue(summary.contains("input was truncated to 1,000 chars"), summary)
        assertTrue(summary.contains("output was truncated to 2,000 chars"), summary)
    }

    @Test fun `summary re-caps an overlong provider payload`() {
        val summary = summarizeTranslateResult(
            TranslateResultData("y".repeat(TRANSLATE_MAX_OUTPUT_CHARS + 500)),
        )
        assertTrue(summary.length <= TRANSLATE_MAX_OUTPUT_CHARS + 100, "len=${summary.length}")
        assertTrue(summary.contains("output was truncated"), summary)
    }

    @Test fun `missing model is a typed actionable error`() {
        val summary = summarizeTranslateResult(
            TranslateResultData("", error = TRANSLATE_ERROR_MODEL_NOT_DOWNLOADED),
        )
        assertTrue(summary.startsWith("Error:"), summary)
        assertTrue(summary.contains("not downloaded"), summary)
    }

    @Test fun `provider validation errors surface as errors`() {
        val summary = summarizeTranslateResult(
            TranslateResultData("", error = "unsupported target language: xx"),
        )
        assertEquals("Error: translation failed (unsupported target language: xx)", summary)
    }
}
