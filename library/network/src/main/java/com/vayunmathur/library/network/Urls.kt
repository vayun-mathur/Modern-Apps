package com.vayunmathur.library.network

import java.net.URI
import java.net.URLEncoder

/**
 * Minimal URL helpers – enough to build query strings and inspect hosts
 * without pulling in a URL-builder dependency.
 */
object Urls {
    /** Host of [url], or "" if it can't be parsed. */
    fun host(url: String): String = runCatching { URI(url).host }.getOrNull().orEmpty()

    /**
     * Append [params] as query parameters, form-encoding keys and values.
     * The existing query string is left byte-for-byte intact — callers that
     * hand-encode parts of a URL keep their encoding.
     */
    fun appendQuery(
        url: String,
        params: Map<String, String>,
    ): String {
        if (params.isEmpty()) return url
        // Query parameters live before the fragment: appended after '#'
        // they would become part of the fragment and never reach a server,
        // and a '?' inside the fragment is not a query separator either.
        val hash = url.indexOf('#')
        val base = if (hash >= 0) url.substring(0, hash) else url
        val fragment = if (hash >= 0) url.substring(hash) else ""
        val sb = StringBuilder(base)
        // Whether a separator is still owed before the next parameter.
        var needSeparator = base.endsWith('?') || base.endsWith('&')
        if (!needSeparator) sb.append(if (base.contains('?')) '&' else '?')
        needSeparator = false
        for ((k, v) in params) {
            if (needSeparator) sb.append('&')
            needSeparator = true
            sb.append(encode(k)).append('=').append(encode(v))
        }
        sb.append(fragment)
        return sb.toString()
    }

    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")
}
