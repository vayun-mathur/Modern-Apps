package com.vayunmathur.library.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Shared pooled HTTP/2 engine behind [NetworkClient.execute], [NetworkClient.performRequest],
 * [NetworkClient.performRequestBytes], [NetworkClient.performRequestBytesFull],
 * [NetworkClient.callJson], and [NetworkClient.getJson].
 *
 * Keeps shared `OkHttpClient` instances (redirect-following and redirect-suppressing) with
 * connection pooling, HTTP/2 multiplexing, `Dispatcher.maxRequestsPerHost = 20`, and one
 * stateless [RedirectCredentialInterceptor] that reads each call's [InitialOrigin] request tag
 * rather than deriving a new client per request.
 *
 * TLS stays inside `:library:network`: the client resolves [NetworkClient]'s lazily-initialized
 * [BundledTrust] pair once per trust state and rebuilds when `init` changes the bundle. Explicit
 * per-call factories and bare `initWithFactory` factories without a trust manager fall back to
 * [HttpUrlEngine].
 */
internal object PooledHttpEngine {
    /**
     * Per-host concurrency (`Dispatcher.maxRequestsPerHost = 20`): enough that tile waves and
     * parallel API fetches overlap instead of serialising.
     */
    const val MAX_REQUESTS_PER_HOST = 20

    private const val CONNECT_TIMEOUT_SECONDS = 10L
    private const val READ_TIMEOUT_SECONDS = 30L
    private const val KEEP_ALIVE_MINUTES = 1L
    private const val MAX_IDLE_CONNECTIONS = 10

    /** HTTP methods for which OkHttp requires a non-null RequestBody even when empty. */
    private val REQUIRES_BODY_METHODS = setOf("POST", "PUT", "PATCH", "PROPPATCH", "REPORT")

