package com.vayunmathur.library.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Shared pure-Kotlin pooled HTTP/2 engine behind [NetworkClient.execute],
 * [NetworkClient.performRequest], [NetworkClient.performRequestBytes],
 * [NetworkClient.performRequestBytesFull], [NetworkClient.callJson], and [NetworkClient.getJson].
 *
 * Negotiates HTTP/2 via TLS ALPN (`"h2"`, `"http/1.1"`) and multiplexes concurrent streams over
 * pooled [Http2Connection] sockets with RFC 7541 HPACK + RFC 9113 flow control. Cleartext
 * `http://`, proxied calls, and servers negotiating `"http/1.1"` delegate seamlessly per hop to
 * [HttpUrlEngine] while preserving [MAX_REQUESTS_PER_HOST] concurrency limiting, redirect
 * following with stateless [RedirectCredentialPolicy] (`InitialOrigin.crossedOrigin` latch),
 * decompression, and `maxBodyBytes` caps.
 */
internal object PooledHttpEngine {
    /**
     * Per-host concurrency (`20`): enough that tile waves and parallel API fetches overlap instead
     * of serialising.
     */
    const val MAX_REQUESTS_PER_HOST = 20

    init {
        if (System.getProperty("http.maxConnections") == null) {
            System.setProperty("http.maxConnections", MAX_REQUESTS_PER_HOST.toString())
        }
    }

    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val READ_TIMEOUT_MS = 30_000L
    private const val KEEP_ALIVE_MINUTES = 1L
    private const val MAX_IDLE_CONNECTIONS = 10
    private const val MAX_REDIRECTS = 20

    /** Initial origin attached to a call and carried across all redirect hops. */
    internal data class InitialOrigin(
        val scheme: String,
        val host: String,
        val port: Int,
    ) {
        /** Latches true once any redirect hop leaves the initial origin (blocks A -> B -> A leaks). */
        @Volatile
        var crossedOrigin: Boolean = false
    }

    /**
     * Shared stateless redirect credential policy used by both redirect-following and
     * redirect-suppressing [PooledClient] instances.
     */
    internal object RedirectCredentialPolicy {
        fun sanitize(
            headers: List<Pair<String, String>>,
            initial: InitialOrigin?,
            target: InitialOrigin?,
            stripBodyHeaders: Boolean,
        ): List<Pair<String, String>> {
            val sameOrigin = initial != null && target != null && !initial.crossedOrigin && initial == target
            if (!sameOrigin) {
                initial?.crossedOrigin = true
            }
            if (sameOrigin && !stripBodyHeaders) return headers
            return headers.filter { (name, _) ->
                val lower = name.lowercase()
                (sameOrigin || lower !in HttpUrlEngine.CREDENTIAL_HEADERS) &&
                    (!stripBodyHeaders || lower !in Http2RequestMapper.BODY_HEADERS)
            }
        }
    }

    /**
     * Cached pooled-engine handle for a `(trustState, followRedirects)` configuration. Rebuilt
     * automatically whenever [NetworkClient.init] changes the active trust bundle.
     */
    internal class PooledClient(
        val sslSocketFactory: SSLSocketFactory,
        val trustManager: X509TrustManager?,
        val useSystemTrust: Boolean,
        val followRedirects: Boolean,
        val redirectPolicy: RedirectCredentialPolicy,
    )

    private data class RequestSpec(
        val url: String,
        val method: String,
        val headers: Map<String, *>,
        val body: Any?,
        val followRedirects: Boolean,
        val connectTimeoutMs: Long?,
        val readTimeoutMs: Long?,
        val useSystemTrust: Boolean,
        val callTimeoutMs: Long?,
    )

    private data class HopSpec(
        val pooled: PooledClient,
        val url: String,
        val method: String,
        val headers: List<Pair<String, String>>,
        val bodyBytes: ByteArray?,
        val connectTimeoutMs: Long?,
        val readTimeoutMs: Long?,
        val deadlineNanos: Long?,
    )

    private class HopResponse(
        val status: Int,
        val statusMessage: String,
        val headers: Map<String, List<String>>,
        val finalUrl: String,
        val stream: InputStream?,
        val contentLength: Long?,
        val contentEncoding: String?,
        val alreadyDecompressed: Boolean,
        val trailers: () -> Map<String, List<String>> = { emptyMap() },
        private val closer: () -> Unit,
    ) : Closeable {
        fun header(name: String): String? =
            headers.entries
                .firstOrNull { it.key.equals(name, ignoreCase = true) }
                ?.value
                ?.firstOrNull()

        override fun close() {
            closer()
        }
    }

