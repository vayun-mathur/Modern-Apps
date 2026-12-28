package com.vayunmathur.library.ml

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class Gemma4ToolCallTest {
    private val q = GEMMA4_QUOTE

    @Test
    fun quotedStrings() {
        val call =
            parseGemma4ToolCall("<|tool_call>call:create_note{content:${q}a, b: c$q,title:${q}x$q}<tool_call|>")
        assertEquals(Gemma4Handle.ToolCall("create_note", mapOf("content" to "a, b: c", "title" to "x")), call)
    }

    @Test
    fun bareNumbersAndBooleans() {
        val call = parseGemma4ToolCall("<|tool_call>call:set_alarm{hour:7,minute: 30 ,loud:true}<tool_call|>")
        assertEquals(mapOf("hour" to "7", "minute" to "30", "loud" to "true"), call?.arguments)
    }

    @Test
    fun mixedQuotedAndBare() {
        val call = parseGemma4ToolCall("Sure.<|tool_call>call:set_timer{label:${q}tea$q,seconds:120}<tool_call|>")
        assertEquals(Gemma4Handle.ToolCall("set_timer", mapOf("label" to "tea", "seconds" to "120")), call)
        val reversed = parseGemma4ToolCall("<|tool_call>call:set_timer{seconds:-1.5,label:${q}x$q}<tool_call|>")
        assertEquals(mapOf("seconds" to "-1.5", "label" to "x"), reversed?.arguments)
    }

    @Test
    fun noArguments() {
        assertEquals(
            Gemma4Handle.ToolCall("get_notes", emptyMap()),
            parseGemma4ToolCall("<|tool_call>call:get_notes{}<tool_call|>"),
        )
    }

    @Test
    fun incompleteOrNamelessCallsDoNotParse() {
        assertNull(parseGemma4ToolCall("<|tool_call>call:set_timer{seconds:12"))
        assertNull(parseGemma4ToolCall("<|tool_call>call:{seconds:1}<tool_call|>"))
        assertNull(parseGemma4ToolCall("<|tool_call>call:oops<tool_call|>"))
        assertNull(parseGemma4ToolCall("plain text"))
    }

    @Test
    fun responseRoundTripsTheQuoteMarker() {
        assertEquals("<|tool_response>response:f{value:${q}ok$q}<tool_response|>", renderGemma4ToolResponse("f", "ok"))
    }

    @Test
    fun asciiQuotedStringsAndWhitespace() {
        val weather = parseGemma4ToolCall("""<|tool_call>call:get_weather_by_name{location: "Dubai"}<tool_call|>""")
        assertEquals(Gemma4Handle.ToolCall("get_weather_by_name", mapOf("location" to "Dubai")), weather)

        val news = parseGemma4ToolCall("""<|tool_call>call:news_top_stories{limit:10, query: "today"}<tool_call|>""")
        assertEquals(
            Gemma4Handle.ToolCall("news_top_stories", mapOf("limit" to "10", "query" to "today")),
            news,
        )

        val spaced =
            parseGemma4ToolCall(
                """<|tool_call>call:web_search{ query : "hello, world" , count : 5 }<tool_call|>""",
            )
        assertEquals(
            Gemma4Handle.ToolCall("web_search", mapOf("query" to "hello, world", "count" to "5")),
            spaced,
        )
    }

    @Test
    fun asciiQuotedUrlsAndSpecialChars() {
        val urlCall =
            parseGemma4ToolCall(
                """<|tool_call>call:web_read{url: "https://en.wikipedia.org/wiki/2026_FIFA_World_Cup"}<tool_call|>""",
            )
        assertEquals(
            Gemma4Handle.ToolCall("web_read", mapOf("url" to "https://en.wikipedia.org/wiki/2026_FIFA_World_Cup")),
            urlCall,
        )

        val escaped =
            parseGemma4ToolCall(
                """<|tool_call>call:create_note{title: "a, b: {c}", content: "say \"hi\" \\ bye\nnext"}<tool_call|>""",
            )
        assertEquals(
            Gemma4Handle.ToolCall(
                "create_note",
                mapOf("title" to "a, b: {c}", "content" to "say \"hi\" \\ bye\nnext"),
            ),
            escaped,
        )
    }

    @Test
    fun mixedGemmaAndAsciiQuotesAndJsonKeys() {
        val mixed =
            parseGemma4ToolCall(
                "<|tool_call>call:create_note{title:${q}Gemma$q, " +
                    "\"content\": \"ASCII, with: colon\", empty: \"\"}<tool_call|>",
            )
        assertEquals(
            Gemma4Handle.ToolCall(
                "create_note",
                mapOf("title" to "Gemma", "content" to "ASCII, with: colon", "empty" to ""),
            ),
            mixed,
        )

        val unterminated = parseGemma4ToolCall("""<|tool_call>call:web_read{url: "https://example.com}<tool_call|>""")
        assertEquals(Gemma4Handle.ToolCall("web_read", emptyMap()), unterminated)
    }
}
