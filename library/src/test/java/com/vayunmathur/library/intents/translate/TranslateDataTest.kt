package com.vayunmathur.library.intents.translate

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Wire contract for the translate DTOs crossing apps as JSON. */
class TranslateDataTest {

    @Test fun `query and result round-trip`() {
        val query = TranslateQuery("hello", "es", sourceLang = "en")
        assertEquals(query, Json.decodeFromString<TranslateQuery>(Json.encodeToString(query)))
        val result = TranslateResultData("hola", detectedLang = "en", inputTruncated = true)
        assertEquals(result, Json.decodeFromString<TranslateResultData>(Json.encodeToString(result)))
    }

    @Test fun `defaults decode for older callers`() {
        val query = Json.decodeFromString<TranslateQuery>("""{"text":"hi","targetLang":"fr"}""")
        assertNull(query.sourceLang)
        val result = Json.decodeFromString<TranslateResultData>("""{"translatedText":"salut"}""")
        assertEquals(false, result.inputTruncated)
        assertNull(result.error)
    }

    @Test fun `caps are pinned`() {
        assertEquals(1_000, TRANSLATE_MAX_INPUT_CHARS)
        assertEquals(2_000, TRANSLATE_MAX_OUTPUT_CHARS)
    }
}
