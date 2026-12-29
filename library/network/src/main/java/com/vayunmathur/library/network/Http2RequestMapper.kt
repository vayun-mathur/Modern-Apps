package com.vayunmathur.library.network

import java.io.IOException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URI
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Pure request/response mapping helpers shared by [PooledHttpEngine]: URL normalization,
 * origin parsing, redirect rules, deadline budgeting, HTTP/2 pseudo-header assembly, and
 * standard status reason phrases.
 */
internal object Http2RequestMapper {
    private const val STATUS_NO_CONTENT = 204
    private const val DEFAULT_HTTPS_PORT = 443
    private const val DEFAULT_HTTP_PORT = 80
    private const val WS_PREFIX_LEN = 3
    private const val WSS_PREFIX_LEN = 4
    private const val PSEUDO_HEADER_CAPACITY = 6

    /** HTTP/1.1 connection-specific headers forbidden on HTTP/2 (RFC 9113 section 8.2.2). */
    private val H2_FORBIDDEN_HEADERS =
        setOf(
            "connection",
            "keep-alive",
            "proxy-connection",
            "transfer-encoding",
            "upgrade",
            "host",
        )

    val BODY_HEADERS: Set<String> =
        setOf("content-type", "content-length", "content-encoding", "transfer-encoding")

    val BLOCKED_SCHEMES: Set<String> =
        setOf("file", "jar", "ftp", "gopher", "mailto", "data", "content")

    private val REASON_PHRASES: Map<Int, String> =
        mapOf(
            HttpURLConnection.HTTP_OK to "OK",
            HttpURLConnection.HTTP_CREATED to "Created",
            HttpURLConnection.HTTP_NO_CONTENT to "No Content",
            HttpURLConnection.HTTP_PARTIAL to "Partial Content",
            HttpURLConnection.HTTP_MOVED_PERM to "Moved Permanently",
            HttpURLConnection.HTTP_MOVED_TEMP to "Found",
            HttpURLConnection.HTTP_SEE_OTHER to "See Other",
            HttpURLConnection.HTTP_NOT_MODIFIED to "Not Modified",
            HttpURLConnection.HTTP_BAD_REQUEST to "Bad Request",
            HttpURLConnection.HTTP_UNAUTHORIZED to "Unauthorized",
            HttpURLConnection.HTTP_FORBIDDEN to "Forbidden",
            HttpURLConnection.HTTP_NOT_FOUND to "Not Found",
            HttpURLConnection.HTTP_INTERNAL_ERROR to "Internal Server Error",
            HttpURLConnection.HTTP_BAD_GATEWAY to "Bad Gateway",
            HttpURLConnection.HTTP_UNAVAILABLE to "Service Unavailable",
        )

    fun buildH2RequestHeaders(
        parsed: URL,
        host: String,
        port: Int,
        method: String,
        headers: List<Pair<String, String>>,
        bodyBytes: ByteArray?,
    ): List<HpackHeader> {
        val authority = if (port == DEFAULT_HTTPS_PORT) host else "$host:$port"
        val rawPath = parsed.path.ifEmpty { "/" }
        val pathWithQuery = if (parsed.query != null) "$rawPath?${parsed.query}" else rawPath
        val out = ArrayList<HpackHeader>(headers.size + PSEUDO_HEADER_CAPACITY)
        out += HpackHeader(":method", method)
        out += HpackHeader(":scheme", "https")
        out += HpackHeader(":authority", authority)
        out += HpackHeader(":path", pathWithQuery)

        val filtered = headers.filter { (name, value) -> isAllowedH2Header(name.lowercase(), value) }
        val lowerNames = HashSet<String>(filtered.size)
        for ((name, value) in filtered) {
            val lower = name.lowercase()
            lowerNames += lower
            out += HpackHeader(lower, value)
        }
        if ("accept-encoding" !in lowerNames && "range" !in lowerNames) {
            out += HpackHeader("accept-encoding", "gzip")
        }
        if ("content-length" !in lowerNames && bodyBytes != null) {
            out += HpackHeader("content-length", bodyBytes.size.toString())
        }
        return out
    }

    private fun isAllowedH2Header(
        lowerName: String,
        value: String,
    ): Boolean {
        if (lowerName in H2_FORBIDDEN_HEADERS) return false
        return lowerName != "te" || value.equals("trailers", ignoreCase = true)
    }

    fun normalizeScheme(url: String): String =
        when {
            url.startsWith("ws:", ignoreCase = true) -> "http:${url.substring(WS_PREFIX_LEN)}"
            url.startsWith("wss:", ignoreCase = true) -> "https:${url.substring(WSS_PREFIX_LEN)}"
            else -> url
        }

    fun parseOrigin(url: String): PooledHttpEngine.InitialOrigin? =
        try {
            val u = URI(url).toURL()
            val scheme = u.protocol.lowercase()
            PooledHttpEngine.InitialOrigin(scheme, u.host.lowercase(), resolvePort(u, scheme))
        } catch (_: MalformedURLException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    fun resolvePort(
        url: URL,
        scheme: String,
    ): Int {
        if (url.port != -1) return url.port
        return if (scheme == "https") DEFAULT_HTTPS_PORT else DEFAULT_HTTP_PORT
    }

    fun resolveRedirectUrl(
        currentUrl: String,
        location: String,
    ): String = URL(URL(currentUrl), location).toString()

    fun shouldDropBodyOnRedirect(
        status: Int,
        method: String,
    ): Boolean =
        status == HttpUrlEngine.STATUS_SEE_OTHER ||
            (
                (status == HttpURLConnection.HTTP_MOVED_PERM || status == HttpURLConnection.HTTP_MOVED_TEMP) &&
                    method.equals("POST", ignoreCase = true)
            )

    fun remainingDeadlineMs(
        deadlineNanos: Long?,
        url: String,
    ): Long? {
        if (deadlineNanos == null) return null
        val leftMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
        if (leftMs <= 0L) throw IOException("Call timed out for $url")
        return leftMs
    }

    fun effectiveTimeoutMs(
        baseMs: Long,
        deadlineNanos: Long?,
        url: String,
    ): Long {
        val remaining = remainingDeadlineMs(deadlineNanos, url) ?: return baseMs
        return minOf(baseMs, remaining)
    }

    fun hasBody(status: Int): Boolean = status != STATUS_NO_CONTENT && status != HttpUrlEngine.STATUS_NOT_MODIFIED

    fun reasonPhrase(status: Int): String = REASON_PHRASES[status].orEmpty()
}
