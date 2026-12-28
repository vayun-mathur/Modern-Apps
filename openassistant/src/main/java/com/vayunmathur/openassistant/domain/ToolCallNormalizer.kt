package com.vayunmathur.openassistant.domain

/**
 * Normalizes small-model tool-call quirks strictly before dispatch:
 * - Maps common blended web tool names onto canonical tool names in [ASSISTANT_TOOL_SPECS].
 * - Recovers verbatim user-supplied URLs when int4 decoding slightly garbles the host
 *   (e.g. `en.wiki.wiki` for `en.wikipedia.org`) while keeping the exact path intact.
 */
object ToolCallNormalizer {
    private val TOOL_NAME_ALIASES: Map<String, String> =
        mapOf(
            "web_read_article" to "web_read",
            "read_web_page" to "web_read",
            "read_url" to "web_read",
            "fetch_url" to "web_read",
            "search_web" to "web_search",
            "internet_search" to "web_search",
            "google_search" to "web_search",
            "web_search_headlines" to "web_search",
            "read_search_result" to "web_read_result",
        )

    private const val WEB_READ_TOOL = "web_read"
    private const val URL_ARG = "url"
    private const val HTTP_SCHEME = "http://"
    private const val HTTPS_SCHEME = "https://"

    /** Maps known small-model blended tool names to their canonical name. */
    fun normalizeToolName(name: String): String = TOOL_NAME_ALIASES[name] ?: name

    /**
     * Normalizes [call]'s tool name and, for `web_read`, recovers a verbatim prompt URL
     * from [userMessages] (newest-first) when the called host was garbled.
     */
    fun normalizeToolCall(
        call: ParsedToolCall,
        userMessages: List<String> = emptyList(),
    ): ParsedToolCall {
        val canonicalName = normalizeToolName(call.name)
        val normalizedArgs =
            if (canonicalName == WEB_READ_TOOL && userMessages.isNotEmpty()) {
                val rawUrl = call.arguments[URL_ARG]
                if (rawUrl != null) {
                    val recovered = recoverPromptUrl(rawUrl, userMessages)
                    if (recovered != rawUrl) {
                        LinkedHashMap(call.arguments).apply { put(URL_ARG, recovered) }
                    } else {
                        call.arguments
                    }
                } else {
                    call.arguments
                }
            } else {
                call.arguments
            }
        return if (canonicalName == call.name && normalizedArgs === call.arguments) {
            call
        } else {
            ParsedToolCall(canonicalName, normalizedArgs)
        }
    }

    /**
     * When [calledUrl] has a non-root path matching an `http(s)://` URL in [userMessages]
     * (case-insensitive) but a different host, returns the verbatim user URL; otherwise
     * returns [calledUrl] unchanged. Never modifies URLs whose host already matches a prompt
     * URL or whose path does not match any user-supplied URL (e.g. `web_search` results).
     */
    fun recoverPromptUrl(
        calledUrl: String,
        userMessages: List<String>,
    ): String {
        val called = splitHttpUrl(calledUrl) ?: return calledUrl
        if (called.path.isEmpty()) return calledUrl
        val candidates = userMessages.flatMap { extractHttpUrls(it) }
        if (candidates.isEmpty()) return calledUrl
        var replacement: String? = null
        for (candidate in candidates) {
            val parsed = splitHttpUrl(candidate) ?: continue
            if (!called.path.equals(parsed.path, ignoreCase = true)) continue
            if (!called.query.orEmpty().equals(parsed.query.orEmpty(), ignoreCase = true)) continue
            if (called.host.equals(parsed.host, ignoreCase = true)) return calledUrl
            if (replacement == null) replacement = candidate
        }
        return replacement ?: calledUrl
    }

    private data class SplitUrl(
        val host: String,
        val path: String,
        val query: String?,
    )

    private fun splitHttpUrl(raw: String): SplitUrl? {
        val trimmed = raw.trim()
        val schemeEnd =
            when {
                trimmed.startsWith(HTTPS_SCHEME, ignoreCase = true) -> HTTPS_SCHEME.length
                trimmed.startsWith(HTTP_SCHEME, ignoreCase = true) -> HTTP_SCHEME.length
                else -> return null
            }
        val afterScheme = trimmed.substring(schemeEnd)
        val slash = afterScheme.indexOf('/')
        if (slash <= 0) return null
        val host = afterScheme.substring(0, slash).substringBefore('@').substringBefore(':')
        if (host.isBlank()) return null
        val rest = afterScheme.substring(slash).substringBefore('#')
        val queryIndex = rest.indexOf('?')
        val path = (if (queryIndex >= 0) rest.substring(0, queryIndex) else rest).trimEnd('/')
        val query = if (queryIndex >= 0) rest.substring(queryIndex + 1) else null
        return SplitUrl(host, path, query)
    }

    private fun extractHttpUrls(text: String): List<String> {
        val out = ArrayList<String>()
        var index = 0
        while (index < text.length) {
            val httpAt = text.indexOf(HTTP_SCHEME, index, ignoreCase = true)
            val httpsAt = text.indexOf(HTTPS_SCHEME, index, ignoreCase = true)
            val start =
                when {
                    httpAt < 0 -> httpsAt
                    httpsAt < 0 -> httpAt
                    else -> minOf(httpAt, httpsAt)
                }
            if (start < 0) break
            var end = start
            while (end < text.length && !isUrlStopChar(text[end])) end++
            val raw = trimTrailingPunctuation(text.substring(start, end))
            if (raw.length > HTTPS_SCHEME.length) out.add(raw)
            index = maxOf(end, start + 1)
        }
        return out
    }

    private fun isUrlStopChar(ch: Char): Boolean =
        ch.isWhitespace() || ch == '"' || ch == '\'' || ch == '<' || ch == '>' || ch == ']' || ch == '}'

    private fun trimTrailingPunctuation(url: String): String {
        var end = url.length
        while (end > 0) {
            val ch = url[end - 1]
            val drop =
                when (ch) {
                    '.', ',', ';', '!', '?', ':' -> true
                    ')' -> url.substring(0, end).count { it == ')' } > url.substring(0, end).count { it == '(' }
                    else -> false
                }
            if (!drop) break
            end--
        }
        return url.substring(0, end)
    }
}
