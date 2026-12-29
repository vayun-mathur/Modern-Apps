package com.vayunmathur.openassistant.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class ToolCallNormalizerTest {
    @Test
    fun normalizesEveryBlendedWebToolAlias() {
        assertEquals("web_read", ToolCallNormalizer.normalizeToolName("web_read_article"))
        assertEquals("web_read", ToolCallNormalizer.normalizeToolName("read_web_page"))
        assertEquals("web_read", ToolCallNormalizer.normalizeToolName("read_url"))
        assertEquals("web_read", ToolCallNormalizer.normalizeToolName("fetch_url"))

        assertEquals("web_search", ToolCallNormalizer.normalizeToolName("search_web"))
        assertEquals("web_search", ToolCallNormalizer.normalizeToolName("internet_search"))
        assertEquals("web_search", ToolCallNormalizer.normalizeToolName("google_search"))
        assertEquals("web_search", ToolCallNormalizer.normalizeToolName("web_search_headlines"))

        assertEquals("web_read_result", ToolCallNormalizer.normalizeToolName("read_search_result"))
        assertEquals("food_get_cart", ToolCallNormalizer.normalizeToolName("get_food_cart"))
        assertEquals("food_get_cart", ToolCallNormalizer.normalizeToolName("get_food_get_cart"))
        assertEquals("travel_get_trips", ToolCallNormalizer.normalizeToolName("travel_get_trip_summaries"))
        assertEquals("create_calendar_event", ToolCallNormalizer.normalizeToolName("create_calen_event"))
        assertEquals("get_calendar_events", ToolCallNormalizer.normalizeToolName("get_calen_events"))

        assertEquals("web_read", ToolCallNormalizer.normalizeToolName("web_read"))
        assertEquals("food_get_cart", ToolCallNormalizer.normalizeToolName("food_get_cart"))
        assertEquals("food_set_cart", ToolCallNormalizer.normalizeToolName("food_set_cart"))
        assertEquals("get_weather_by_name", ToolCallNormalizer.normalizeToolName("get_weather_by_name"))
        assertEquals("unknown_tool", ToolCallNormalizer.normalizeToolName("unknown_tool"))
    }

    @Test
    fun recoversUniqueLevenshteinOneAndTwoTypos() {
        assertEquals(1, ToolCallNormalizer.boundedLevenshtein("get_calen_dar_events", "get_calendar_events", 2))
        assertEquals(1, ToolCallNormalizer.boundedLevenshtein("calculator_evaluaute", "calculator_evaluate", 2))
        assertEquals(3, ToolCallNormalizer.boundedLevenshtein("create_calen_event", "create_calendar_event", 2))

        assertEquals("get_calendar_events", ToolCallNormalizer.normalizeToolName("get_calen_dar_events"))
        assertEquals("calculator_evaluate", ToolCallNormalizer.normalizeToolName("calculator_evaluaute"))
        assertEquals("get_calendar_events", ToolCallNormalizer.normalizeToolName("get_calen_dar_event"))
        assertEquals("get_weather_by_name", ToolCallNormalizer.normalizeToolName("get_weathr_by_nam"))
    }

    @Test
    fun rejectsFuzzyTiesShortNamesAndDistantHallucinations() {
        // Ties at distance 1 between food_get_cart and food_set_cart must not guess.
        assertEquals("food_xet_cart", ToolCallNormalizer.normalizeToolName("food_xet_cart"))

        // Ties at distance 2 in a custom tool set must also be rejected.
        val customTools = setOf("alpha_one", "alpha_two")
        assertEquals("alpha_xyz", ToolCallNormalizer.normalizeToolName("alpha_xyz", customTools))

        // Names shorter than 6 chars never fuzzy-match, even at distance 1.
        assertEquals("abcde", ToolCallNormalizer.normalizeToolName("abcde", setOf("abcdef")))
        assertEquals("get_a", ToolCallNormalizer.normalizeToolName("get_a", setOf("get_ab")))

        // Distance >= 3 without an explicit alias is rejected.
        assertEquals("get_cal_events", ToolCallNormalizer.normalizeToolName("get_cal_events"))
        assertEquals("completely_unrelated_tool", ToolCallNormalizer.normalizeToolName("completely_unrelated_tool"))
    }

    @Test
    fun recoversGarbledHostFromUserPromptUrl() {
        val recovered =
            ToolCallNormalizer.recoverPromptUrl(
                calledUrl = "https://en.wiki.wiki/wiki/2026_FIFA_World_Cup",
                userMessages = listOf("Summarize https://en.wikipedia.org/wiki/2026_FIFA_World_Cup"),
            )
        assertEquals("https://en.wikipedia.org/wiki/2026_FIFA_World_Cup", recovered)
    }

    @Test
    fun handlesTrailingPunctuationAndCaseInsensitivePath() {
        val recovered =
            ToolCallNormalizer.recoverPromptUrl(
                calledUrl = "https://en.wiki.wiki/wiki/2026_fifa_world_cup/",
                userMessages = listOf("Please read (https://en.wikipedia.org/wiki/2026_FIFA_World_Cup)."),
            )
        assertEquals("https://en.wikipedia.org/wiki/2026_FIFA_World_Cup", recovered)
    }

    @Test
    fun leavesValidMatchingUrlsAndSearchResultUrlsUntouched() {
        val exact = "https://en.wikipedia.org/wiki/2026_FIFA_World_Cup"
        assertEquals(
            exact,
            ToolCallNormalizer.recoverPromptUrl(exact, listOf("Summarize $exact")),
        )

        val searchResultUrl = "https://www.fifa.com/tournaments/mens/worldcup/2026"
        assertEquals(
            searchResultUrl,
            ToolCallNormalizer.recoverPromptUrl(searchResultUrl, listOf("Summarize $exact")),
        )

        val rootUrl = "https://other.example/"
        assertEquals(
            rootUrl,
            ToolCallNormalizer.recoverPromptUrl(rootUrl, listOf("Check https://user.example/")),
        )
    }

    @Test
    fun respectsQueryStringAndNewestUserMessagePrecedence() {
        val withQuery =
            ToolCallNormalizer.recoverPromptUrl(
                calledUrl = "https://news.ycomb.com/item?id=12345",
                userMessages = listOf("Read https://news.ycombinator.com/item?id=12345"),
            )
        assertEquals("https://news.ycombinator.com/item?id=12345", withQuery)

        val differentQuery = "https://news.ycomb.com/item?id=99999"
        assertEquals(
            differentQuery,
            ToolCallNormalizer.recoverPromptUrl(
                differentQuery,
                listOf("Read https://news.ycombinator.com/item?id=12345"),
            ),
        )

        val newestWins =
            ToolCallNormalizer.recoverPromptUrl(
                calledUrl = "https://garbled.example/docs/guide",
                userMessages =
                    listOf(
                        "Actually read https://new.example/docs/guide",
                        "Earlier https://old.example/docs/guide",
                    ),
            )
        assertEquals("https://new.example/docs/guide", newestWins)
    }

    @Test
    fun normalizeToolCallCombinesAliasAndUrlRecovery() {
        val raw =
            ParsedToolCall(
                "web_read_article",
                mapOf("url" to "https://en.wiki.wiki/wiki/2026_FIFA_World_Cup"),
            )
        val normalized =
            ToolCallNormalizer.normalizeToolCall(
                raw,
                listOf("Summarize https://en.wikipedia.org/wiki/2026_FIFA_World_Cup"),
            )
        assertEquals(
            ParsedToolCall(
                "web_read",
                mapOf("url" to "https://en.wikipedia.org/wiki/2026_FIFA_World_Cup"),
            ),
            normalized,
        )
    }
}
