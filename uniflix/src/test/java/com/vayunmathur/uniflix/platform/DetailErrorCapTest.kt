package com.vayunmathur.uniflix.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Detail-path resolve errors carry the same 280-char cap as plugin errors. */
class DetailErrorCapTest {

    @Test
    fun short_provider_text_is_verbatim() {
        val text = "'Paramount+' returned 401: session expired, sign in again"
        assertEquals(text, capDetailErrorText(text))
    }

    @Test
    fun exactly_280_chars_is_verbatim() {
        val text = "p".repeat(280)
        assertEquals(text, capDetailErrorText(text))
    }

    @Test
    fun beyond_280_chars_truncates_with_ellipsis() {
        // Mirrors pluginErrorText: first 277 chars plus the ellipsis.
        val capped = capDetailErrorText("p".repeat(500))
        assertEquals(278, capped.length)
        assertTrue(capped.endsWith("…"), capped)
        assertEquals("p".repeat(277), capped.dropLast(1))
    }

    @Test
    fun truncation_keeps_provider_prefix() {
        val text = "'Max' failed: " + "x".repeat(400)
        val capped = capDetailErrorText(text)
        assertTrue(capped.startsWith("'Max' failed: "), capped)
        assertEquals(278, capped.length)
    }
}