    /** Set when a routed [NetworkClient] call runs here; cleared by [markFallbackUsed]. */
    @Volatile
    var lastUsedPooled = false
        private set

    /** Kill-switch: true routes eligible [NetworkClient] calls here, false uses [HttpUrlEngine]. */
    @Suppress("ktlint:standard:property-naming")
    @Volatile
    var USE_POOLED_ENGINE = true

    private val lock = Any()
    private val connectionPool =
        Http2ConnectionPool(
            maxIdleConnections = MAX_IDLE_CONNECTIONS,
            keepAliveMs = TimeUnit.MINUTES.toMillis(KEEP_ALIVE_MINUTES),
        )
    private val hostSemaphores = ConcurrentHashMap<String, Semaphore>()

    private class ClientSlot {
        @Volatile
        var cached: PooledClient? = null
        var factory: SSLSocketFactory? = null
        var manager: X509TrustManager? = null
        var systemTrust: Boolean = false

        fun matches(
            f: SSLSocketFactory?,
            m: X509TrustManager?,
            sys: Boolean,
        ): Boolean = cached != null && f === factory && m === manager && sys == systemTrust

        fun clear() {
            cached = null
            factory = null
            manager = null
            systemTrust = false
        }
    }

    private val redirectSlot = ClientSlot()
    private val noRedirectSlot = ClientSlot()

    internal fun markFallbackUsed() {
        lastUsedPooled = false
    }

    /**
     * Whether this engine can serve a call with [explicitFactory]: only when it is null (use the
     * client's trust) AND, when using default trust, no bare factory without its manager was
     * installed via `initWithFactory`. Never triggers lazy trust resolution on the caller thread.
     */
    fun canServe(
        explicitFactory: SSLSocketFactory?,
        useSystemTrust: Boolean = false,
    ): Boolean {
        if (explicitFactory != null) return false
        return useSystemTrust || !NetworkClient.hasBareDefaultFactory
    }

    suspend fun execute(
        url: String,
        method: String,
        headers: Map<String, *>,
        body: Any?,
        followRedirects: Boolean,
        connectTimeoutMs: Long?,
        readTimeoutMs: Long? = connectTimeoutMs,
        useSystemTrust: Boolean,
        callTimeoutMs: Long? = null,
        maxBodyBytes: Long? = null,
    ): RawResponse =
        withContext(Dispatchers.IO) {
            val spec =
                RequestSpec(
                    url,
                    method,
                    headers,
                    body,
                    followRedirects,
                    connectTimeoutMs,
                    readTimeoutMs,
                    useSystemTrust,
                    callTimeoutMs,
                )
            executeHopChain(spec).use { response ->
                val encoding = if (response.alreadyDecompressed) null else response.contentEncoding
                val bytes =
                    readPooledBody(
                        stream = response.stream,
                        url = response.finalUrl,
                        maxBytes = maxBodyBytes ?: HttpUrlEngine.MAX_BODY_BYTES,
                        contentEncoding = encoding,
                        contentLength = response.contentLength,
                    )
                lastUsedPooled = true
                RawResponse(
                    response.status,
                    response.statusMessage,
                    bytes,
                    response.headers,
                    response.finalUrl,
                    response.trailers(),
                )
            }
        }

    /** Buffered text request decoded as UTF-8 on `Dispatchers.IO` under [maxBodyBytes]. */
    suspend fun executeText(
        url: String,
        method: String,
        headers: Map<String, *>,
        body: Any?,
        followRedirects: Boolean = true,
        useSystemTrust: Boolean = false,
        maxBodyBytes: Long = HttpUrlEngine.MAX_TEXT_BODY_BYTES,
    ): SimpleResponse =
        withContext(Dispatchers.IO) {
            val spec = RequestSpec(url, method, headers, body, followRedirects, null, null, useSystemTrust, null)
            executeHopChain(spec).use { response ->
                val encoding = if (response.alreadyDecompressed) null else response.contentEncoding
                val bytes =
                    readPooledBody(
                        stream = response.stream,
                        url = response.finalUrl,
                        maxBytes = maxBodyBytes,
                        contentEncoding = encoding,
                        contentLength = response.contentLength,
                    )
                lastUsedPooled = true
                SimpleResponse(
                    response.status,
                    response.statusMessage,
                    bytes.toString(Charsets.UTF_8),
                    response.headers,
                    response.finalUrl,
                )
            }
        }

