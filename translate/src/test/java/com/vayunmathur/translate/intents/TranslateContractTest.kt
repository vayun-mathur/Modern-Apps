package com.vayunmathur.translate.intents

import com.vayunmathur.library.intents.translate.TRANSLATE_ERROR_MODEL_NOT_DOWNLOADED
import com.vayunmathur.library.intents.translate.TRANSLATE_ERROR_UNAVAILABLE
import com.vayunmathur.library.intents.translate.TRANSLATE_MAX_INPUT_CHARS
import com.vayunmathur.library.intents.translate.TRANSLATE_MAX_OUTPUT_CHARS
import com.vayunmathur.library.intents.translate.TranslateQuery
import com.vayunmathur.translate.domain.Languages
import com.vayunmathur.translate.domain.TranslationEngine
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pins the OpenAssistant `translate_text` contract: input capped at 1,000
 * chars (truncated with a flag, never translated whole), output capped at
 * 2,000 chars, and language codes validated against the app's catalogue
 * ([Languages]) instead of falling back to English.
 */
class TranslateContractTest {
    private class FakeEngine(
        var available: Boolean = true,
        var output: String? = "hola",
        var detected: String? = "en",
    ) : TranslationEngine {
        var lastText: String? = null
        var lastFrom: String? = "unset"
        var lastTo: String? = null

        override suspend fun isAvailable(): Boolean = available

        override suspend fun detectLanguage(text: String): String? = detected

        override suspend fun translate(
            text: String,
            from: String?,
            to: String,
        ): String? {
            lastText = text
            lastFrom = from
            lastTo = to
            return output
        }
    }

    private fun valid(query: TranslateQuery): ValidatedTranslateRequest =
        (validateTranslateQuery(query) as TranslateValidation.Valid).request

    @Test fun `caps are pinned at 1000 input and 2000 output`() {
        assertEquals(1_000, TRANSLATE_MAX_INPUT_CHARS)
        assertEquals(2_000, TRANSLATE_MAX_OUTPUT_CHARS)
    }

    @Test fun `catalogue languages validate for source and target`() {
        for (code in listOf("en", "es", "fr", "zh-Hans", "zh-Hant", "ace-Latn")) {
            val request = valid(TranslateQuery("hello", targetLang = code, sourceLang = "en"))
            assertEquals(code, request.targetLang)
            assertEquals("en", request.sourceLang)
        }
        // Every catalogue code is a valid target; auto never is.
        assertTrue(
            Languages.ALL.all {
                validateTranslateQuery(TranslateQuery("hi", it.code)) is TranslateValidation.Valid
            },
        )
    }

    @Test fun `unknown, flores and auto target codes are rejected`() {
        for (bad in listOf("", "  ", "xx", "eng_Latn", "auto", "EN")) {
            val result = validateTranslateQuery(TranslateQuery("hello", targetLang = bad))
            assertTrue(result is TranslateValidation.Invalid, "target=$bad")
        }
        for (bad in listOf("xx", "spa_Latn", "english")) {
            val result = validateTranslateQuery(TranslateQuery("hello", "es", sourceLang = bad))
            assertTrue(result is TranslateValidation.Invalid, "source=$bad")
        }
    }

    @Test fun `absent blank and auto sources mean auto-detect`() {
        assertNull(valid(TranslateQuery("hello", "es")).sourceLang)
        assertNull(valid(TranslateQuery("hello", "es", sourceLang = "")).sourceLang)
        assertNull(valid(TranslateQuery("hello", "es", sourceLang = "auto")).sourceLang)
    }

    @Test fun `blank text is rejected`() {
        assertTrue(
            validateTranslateQuery(TranslateQuery("  ", "es")) is TranslateValidation.Invalid,
        )
    }

    @Test fun `input at the cap is untouched and above it truncates with a flag`() {
        val atCap = valid(TranslateQuery("a".repeat(TRANSLATE_MAX_INPUT_CHARS), "es"))
        assertEquals(TRANSLATE_MAX_INPUT_CHARS, atCap.text.length)
        assertFalse(atCap.inputTruncated)

        val above = valid(TranslateQuery("a".repeat(TRANSLATE_MAX_INPUT_CHARS + 500), "es"))
        assertEquals(TRANSLATE_MAX_INPUT_CHARS, above.text.length)
        assertTrue(above.inputTruncated)
    }

    @Test fun `output cap truncates only above 2000 chars`() {
        assertEquals(
            "x".repeat(TRANSLATE_MAX_OUTPUT_CHARS) to false,
            capTranslateOutput("x".repeat(TRANSLATE_MAX_OUTPUT_CHARS)),
        )
        val (capped, truncated) = capTranslateOutput("x".repeat(TRANSLATE_MAX_OUTPUT_CHARS + 1))
        assertEquals(TRANSLATE_MAX_OUTPUT_CHARS, capped.length)
        assertTrue(truncated)
    }

    @Test fun `engine receives the truncated input and the result carries the notice flag`() =
        runBlocking {
            val engine = FakeEngine()
            val result =
                translateForAssistant(
                    engine,
                    TranslateQuery("a".repeat(TRANSLATE_MAX_INPUT_CHARS + 10), "es"),
                )
            assertEquals(TRANSLATE_MAX_INPUT_CHARS, engine.lastText?.length)
            assertEquals("es", engine.lastTo)
            assertNull(engine.lastFrom)
            assertTrue(result.inputTruncated)
            assertFalse(result.outputTruncated)
            assertEquals("en", result.detectedLang)
            assertNull(result.error)
        }

    @Test fun `overlong engine output is capped at 2000 chars`() =
        runBlocking {
            val engine = FakeEngine(output = "y".repeat(3_000))
            val result = translateForAssistant(engine, TranslateQuery("hello", "es", sourceLang = "en"))
            assertEquals(TRANSLATE_MAX_OUTPUT_CHARS, result.translatedText.length)
            assertTrue(result.outputTruncated)
            assertNull(result.detectedLang)
        }

    @Test fun `unavailable engine degrades with the typed model error`() =
        runBlocking {
            val result =
                translateForAssistant(
                    FakeEngine(available = false),
                    TranslateQuery("hello", "es"),
                )
            assertEquals(TRANSLATE_ERROR_MODEL_NOT_DOWNLOADED, result.error)
            assertEquals("", result.translatedText)
        }

    @Test fun `null translation degrades with the typed unavailable error`() =
        runBlocking {
            val result =
                translateForAssistant(
                    FakeEngine(output = null),
                    TranslateQuery("hello", "es"),
                )
            assertEquals(TRANSLATE_ERROR_UNAVAILABLE, result.error)
        }

    @Test fun `invalid language never reaches the engine`() =
        runBlocking {
            val engine = FakeEngine()
            val result = translateForAssistant(engine, TranslateQuery("hello", "xx"))
            assertTrue(result.error?.contains("unsupported target language") == true)
            assertNull(engine.lastText)
        }
}
