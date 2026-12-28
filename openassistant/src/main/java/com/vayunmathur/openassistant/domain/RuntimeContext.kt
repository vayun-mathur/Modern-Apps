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
            "For live prices, recent events, or post-2024 facts, always call web_search instead of refusing. " +
            "For timeless knowledge, coding, writing, or advice, reply in plain text.]\n"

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