    /**
     * Streams a response body directly off the HTTP/2 stream (or fallback stream) on
     * `Dispatchers.IO` (decompressing any remaining `Content-Encoding`) and closes the response
     * when [block] ends.
     */
    suspend fun <R> openAndUse(
        url: String,
        method: String,
        headers: Map<String, *>,
        body: Any?,
        followRedirects: Boolean = true,
        useSystemTrust: Boolean = false,
        block: (status: Int, finalUrl: String, stream: InputStream) -> R,
    ): R =
        withContext(Dispatchers.IO) {
            val spec = RequestSpec(url, method, headers, body, followRedirects, null, null, useSystemTrust, null)
            executeHopChain(spec).use { response ->
                val stream = openDecompressedStream(response)
                lastUsedPooled = true
                stream.use { block(response.status, response.finalUrl, it) }
            }
        }

    private fun openDecompressedStream(response: HopResponse): InputStream {
        val raw = response.stream ?: return ByteArrayInputStream(ByteArray(0))
        val encoding = if (response.alreadyDecompressed) null else response.contentEncoding
        if (encoding.isNullOrBlank() || response.contentLength == 0L || !Http2RequestMapper.hasBody(response.status)) {
            return raw
        }
        return HttpUrlEngine.decompressStream(encoding, raw)
    }

    /**
     * Drains [stream] under [maxBytes] as bytes arrive (via [HttpUrlEngine.drainFully]) so a lying
     * or absent Content-Length cannot defeat the cap. Decompresses [contentEncoding] when present.
     */
    internal fun readPooledBody(
        stream: InputStream?,
        url: String,
        maxBytes: Long = HttpUrlEngine.MAX_BODY_BYTES,
        contentEncoding: String? = null,
        contentLength: Long? = null,
    ): ByteArray {
        if (stream == null) return ByteArray(0)
        return try {
            val effective =
                if (contentEncoding.isNullOrBlank() || contentLength == 0L) {
                    stream
                } else {
                    HttpUrlEngine.decompressStream(contentEncoding, stream)
                }
            effective.use {
                HttpUrlEngine.drainFully(it, contentLength, contentEncoding.isNullOrBlank(), maxBytes)
            }
        } catch (e: HttpUrlEngine.BodyTooLargeException) {
            ioError("Response body from $url exceeds ${e.maxBytes} bytes after ${e.bytesRead} bytes", e)
        } catch (e: HttpUrlEngine.BodyReadException) {
            ioError("Failed to read response body from $url after ${e.bytesRead} bytes", e)
        } catch (e: IOException) {
            ioError("Failed to read response body from $url", e)
        }
    }

    private suspend fun executeHopChain(spec: RequestSpec): HopResponse {
        val pooled = clientFor(spec.useSystemTrust, spec.followRedirects)
        val deadlineNanos =
            spec.callTimeoutMs?.let { System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(it) }
        var currentUrl = Http2RequestMapper.normalizeScheme(spec.url)
        val initialOrigin = Http2RequestMapper.parseOrigin(currentUrl)
        var currentMethod = spec.method.uppercase()
        var currentHeaders = HttpUrlEngine.collapsedHeaders(spec.headers)
        var currentBody = HttpUrlEngine.toBodyBytes(spec.body)
        var redirects = 0

        while (true) {
            currentHeaders =
                pooled.redirectPolicy.sanitize(
                    headers = currentHeaders,
                    initial = initialOrigin,
                    target = Http2RequestMapper.parseOrigin(currentUrl),
                    stripBodyHeaders = false,
                )
            val hop =
                HopSpec(
                    pooled,
                    currentUrl,
                    currentMethod,
                    currentHeaders,
                    currentBody,
                    spec.connectTimeoutMs,
                    spec.readTimeoutMs,
                    deadlineNanos,
                )
            val response = executeSingleHopWithLimit(hop)
            val location = nextRedirectLocation(response, spec.followRedirects, redirects) ?: return response

            val nextUrl = Http2RequestMapper.resolveRedirectUrl(currentUrl, location)
            val dropBody = Http2RequestMapper.shouldDropBodyOnRedirect(response.status, currentMethod)
            response.close()
            currentHeaders =
                pooled.redirectPolicy.sanitize(
                    headers = currentHeaders,
                    initial = initialOrigin,
                    target = Http2RequestMapper.parseOrigin(nextUrl),
                    stripBodyHeaders = dropBody,
                )
            if (dropBody) {
                currentMethod = "GET"
                currentBody = null
            }
            currentUrl = nextUrl
            redirects++
        }
    }

