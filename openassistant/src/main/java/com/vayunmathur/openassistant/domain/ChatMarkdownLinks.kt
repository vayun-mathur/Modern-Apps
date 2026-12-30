package com.vayunmathur.openassistant.domain

import java.net.URI

/** One validated Markdown link extracted before Markdown rendering. */
data class ExtractedMarkdownLink(
    val label: String,
    val url: String,
    val isCitation: Boolean,
)

/**
 * Result of scanning a chat message for Markdown links: [placeholderText] replaces each
 * validated link with a private-use sentinel that survives Markdown preprocessing, while
 * [links] holds the ordered link payloads in index order.
 */
data class ExtractedMarkdownText(
    val placeholderText: String,
    val links: List<ExtractedMarkdownLink>,
)

/**
 * Pure scanner for standard Markdown links (`[label](https://...)`) and double-bracket
 * inline citation links (`[[1]](https://...)`), rejecting non-web URL schemes.
 *
 * Scans character-by-character instead of using complex regexes so balanced parentheses
 * in URLs (e.g. Wikipedia links) parse cleanly and Android's ICU regex engine is never
 * exposed to backtracking patterns.
 */
object ChatMarkdownLinks {
    const val PLACEHOLDER_START: Char = '\uE000'
    const val PLACEHOLDER_END: Char = '\uE001'

    /** True only for syntactically valid `http://` or `https://` URLs with a non-blank host. */
    fun isAllowedWebUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.takeIf { it.isNotBlank() } ?: uri.rawAuthority?.takeIf { it.isNotBlank() }
        return host != null
    }

    /**
     * Extracts Markdown links outside code blocks/spans into [ExtractedMarkdownText].
     *
     * - `[[label]](url)` (and `[[label]] (http(s)://...)` if a small model inserts one space)
     *   keeps its visible square brackets (`"[label]"`) and is marked `isCitation = true`.
     * - `[label](url)` keeps `label` and is marked `isCitation = false`.
     * - Disallowed schemes (`javascript:`, `file:`, `data:`, etc.) are flattened to plain
     *   text so downstream Markdown rendering never attaches an unsafe link annotation.
     */
    fun extract(text: String): ExtractedMarkdownText {
        if ('[' !in text || '(' !in text) return ExtractedMarkdownText(text, emptyList())
        val links = mutableListOf<ExtractedMarkdownLink>()
        val out = StringBuilder(text.length)
        var i = 0
        var changed = false
        while (i < text.length) {
            val fenceEnd = matchCodeFence(text, i)
            if (fenceEnd != null) {
                out.append(text, i, fenceEnd)
                i = fenceEnd
                continue
            }
            if (text[i] == '`') {
                val codeEnd = matchInlineCode(text, i)
                out.append(text, i, codeEnd)
                i = codeEnd
                continue
            }
            if (text[i] == '!' && i + 1 < text.length && text[i + 1] == '[') {
                out.append("![")
                i += 2
                continue
            }
            if (text[i] == '[') {
                val parsed = parseLinkAt(text, i)
                if (parsed != null) {
                    changed = true
                    if (isAllowedWebUrl(parsed.url)) {
                        val idx = links.size
                        links += ExtractedMarkdownLink(parsed.displayLabel, parsed.url.trim(), parsed.isCitation)
                        out.append(PLACEHOLDER_START).append(idx).append(PLACEHOLDER_END)
                    } else {
                        out.append(parsed.displayLabel)
                    }
                    i = parsed.nextIndex
                    continue
                }
            }
            out.append(text[i])
            i++
        }
        return if (changed) ExtractedMarkdownText(out.toString(), links) else ExtractedMarkdownText(text, emptyList())
    }

    private data class ParsedLink(
        val displayLabel: String,
        val url: String,
        val isCitation: Boolean,
        val nextIndex: Int,
    )

    private fun parseLinkAt(
        text: String,
        start: Int,
    ): ParsedLink? {
        val isDouble = start + 1 < text.length && text[start + 1] == '['
        return if (isDouble) {
            parseDoubleBracketLink(text, start) ?: parseSingleBracketLink(text, start)
        } else {
            parseSingleBracketLink(text, start)
        }
    }

    private fun parseDoubleBracketLink(
        text: String,
        start: Int,
    ): ParsedLink? {
        val labelStart = start + 2
        val labelEnd = findLabelEnd(text, labelStart) ?: return null
        if (labelEnd + 1 >= text.length || text[labelEnd + 1] != ']') return null
        val afterClose = labelEnd + 2
        val (openParen, hadSpace) =
            when {
                afterClose < text.length && text[afterClose] == '(' -> afterClose to false
                afterClose + 1 < text.length && text[afterClose] == ' ' && text[afterClose + 1] == '(' ->
                    (afterClose + 1) to true
                else -> return null
            }
        val (url, closeParen) = readParenUrl(text, openParen) ?: return null
        // Only tolerate a space before '(' when the parenthesized token is an actual web URL,
        // avoiding false matches on prose like "[[note]] (see below)".
        if (hadSpace && !isAllowedWebUrl(url)) return null
        val rawLabel = text.substring(labelStart, labelEnd)
        return ParsedLink(
            displayLabel = "[$rawLabel]",
            url = url,
            isCitation = true,
            nextIndex = closeParen + 1,
        )
    }

    private fun parseSingleBracketLink(
        text: String,
        start: Int,
    ): ParsedLink? {
        val labelStart = start + 1
        val labelEnd = findLabelEnd(text, labelStart) ?: return null
        val openParen = labelEnd + 1
        if (openParen >= text.length || text[openParen] != '(') return null
        val (url, closeParen) = readParenUrl(text, openParen) ?: return null
        val rawLabel = text.substring(labelStart, labelEnd)
        return ParsedLink(
            displayLabel = rawLabel,
            url = url,
            isCitation = false,
            nextIndex = closeParen + 1,
        )
    }

    private fun findLabelEnd(
        text: String,
        labelStart: Int,
    ): Int? {
        var i = labelStart
        while (i < text.length) {
            when (text[i]) {
                ']' -> return if (i > labelStart) i else null
                '[', '\n', '\r' -> return null
            }
            i++
        }
        return null
    }

    private fun readParenUrl(
        text: String,
        openParen: Int,
    ): Pair<String, Int>? {
        var i = openParen + 1
        var depth = 1
        while (i < text.length) {
            val c = text[i]
            if (c == '\n' || c == '\r' || c.isWhitespace()) return null
            when (c) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) {
                        val url = text.substring(openParen + 1, i)
                        return if (url.isNotEmpty()) url to i else null
                    }
                }
            }
            i++
        }
        return null
    }

    private fun matchCodeFence(
        text: String,
        start: Int,
    ): Int? {
        if (start + 2 >= text.length) return null
        if (text[start] != '`' || text[start + 1] != '`' || text[start + 2] != '`') return null
        if (start > 0 && text[start - 1] != '\n') return null
        val close = text.indexOf("\n```", start + 3)
        return if (close >= 0) {
            val lineEnd = text.indexOf('\n', close + 4)
            if (lineEnd >= 0) lineEnd else text.length
        } else {
            text.length
        }
    }

    private fun matchInlineCode(
        text: String,
        start: Int,
    ): Int {
        var ticks = 0
        while (start + ticks < text.length && text[start + ticks] == '`') ticks++
        val marker = "`".repeat(ticks)
        val close = text.indexOf(marker, start + ticks)
        return if (close >= 0) close + ticks else start + ticks
    }
}
