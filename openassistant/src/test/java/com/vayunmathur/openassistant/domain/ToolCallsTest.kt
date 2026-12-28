package com.vayunmathur.openassistant.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ToolCallsTest {
    private val q = "<|\"|>"

    @Test
    fun detectsCompleteCallsAndGuessesNames() {
        assertTrue(hasCompleteToolCall("Sure.<|tool_call>call:set_timer{seconds:120}<tool_call|>"))
        assertFalse(hasCompleteToolCall("<|tool_call>call:set_timer{seconds:12"))
        assertFalse(hasCompleteToolCall("plain text"))
        assertEquals("x", toolCallNameGuess("<|tool_call>call:x{label:${q}open}<tool_call|>"))
        assertEquals("oops", toolCallNameGuess("<|tool_call>call:oops<tool_call|>"))
        assertEquals("unknown", toolCallNameGuess("<|tool_call>call:{}<tool_call|>"))
    }

    @Test
    fun stripsCompleteBlocksAndUnclosedTails() {
        val reply = "Hello <|tool_call>call:a{}<tool_call|>world"
        assertEquals("Hello world", stripToolMarkup(reply))
        assertEquals("Let me check", stripToolMarkup("Let me check<|tool_call>call:get_no"))
        assertEquals("A", stripToolMarkup("A<|tool_response>response:x{value:1}"))
        assertEquals("Final answer", stripToolMarkup("<|thought>internal chain<thought|>Final answer"))
        assertEquals("", stripToolMarkup("<|thought>unclosed thought", streaming = false))
    }

    @Test
    fun hidesHalfWrittenMarkersOnlyWhileStreaming() {
        assertEquals("Hi ", stripToolMarkup("Hi <|too"))
        assertEquals("Hi ", stripToolMarkup("Hi <"))
        assertEquals("Hi <", stripToolMarkup("Hi <", streaming = false))
        assertEquals("a <b", stripToolMarkup("a <b"))
        assertEquals("x < y and more", stripToolMarkup("x < y and more"))
    }

    @Test
    fun coercesNumbersAndReportsBadArguments() {
        val spec = ASSISTANT_TOOL_SPECS.first { it.name == "set_timer" }
        val ok = assertIs<ToolArgsResult.Ok>(coerceToolArgs(spec, mapOf("seconds" to " 90.0 ")))
        assertEquals(90.0, ok.args.number("seconds"))
        assertEquals("", ok.args.string("label"))
        val bad = assertIs<ToolArgsResult.Invalid>(coerceToolArgs(spec, mapOf("seconds" to "soon")))
        assertTrue(bad.message.startsWith("Error:"))
        assertIs<ToolArgsResult.Invalid>(coerceToolArgs(spec, emptyMap()))
        assertIs<ToolArgsResult.Invalid>(coerceToolArgs(spec, mapOf("seconds" to "")))
        assertIs<ToolArgsResult.Invalid>(coerceToolArgs(spec, mapOf("seconds" to "NaN")))
        assertIs<ToolArgsResult.Invalid>(coerceToolArgs(spec, mapOf("seconds" to "Infinity")))
        assertIs<ToolArgsResult.Invalid>(coerceToolArgs(spec, mapOf("seconds" to "-Infinity")))
    }

    @Test
    fun omitsBareNullForOptionalParamsOnly() {
        val youpipe = ASSISTANT_TOOL_SPECS.first { it.name == "youpipe_get_subscriptions_latest" }
        val youpipeOk =
            assertIs<ToolArgsResult.Ok>(
                coerceToolArgs(youpipe, mapOf("category" to "null", "query" to " NULL ", "limit" to "10")),
            )
        assertEquals("", youpipeOk.args.string("category"))
        assertEquals("", youpipeOk.args.string("query"))
        assertEquals(10.0, youpipeOk.args.number("limit"))

        val travel = ASSISTANT_TOOL_SPECS.first { it.name == "travel_get_trips" }
        val travelOk =
            assertIs<ToolArgsResult.Ok>(
                coerceToolArgs(travel, mapOf("when" to "Null", "limit" to "null")),
            )
        assertEquals("", travelOk.args.string("when"))
        assertEquals(null, travelOk.args.numberOrNull("limit"))

        val nonNullOptional =
            assertIs<ToolArgsResult.Ok>(
                coerceToolArgs(travel, mapOf("when" to "nullable")),
            )
        assertEquals("nullable", nonNullOptional.args.string("when"))

        // Required string keeps literal "null"; required number rejects "null".
        val webSearch = ASSISTANT_TOOL_SPECS.first { it.name == "web_search" }
        val requiredStr = assertIs<ToolArgsResult.Ok>(coerceToolArgs(webSearch, mapOf("query" to "null")))
        assertEquals("null", requiredStr.args.string("query"))

        val timer = ASSISTANT_TOOL_SPECS.first { it.name == "set_timer" }
        assertIs<ToolArgsResult.Invalid>(coerceToolArgs(timer, mapOf("seconds" to "null")))
    }

    @Test
    fun detectsDegenerateUnusedPlaceholderOutputWithoutFalsePositives() {
        assertTrue(containsDegenerateUnusedTokens("<unused0><unused12><unused44>"))
        assertTrue(containsDegenerateUnusedTokens("   <unused7>  "))
        assertTrue(containsDegenerateUnusedTokens("hi <unused3> <unused9>"))
        assertFalse(containsDegenerateUnusedTokens("Normal reply discussing unused variables."))
        assertFalse(containsDegenerateUnusedTokens("Mentioning <unused0> once in prose is fine."))
        assertFalse(containsDegenerateUnusedTokens("<unused> without digits"))
        assertFalse(containsDegenerateUnusedTokens(""))
    }
}