    private suspend fun executeSingleHopWithLimit(hop: HopSpec): HopResponse {
        val parsed = URL(hop.url)
        val scheme = parsed.protocol.lowercase()
        if (scheme in Http2RequestMapper.BLOCKED_SCHEMES || (scheme != "http" && scheme != "https")) {
            ioError("Unsupported URL scheme: ${parsed.protocol}")
        }
        val host = parsed.host.lowercase()
        val port = Http2RequestMapper.resolvePort(parsed, scheme)
        val sem = hostSemaphores.getOrPut("$host:$port") { Semaphore(MAX_REQUESTS_PER_HOST, true) }
        acquirePermit(sem, hop.deadlineNanos, hop.url)
        var released = false
        val releaseOnce = {
            if (!released) {
                released = true
                sem.release()
            }
        }
        return try {
            val response =
                if (scheme == "https") {
                    tryHttp2OrFallback(hop, parsed, host, port)
                } else {
                    executeViaHttpUrlEngine(hop)
                }
            wrapWithRelease(response, releaseOnce)
        } catch (expected: Throwable) {
            releaseOnce()
            throw expected
        }
    }

    private fun wrapWithRelease(
        response: HopResponse,
        releaseOnce: () -> Unit,
    ): HopResponse =
        HopResponse(
            status = response.status,
            statusMessage = response.statusMessage,
            headers = response.headers,
            finalUrl = response.finalUrl,
            stream = response.stream,
            contentLength = response.contentLength,
            contentEncoding = response.contentEncoding,
            alreadyDecompressed = response.alreadyDecompressed,
            trailers = response.trailers,
            closer = {
                try {
                    response.close()
                } finally {
                    releaseOnce()
                }
            },
        )

    private suspend fun tryHttp2OrFallback(
        hop: HopSpec,
        parsed: URL,
        host: String,
        port: Int,
    ): HopResponse {
        val poolKey = Http2PoolKey(host, port, hop.pooled.useSystemTrust, hop.pooled.sslSocketFactory)
        val effConnect =
            Http2RequestMapper.effectiveTimeoutMs(
                hop.connectTimeoutMs ?: CONNECT_TIMEOUT_MS,
                hop.deadlineNanos,
                hop.url,
            )
        val effRead =
            Http2RequestMapper.effectiveTimeoutMs(hop.readTimeoutMs ?: READ_TIMEOUT_MS, hop.deadlineNanos, hop.url)

        for (attempt in 0..1) {
            val conn = connectionPool.acquire(poolKey, effConnect.toInt()) ?: return executeViaHttpUrlEngine(hop)
            val h2Headers =
                Http2RequestMapper.buildH2RequestHeaders(parsed, host, port, hop.method, hop.headers, hop.bodyBytes)
            try {
                return openH2StreamResponse(conn, h2Headers, hop, effRead)
            } catch (e: Http2GoAwayException) {
                if (attempt == 1) throw e
            }
        }
        ioError("HTTP/2 request failed after GOAWAY retry for $parsed")
    }

    private fun openH2StreamResponse(
        conn: Http2Connection,
        h2Headers: List<HpackHeader>,
        hop: HopSpec,
        effRead: Long,
    ): HopResponse {
        val stream = conn.startStream(h2Headers, hop.bodyBytes, effRead, hop.deadlineNanos)
        val head =
            try {
                stream.awaitHeaders()
            } catch (e: IOException) {
                stream.close()
                throw e
            }
        val contentLength =
            head.headers.entries
                .firstOrNull { it.key.equals("content-length", ignoreCase = true) }
                ?.value
                ?.firstOrNull()
                ?.toLongOrNull()
        val contentEncoding =
            head.headers.entries
                .firstOrNull { it.key.equals("content-encoding", ignoreCase = true) }
                ?.value
                ?.firstOrNull()
        val streamBody =
            if (hop.method == "HEAD" || !Http2RequestMapper.hasBody(head.status)) null else stream.inputStream
        return HopResponse(
            status = head.status,
            statusMessage = Http2RequestMapper.reasonPhrase(head.status),
            headers = head.headers,
            finalUrl = hop.url,
            stream = streamBody,
            contentLength = contentLength,
            contentEncoding = contentEncoding,
            alreadyDecompressed = false,
            trailers = { stream.trailersSnapshot() },
            closer = { stream.close() },
        )
    }