    /** Initial origin attached as a [Request] tag and carried across OkHttp redirect follow-ups. */
    internal data class InitialOrigin(
        val scheme: String,
        val host: String,
        val port: Int,
    ) {
        /** Latches true once any redirect hop leaves the initial origin (blocks A -> B -> A leaks). */
        @Volatile
        var crossedOrigin: Boolean = false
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

    @Volatile
    private var client: OkHttpClient? = null

    /** Same, but with redirects disabled for callers that inspect 3xx themselves. */
    @Volatile
    private var noRedirectClient: OkHttpClient? = null

    @Volatile
    private var builtFactory: SSLSocketFactory? = null

    @Volatile
    private var builtManager: X509TrustManager? = null

    @Volatile
    private var builtSystemTrust = false

    @Volatile
    private var builtNoRedirectFactory: SSLSocketFactory? = null

    @Volatile
    private var builtNoRedirectManager: X509TrustManager? = null

    @Volatile
    private var builtNoRedirectSystemTrust = false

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
        if (!useSystemTrust && NetworkClient.hasBareDefaultFactory) {
            return false
        }
        return true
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
            val call =
                prepareCall(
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
            call.execute().use { response ->
                val finalUrl = response.request.url.toString()
                val bytes =
                    readPooledBody(
                        response.body,
                        finalUrl,
                        maxBodyBytes ?: HttpUrlEngine.MAX_BODY_BYTES,
                        contentEncoding = response.header("Content-Encoding"),
                    )
                val respHeaders = extractHeaders(response)
                lastUsedPooled = true
                RawResponse(
                    response.code,
                    response.message,
                    bytes,
                    respHeaders,
                    finalUrl,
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
            val call =
                prepareCall(
                    url,
                    method,
                    headers,
                    body,
                    followRedirects,
                    connectTimeoutMs = null,
                    readTimeoutMs = null,
                    useSystemTrust = useSystemTrust,
                    callTimeoutMs = null,
                )
            call.execute().use { response ->
                val finalUrl = response.request.url.toString()
                val bytes =
                    readPooledBody(
                        response.body,
                        finalUrl,
                        maxBodyBytes,
                        contentEncoding = response.header("Content-Encoding"),
                    )
                val respHeaders = extractHeaders(response)
                lastUsedPooled = true
                SimpleResponse(
                    response.code,
                    response.message,
                    bytes.toString(Charsets.UTF_8),
                    respHeaders,
                    finalUrl,
                )
            }
        }

    /**
     * Streams a response body directly off OkHttp's `ResponseBody.byteStream()` on `Dispatchers.IO`
     * (decompressing any remaining `Content-Encoding`) and closes the response when [block] ends.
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
            val call =
                prepareCall(
                    url,
                    method,
                    headers,
                    body,
                    followRedirects,
                    connectTimeoutMs = null,
                    readTimeoutMs = null,
                    useSystemTrust = useSystemTrust,
                    callTimeoutMs = null,
                )
            call.execute().use { response ->
                val finalUrl = response.request.url.toString()
                val stream = responseStream(response)
                lastUsedPooled = true
                stream.use { block(response.code, finalUrl, it) }
            }
        }

    private fun prepareCall(
        url: String,
        method: String,
        headers: Map<String, *>,
        body: Any?,
        followRedirects: Boolean,
        connectTimeoutMs: Long?,
        readTimeoutMs: Long?,
        useSystemTrust: Boolean,
        callTimeoutMs: Long?,
    ): Call {
        val pooled = clientFor(useSystemTrust, followRedirects)
        val effectiveClient =
            if (readTimeoutMs == null && connectTimeoutMs == null && callTimeoutMs == null) {
                pooled
            } else {
                pooled
                    .newBuilder()
                    .apply {
                        connectTimeoutMs?.let { connectTimeout(it, TimeUnit.MILLISECONDS) }
                        readTimeoutMs?.let { readTimeout(it, TimeUnit.MILLISECONDS) }
                        callTimeoutMs?.let { callTimeout(it, TimeUnit.MILLISECONDS) }
                    }.build()
            }
        val httpUrl = parseHttpUrl(url)
        val initialOrigin =
            InitialOrigin(
                scheme = httpUrl.scheme.lowercase(),
                host = httpUrl.host.lowercase(),
                port = httpUrl.port,
            )
        val bodyBytes = HttpUrlEngine.toBodyBytes(body)
        val builder =
            Request
                .Builder()
                .url(httpUrl)
                .tag(InitialOrigin::class.java, initialOrigin)
        applyHeaders(builder, headers)
        val requestBody =
            bodyBytes?.toRequestBody(null, 0, bodyBytes.size)
                ?: if (method.uppercase() in REQUIRES_BODY_METHODS) {
                    ByteArray(0).toRequestBody(null, 0, 0)
                } else {
                    null
                }
        builder.method(method, requestBody)
        return effectiveClient.newCall(builder.build())
    }

    private fun parseHttpUrl(url: String): HttpUrl {
        val normalized =
            when {
                url.startsWith("ws:", ignoreCase = true) -> "http:${url.substring(3)}"
                url.startsWith("wss:", ignoreCase = true) -> "https:${url.substring(4)}"
                else -> url
            }
        return normalized.toHttpUrl()
    }

    private fun responseStream(response: Response): InputStream {
        val body = response.body ?: return ByteArrayInputStream(ByteArray(0))
        val raw = body.byteStream()
        val encoding = response.header("Content-Encoding")
        if (encoding.isNullOrBlank() || body.contentLength() == 0L) return raw
        return HttpUrlEngine.decompressStream(encoding, raw)
    }

    private fun extractHeaders(response: Response): Map<String, List<String>> {
        val respHeaders = mutableMapOf<String, List<String>>()
        for (name in response.headers.names()) {
            respHeaders[name] = response.headers.values(name)
        }
        return respHeaders
    }

    /**
     * Streams a pooled body under [maxBytes] instead of OkHttp's unbounded `bytes()`: the cap is
     * counted as bytes arrive (via [HttpUrlEngine.drainFully]), so a lying or absent
     * Content-Length cannot defeat it. When [contentEncoding] is still present on the response
     * (explicit `Accept-Encoding` or `br`/`deflate`), the stream is decompressed before draining.
     */
    internal fun readPooledBody(
        body: okhttp3.ResponseBody?,
        url: String,
        maxBytes: Long = HttpUrlEngine.MAX_BODY_BYTES,
        contentEncoding: String? = null,
    ): ByteArray {
        if (body == null) return ByteArray(0)
        return try {
            val raw = body.byteStream()
            val stream =
                if (contentEncoding.isNullOrBlank() || body.contentLength() == 0L) {
                    raw
                } else {
                    HttpUrlEngine.decompressStream(contentEncoding, raw)
                }
            stream.use {
                HttpUrlEngine.drainFully(it, null, false, maxBytes)
            }
        } catch (e: HttpUrlEngine.BodyTooLargeException) {
            throw IOException(
                "Response body from $url exceeds ${e.maxBytes} bytes after ${e.bytesRead} bytes",
                e,
            )
        } catch (e: HttpUrlEngine.BodyReadException) {
            throw IOException("Failed to read response body from $url after ${e.bytesRead} bytes", e)
        } catch (e: IOException) {
            throw IOException("Failed to read response body from $url", e)
        }
    }

    private fun applyHeaders(
        builder: Request.Builder,
        headers: Map<String, *>,
    ) {
        // Same deterministic case-variant collapse as HttpUrlEngine: the
        // first-seen casing wins, values keep encounter order.
        for ((name, value) in HttpUrlEngine.collapsedHeaders(headers)) {
            builder.addHeader(name, value)
        }
    }

    /**
     * Stateless network interceptor installed once on each shared [OkHttpClient]. Strips
     * credential headers whenever a redirect hop's origin differs from the [InitialOrigin] tag
     * attached to the call's initial [Request] (which OkHttp carries onto redirect follow-ups).
     * Missing tag fails closed and strips credentials.
     */
    private object RedirectCredentialInterceptor : okhttp3.Interceptor {
        override fun intercept(chain: okhttp3.Interceptor.Chain): Response {
            val request = chain.request()
            val initial = request.tag(InitialOrigin::class.java)
            val here =
                InitialOrigin(
                    scheme = request.url.scheme.lowercase(),
                    host = request.url.host.lowercase(),
                    port = request.url.port,
                )
            if (initial != null && !initial.crossedOrigin && initial == here) return chain.proceed(request)
            initial?.crossedOrigin = true
            val stripped = request.newBuilder()
            for (name in request.headers.names()) {
                if (name.lowercase() in HttpUrlEngine.CREDENTIAL_HEADERS) {
                    stripped.removeHeader(name)
                }
            }
            return chain.proceed(stripped.build())
        }
    }

    /**
     * The shared client for [useSystemTrust] and [followRedirects], rebuilding when `init`
     * changed the trust state underneath it. Resolves any pending lazy trust bundle on the
     * calling thread (`Dispatchers.IO` for network calls).
     */
    internal fun clientFor(
        useSystemTrust: Boolean,
        followRedirects: Boolean,
    ): OkHttpClient {
        val (factory, manager) =
            if (useSystemTrust) {
                null to null
            } else {
                NetworkClient.resolveDefaultTrust()
            }
        synchronized(lock) {
            if (followRedirects) {
                val current = client
                val trustMatches =
                    factory === builtFactory &&
                        manager === builtManager &&
                        useSystemTrust == builtSystemTrust
                if (current != null && trustMatches) {
                    return current
                }
                val built = buildClient(factory, manager, true)
                client = built
                builtFactory = factory
                builtManager = manager
                builtSystemTrust = useSystemTrust
                return built
            }
            val currentNoRedirect = noRedirectClient
            val noRedirectTrustMatches =
                factory === builtNoRedirectFactory &&
                    manager === builtNoRedirectManager &&
                    useSystemTrust == builtNoRedirectSystemTrust
            if (currentNoRedirect != null && noRedirectTrustMatches) {
                return currentNoRedirect
            }
            val built = buildClient(factory, manager, false)
            noRedirectClient = built
            builtNoRedirectFactory = factory
            builtNoRedirectManager = manager
            builtNoRedirectSystemTrust = useSystemTrust
            return built
        }
    }

    private fun buildClient(
        factory: SSLSocketFactory?,
        manager: X509TrustManager?,
        followRedirects: Boolean,
    ): OkHttpClient {
        val dispatcher =
            Dispatcher().apply {
                maxRequestsPerHost = MAX_REQUESTS_PER_HOST
            }
        val pool = ConnectionPool(MAX_IDLE_CONNECTIONS, KEEP_ALIVE_MINUTES, TimeUnit.MINUTES)
        val builder =
            OkHttpClient
                .Builder()
                .dispatcher(dispatcher)
                .connectionPool(pool)
                .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
                .followRedirects(followRedirects)
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .addNetworkInterceptor(RedirectCredentialInterceptor)
        if (factory != null && manager != null) {
            builder.sslSocketFactory(factory, manager)
        }
        return builder.build()
    }

    /** Test seam: drop the cached client so the next call rebuilds from current trust state. */
    internal fun resetForTests() {
        synchronized(lock) {
            client?.dispatcher?.executorService?.shutdown()
            client?.connectionPool?.evictAll()
            noRedirectClient?.dispatcher?.executorService?.shutdown()
            noRedirectClient?.connectionPool?.evictAll()
            client = null
            noRedirectClient = null
            builtFactory = null
            builtManager = null
            builtSystemTrust = false
            builtNoRedirectFactory = null
            builtNoRedirectManager = null
            builtNoRedirectSystemTrust = false
            lastUsedPooled = false
        }
    }
}
