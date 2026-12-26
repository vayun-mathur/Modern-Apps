package com.vayunmathur.news.network

import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.RawResponse
import com.vayunmathur.library.network.StaticMirror
import com.vayunmathur.news.domain.ArticleExtractor
import com.vayunmathur.news.domain.HtmlEntities
import com.vayunmathur.news.domain.isHttpUrl
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * The news app's single networking entry point. Owns the client, the
 * standard non-identifying browser request headers publisher CDNs expect,
 * redirect + per-request session-cookie handling, charset-aware HTML decoding,
 * and status mapping.
 *
 * Feed path is the server's static copy of the feed on R2 — the compact
 * binary [STATIC_FEED_BIN_URL] (`https://static.maproj.org/news/v2/news.bin`,
 * preferred) and the JSON snapshot [STATIC_FEED_URL]
 * (`https://static.maproj.org/news/v1/news.json`, fallback), republished by
 * the server on every 12-minute refresh and read through [StaticMirror].
 * There is no origin fallback: the origin serves nothing for news. When both
 * static copies are missing, failing, or older than [STATIC_MAX_AGE_MS],
 * refresh fails cleanly and the Room-cached feed stays visible. Article
 * bodies still fetch publisher URLs directly on-device.
 *
 * Trust stays SYSTEM (initialised in MainActivity), not FIRST_PARTY:
 * FIRST_PARTY pins only cover api.maproj.org and would break every
 * publisher fetch, while SYSTEM (platform roots) covers
 * static.maproj.org and the publisher hosts.
 */
object Networking {
    /** The server's JSON feed snapshot on R2 (fallback to [STATIC_FEED_BIN_URL]); key `news/v1/news.json`. */
    const val STATIC_FEED_URL = "${StaticMirror.BASE}/news/v1/news.json"

    /** Compact binary feed (preferred; JSON above is the fallback). */
    const val STATIC_FEED_BIN_URL = "${StaticMirror.BASE}/news/v2/news.bin"

    /**
     * Maximum accepted age for static feed snapshots (refresh is every 12 min;
     * five missed refresh cycles of slack). Older copies are treated as
     * unavailable so refresh reports failure while keeping the cached feed visible.
     */
    const val STATIC_MAX_AGE_MS = 60L * 60 * 1000

    private val headers =
        mapOf(
            "User-Agent" to
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language" to "en-US,en;q=0.9",
            "Accept-Encoding" to "gzip, deflate, br",
        )

    /**
     * The merged server feed as text: the R2 static copy only, fresh
     * within [STATIC_MAX_AGE_MS]. Throws [IOException] when the copy is
     * missing, failing, or stale, so the repository keeps the cached feed
     * visible and reports refresh failure.
     */
    suspend fun fetchServerFeedText(): String {
        val response =
            StaticMirror.getStatic(STATIC_FEED_URL, STATIC_MAX_AGE_MS)
                ?: throw IOException("static news feed unavailable or stale: $STATIC_FEED_URL")
        return response.text
    }

    /** Result of a conditional fetch of the static binary server feed (`news.bin`). */
    sealed interface BinaryFeedFetch {
        /** Server answered `304 Not Modified`; zero body bytes transferred. */
        data class NotModified(
            val etag: String? = null,
            val lastModified: String? = null,
        ) : BinaryFeedFetch

        /** Fresh `2xx` binary payload with its HTTP conditional-GET validators. */
        class Modified(
            val bytes: ByteArray,
            val etag: String? = null,
            val lastModified: String? = null,
        ) : BinaryFeedFetch
    }

    /**
     * The binary feed's raw bytes, fresh within [STATIC_MAX_AGE_MS].
     * Throws [IOException] when the copy is missing, failing, or
     * stale, so the repository falls back to the JSON feed.
     */
    suspend fun fetchServerFeedBytes(): ByteArray {
        val response =
            StaticMirror.getStatic(STATIC_FEED_BIN_URL, STATIC_MAX_AGE_MS)
                ?: throw IOException("static binary news feed unavailable or stale: $STATIC_FEED_BIN_URL")
        return response.bytes
    }

    /**
     * Conditional GET for the binary server feed (`news.bin`), fresh within
     * [STATIC_MAX_AGE_MS]. Sends `If-None-Match` / `If-Modified-Since` when
     * provided and returns [BinaryFeedFetch.NotModified] on `304` without
     * transferring body bytes, or [BinaryFeedFetch.Modified] on `2xx`.
     * Throws [IOException] when the copy is missing, failing, or stale, so
     * the repository falls back to the JSON feed.
     */
    suspend fun fetchServerFeedBytesConditional(
        ifNoneMatch: String? = null,
        ifModifiedSince: String? = null,
    ): BinaryFeedFetch =
        when (
            val result =
                StaticMirror.getStaticIfChanged(
                    staticUrl = STATIC_FEED_BIN_URL,
                    ifNoneMatch = ifNoneMatch,
                    ifModifiedSince = ifModifiedSince,
                    maxAgeMs = STATIC_MAX_AGE_MS,
                )
        ) {
            is StaticMirror.ConditionalResult.NotModified ->
                BinaryFeedFetch.NotModified(etag = result.etag, lastModified = result.lastModified)
            is StaticMirror.ConditionalResult.Modified ->
                BinaryFeedFetch.Modified(
                    bytes = result.response.bytes,
                    etag = result.response.etag,
                    lastModified = result.response.lastModified,
                )
            StaticMirror.ConditionalResult.Unavailable ->
                throw IOException("static binary news feed unavailable or stale: $STATIC_FEED_BIN_URL")
        }