    private suspend fun executeViaHttpUrlEngine(hop: HopSpec): HopResponse {
        val headerMap = LinkedHashMap<String, MutableList<String>>()
        for ((k, v) in hop.headers) {
            headerMap.getOrPut(k) { mutableListOf() }.add(v)
        }
        val remainingMs = Http2RequestMapper.remainingDeadlineMs(hop.deadlineNanos, hop.url)
        val effConnect =
            remainingMs?.let { minOf(hop.connectTimeoutMs ?: CONNECT_TIMEOUT_MS, it) }
                ?: (hop.connectTimeoutMs ?: CONNECT_TIMEOUT_MS)
        val effRead =
            remainingMs?.let { minOf(hop.readTimeoutMs ?: READ_TIMEOUT_MS, it) }
                ?: (hop.readTimeoutMs ?: READ_TIMEOUT_MS)
        val open =
            HttpUrlEngine.openResponse(
                url = hop.url,
                method = hop.method,
                headers = headerMap,
                bodyBytes = hop.bodyBytes,
                followRedirects = false,
                connectTimeoutMs = effConnect,
                readTimeoutMs = effRead,
                sslSocketFactory = if (hop.pooled.useSystemTrust) null else hop.pooled.sslSocketFactory,
                wrapConnectErrors = true,
                callTimeoutMs = remainingMs,
                useSystemTrust = hop.pooled.useSystemTrust,
            )
        return HopResponse(
            status = open.status,
            statusMessage = open.statusMessage,
            headers = open.headers,
            finalUrl = open.finalUrl,
            stream = if (open.hasStream) open.stream else null,
            contentLength = if (open.isIdentityEncoding) open.contentLength else null,
            contentEncoding = null,
            alreadyDecompressed = true,
            closer = { open.close() },
        )
    }

    private fun acquirePermit(
        sem: Semaphore,
        deadlineNanos: Long?,
        url: String,
    ) {
        try {
            if (deadlineNanos == null) {
                sem.acquire()
                return
            }
            val remaining = deadlineNanos - System.nanoTime()
            if (remaining <= 0L || !sem.tryAcquire(remaining, TimeUnit.NANOSECONDS)) {
                ioError("Call timed out waiting for host concurrency slot for $url")
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            ioError("Interrupted waiting for host concurrency slot for $url", e)
        }
    }

    private fun nextRedirectLocation(
        response: HopResponse,
        followRedirects: Boolean,
        redirects: Int,
    ): String? {
        if (!followRedirects) return null
        if (response.status !in HttpUrlEngine.REDIRECT_STATUS_MIN..HttpUrlEngine.REDIRECT_STATUS_MAX) return null
        if (response.status == HttpUrlEngine.STATUS_NOT_MODIFIED) return null
        if (redirects >= MAX_REDIRECTS) return null
        return response.header("Location")
    }

    /**
     * The shared [PooledClient] for [useSystemTrust] and [followRedirects], rebuilding and
     * evicting stale pooled connections when [NetworkClient.init] changed the trust state
     * underneath it. Resolves any pending lazy trust bundle on the calling thread (`Dispatchers.IO`).
     */
    internal fun clientFor(
        useSystemTrust: Boolean,
        followRedirects: Boolean,
    ): PooledClient {
        val (factory, manager) =
            if (useSystemTrust) null to null else NetworkClient.resolveDefaultTrust()
        val slot = if (followRedirects) redirectSlot else noRedirectSlot
        var shouldEvict = false
        val result =
            synchronized(lock) {
                val existing = slot.cached
                if (existing != null && slot.matches(factory, manager, useSystemTrust)) {
                    return existing
                }
                if (existing != null) shouldEvict = true
                buildClient(factory, manager, useSystemTrust, followRedirects).also {
                    slot.cached = it
                    slot.factory = factory
                    slot.manager = manager
                    slot.systemTrust = useSystemTrust
                }
            }
        if (shouldEvict) connectionPool.evictAll()
        return result
    }

    private fun buildClient(
        factory: SSLSocketFactory?,
        manager: X509TrustManager?,
        useSystemTrust: Boolean,
        followRedirects: Boolean,
    ): PooledClient =
        PooledClient(
            sslSocketFactory = factory ?: (SSLSocketFactory.getDefault() as SSLSocketFactory),
            trustManager = manager,
            useSystemTrust = useSystemTrust,
            followRedirects = followRedirects,
            redirectPolicy = RedirectCredentialPolicy,
        )

    private fun ioError(
        message: String,
        cause: Throwable? = null,
    ): Nothing = throw IOException(message, cause)

    /** Tears down pooled HTTP/2 sockets when the trust bundle changes. */
    internal fun resetForTrustChange() {
        synchronized(lock) {
            redirectSlot.clear()
            noRedirectSlot.clear()
        }
        connectionPool.evictAll()
    }

    /** Test seam: drop cached clients and evict all pooled connections. */
    internal fun resetForTests() {
        resetForTrustChange()
        hostSemaphores.clear()
        lastUsedPooled = false
    }
}
