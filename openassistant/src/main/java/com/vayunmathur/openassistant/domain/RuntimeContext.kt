package com.vayunmathur.openassistant.domain

import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Compact one-line runtime context prepended once to the first user turn of a
 * chat conversation when `web_search` is available.
 *
 * Kept outside the baked `gemma4_prefix.kv` system header so the shipped KV
 * cache stays valid across dates and so the current date plus live-search
 * guidance sits inside Gemma 4's 512-token sliding attention window right next
 * to the user's request instead of thousands of tokens back in the system turn.
 */
object RuntimeContext {
    private const val WEB_SEARCH_TOOL = "web_search"
    private const val PREFIX_MARKER = "[Date: "

    /** Renders the one-line runtime context prefix for [date] (ISO `yyyy-MM-dd`). */
    fun formatPrefix(date: LocalDate): String =
        "[Date: ${date.format(DateTimeFormatter.ISO_LOCAL_DATE)}. " +
            "For live prices, breaking news, recent events, live scores, or 2025-2027 topics, " +
            "always call web_search with kind set to news instead of refusing. " +
            "For evergreen, historical, general, or reference web lookups, call web_search with kind set to text. " +
            "For timeless coding, writing, math, or advice, reply in plain text without citations. " +
            "No tools exist to delete, edit, update, or cancel notes, alarms, or calendar events: " +
            "always reply that you cannot do that instead of calling set_alarm, get_notes, or " +
            "get_calendar_events, and if a tool says an app is not installed or fails, tell the " +
            "user honestly and never claim it succeeded. " +
            "After web_search or web_read, cite sources inline right after each fact as a Markdown link " +
            "with double brackets and the exact source link from the result, e.g. [[1]](source:1). " +
            "Never omit (source:N).]\n"

    /** Prepends the runtime context for [date] to [userText] unless already present. */
    fun prependToUserTurn(
        userText: String,
        date: LocalDate,
    ): String {
        if (userText.startsWith(PREFIX_MARKER)) return userText
        return formatPrefix(date) + userText
    }

    /** True when [toolNames] includes `web_search`. */
    fun appliesToTools(toolNames: Collection<String>): Boolean = WEB_SEARCH_TOOL in toolNames
}