    /**
     * GET [url] as charset-decoded text; throws [IOException] on transport
     * failure or non-2xx.
     *
     * Follows redirects manually with a scoped in-memory cookie jar (never
     * persisted and never sent across unrelated hosts) so cookie-bounce
     * publisher redirects succeed, retries once on transient 5xx/429/I/O
     * errors, and decodes the response bytes using HTTP `Content-Type`
     * charset -> HTML `<meta charset>` -> UTF-8 / Windows-1252 fallback.
     */
    suspend fun fetchText(url: String): String {
        val trimmed = url.trim()
        if (!isHttpUrl(trimmed) || trimmed.any { it.isISOControl() }) {
            throw IOException("Unsupported URL scheme or control characters")
        }
        var lastError: IOException? = null
        for (attempt in 0..MAX_TRANSIENT_RETRIES) {
            try {
                val response = executeWithSessionRedirects(trimmed)
                if (response.isSuccess) {
                    return HtmlEntities.decodeHtmlBytes(response.bytes, response.header("Content-Type"))
                }
                val retryable = response.status == HTTP_TOO_MANY_REQUESTS || response.status in 500..599
                lastError = IOException("HTTP ${response.status} for $trimmed")
                if (!retryable || attempt == MAX_TRANSIENT_RETRIES) throw lastError
            } catch (e: IOException) {
                lastError = e
                if (attempt == MAX_TRANSIENT_RETRIES) throw e
            }
            delay(RETRY_BACKOFF_MS)
        }
        throw lastError ?: IOException("Failed to fetch $trimmed")
    }

    private suspend fun executeWithSessionRedirects(initialUrl: String): RawResponse {
        var currentUrl = initialUrl
        val cookiesByHost = LinkedHashMap<String, MutableMap<String, String>>()
        for (hop in 0..MAX_REDIRECT_HOPS) {
            val host = hostOf(currentUrl)
            val cookieHeader = buildCookieHeader(cookiesByHost, host)
            val reqHeaders =
                if (cookieHeader != null) {
                    headers + ("Cookie" to cookieHeader)
                } else {
                    headers
                }
            val response =
                NetworkClient.execute(
                    currentUrl,
                    headers = reqHeaders,
                    followRedirects = false,
                    connectTimeoutMs = CONNECT_TIMEOUT_MS,
                    readTimeoutMs = READ_TIMEOUT_MS,
                )
            recordSetCookies(cookiesByHost, host, response.headerValues("Set-Cookie"))
            if (response.status !in REDIRECT_STATUSES || hop == MAX_REDIRECT_HOPS) {
                return response
            }
            val location = response.header("Location") ?: return response
            val nextUrl = ArticleExtractor.resolveUrl(currentUrl, location) ?: return response
            if (!isHttpUrl(nextUrl) || nextUrl.any { it.isISOControl() }) {
                return response
            }
            currentUrl = nextUrl
        }
        throw IOException("Too many redirects for $initialUrl")
    }

    private fun recordSetCookies(
        jar: MutableMap<String, MutableMap<String, String>>,
        requestHost: String,
        setCookies: List<String>,
    ) {
        if (requestHost.isEmpty() || setCookies.isEmpty()) return
        for (raw in setCookies) {
            val parts = raw.split(';')
            val nameValue = parts.firstOrNull()?.trim().orEmpty()
            val eq = nameValue.indexOf('=')
            if (eq <= 0) continue
            val name = nameValue.substring(0, eq).trim()
            val value = nameValue.substring(eq + 1).trim()
            if (name.isEmpty()) continue
            var domain = requestHost
            for (attr in parts.drop(1)) {
                val trimmed = attr.trim()
                if (trimmed.startsWith("domain=", ignoreCase = true)) {
                    val candidate =
                        trimmed
                            .substring(7)
                            .trim()
                            .trimStart('.')
                            .lowercase()
                    if (candidate.isNotEmpty() && domainMatches(requestHost, candidate)) {
                        domain = candidate
                    }
                }
            }
            jar.getOrPut(domain) { LinkedHashMap() }[name] = value
        }
    }

    private fun buildCookieHeader(
        jar: Map<String, Map<String, String>>,
        requestHost: String,
    ): String? {
        if (jar.isEmpty() || requestHost.isEmpty()) return null
        val pairs = ArrayList<String>()
        for ((domain, cookies) in jar) {
            if (domainMatches(requestHost, domain)) {
                for ((k, v) in cookies) pairs += "$k=$v"
            }
        }
        return if (pairs.isEmpty()) null else pairs.joinToString("; ")
    }

    private fun domainMatches(
        host: String,
        domain: String,
    ): Boolean = host == domain || host.endsWith(".$domain")

    private fun hostOf(url: String): String {
        val afterScheme = url.substringAfter("://", "")
        return afterScheme
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore(':')
            .lowercase()
    }

    private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
    private const val HTTP_TOO_MANY_REQUESTS = 429
    private const val MAX_REDIRECT_HOPS = 8
    private const val MAX_TRANSIENT_RETRIES = 1
    private const val RETRY_BACKOFF_MS = 300L
    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val READ_TIMEOUT_MS = 15_000L
}
