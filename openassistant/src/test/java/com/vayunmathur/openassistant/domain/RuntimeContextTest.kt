package com.vayunmathur.openassistant.domain

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RuntimeContextTest {
    private val fixedDate = LocalDate.of(2026, 12, 28)

    @Test
    fun formatsDeterministicIsoDatePrefix() {
        val prefix = RuntimeContext.formatPrefix(fixedDate)
        assertTrue(prefix.startsWith("[Date: 2026-12-28. "), prefix)
        assertTrue(prefix.contains("web_search"), prefix)
        assertTrue(prefix.contains("kind set to news"), prefix)
        assertTrue(prefix.contains("kind set to text"), prefix)
        assertTrue(prefix.contains("timeless") && prefix.contains("plain text"), prefix)
        assertTrue(prefix.contains("delete, edit, update, or cancel"), prefix)
        assertTrue(prefix.contains("never claim it succeeded"), prefix)
        assertTrue(prefix.contains("[[1]](source:1)"), prefix)
        assertTrue(prefix.endsWith("]\n"), prefix)
    }

    @Test
    fun prependsOnceAndIsIdempotent() {
        val once = RuntimeContext.prependToUserTurn("What is the price of Bitcoin today?", fixedDate)
        assertTrue(once.startsWith("[Date: 2026-12-28. "), once)
        assertTrue(once.endsWith("What is the price of Bitcoin today?"), once)
        val twice = RuntimeContext.prependToUserTurn(once, fixedDate)
        assertEquals(once, twice)
    }

    @Test
    fun appliesOnlyWhenWebSearchIsDeclared() {
        assertTrue(RuntimeContext.appliesToTools(listOf("get_notes", "web_search")))
        assertFalse(RuntimeContext.appliesToTools(listOf("get_notes", "web_read")))
        assertFalse(RuntimeContext.appliesToTools(emptyList()))
    }
}
