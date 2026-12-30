package com.vayunmathur.library.network

import android.content.Context
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.serializer
import java.io.InputStream
import java.io.PushbackInputStream
import java.net.URL
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

private const val HTTP_NOT_MODIFIED = 304

private fun withConditionalHeaders(
    headers: Map<String, *>,
    ifNoneMatch: String?,
    ifModifiedSince: String?,
): Map<String, *> {
    val addEtag =
        !ifNoneMatch.isNullOrBlank() &&
            headers.keys.none { it.equals("If-None-Match", ignoreCase = true) }
    val addModified =
        !ifModifiedSince.isNullOrBlank() &&
            headers.keys.none { it.equals("If-Modified-Since", ignoreCase = true) }
    if (!addEtag && !addModified) return headers
    return buildMap(headers.size + 2) {
        putAll(headers)
        if (addEtag) put("If-None-Match", ifNoneMatch)
        if (addModified) put("If-Modified-Since", ifModifiedSince)
    }
}

/**
 * Android HTTP client backed by [PooledHttpEngine] (pure-Kotlin HTTP/2 multiplexing + ALPN
 * connection pooling) with [HttpUrlEngine] (`HttpURLConnection`) fallback for cleartext,
 * HTTP/1.1, streaming, and custom-factory calls.
 *
 * Hardened with reduced CA bundles via [TrustBundle] + [BundledTrust]. Call [init] early
 * (`Application.onCreate` or `MainActivity.onCreateBeforeContent`); [init] records the bundle
 * immediately without blocking the main thread and resolves the trust store lazily on first
 * network/trust access (fail-closed: a non-SYSTEM bundle that cannot build throws
 * [IllegalStateException] and never falls back to SYSTEM trust).
 */
data class SimpleResponse(
    val status: Int,
    val statusMessage: String,
    val body: String,
    val headers: Map<String, List<String>>,
    val url: String,
) {
    val isSuccess: Boolean get() = status in 200..299
    val isNotModified: Boolean get() = status == HTTP_NOT_MODIFIED
    val etag: String? get() = header("ETag")
    val lastModified: String? get() = header("Last-Modified")
    val contentLength: Long? get() =
        headers.entries
            .firstOrNull {
                it.key.equals("Content-Length", ignoreCase = true)
            }?.value
            ?.firstOrNull()
            ?.toLongOrNull()

    /** Case-insensitive single-value header lookup. */
    fun header(name: String): String? = headerValues(name).firstOrNull()

    /** Case-insensitive all-values header lookup (e.g. multiple Set-Cookie). */
    fun headerValues(name: String): List<String> =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value ?: emptyList()
}

/**
 * Byte-oriented response. Use instead of [SimpleResponse] when the body is
 * binary (protobuf, images, ciphertext) and a UTF-8 round-trip would corrupt it.
 */
class RawResponse(
    val status: Int,
    val statusMessage: String,
    val bytes: ByteArray,
    val headers: Map<String, List<String>>,
    val url: String,
    val trailers: Map<String, List<String>> = emptyMap(),
) {
    val isSuccess: Boolean get() = status in 200..299
    val isNotModified: Boolean get() = status == HTTP_NOT_MODIFIED
    val etag: String? get() = header("ETag")
    val lastModified: String? get() = header("Last-Modified")

    /** The body decoded as UTF-8. Only meaningful for textual responses. */
    val text: String get() = bytes.toString(Charsets.UTF_8)

    /** Case-insensitive single-value header lookup. */
    fun header(name: String): String? = headerValues(name).firstOrNull()

    /** Case-insensitive all-values header lookup (e.g. multiple Set-Cookie). */
    fun headerValues(name: String): List<String> =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value ?: emptyList()

    /** Case-insensitive single-value HTTP/2 trailer lookup (e.g. `grpc-status`). */
    fun trailer(name: String): String? = trailerValues(name).firstOrNull()

    /** Case-insensitive all-values HTTP/2 trailer lookup. */
    fun trailerValues(name: String): List<String> =
        trailers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value ?: emptyList()
}

/** A readable byte stream for a response body, buffered or live over the network. */
interface NetworkDataStream {
    suspend fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int

    suspend fun read(buffer: ByteArray): Int = read(buffer, 0, buffer.size)

    val isClosedForRead: Boolean
}

/** Adapts already-buffered bytes to [NetworkDataStream] so the same framing/parsing
 *  code can run over a live stream or a buffered body. */
fun ByteArray.asNetworkDataStream(): NetworkDataStream {
    val src = this
    return object : NetworkDataStream {
        private var pos = 0
        override val isClosedForRead: Boolean get() = pos >= src.size

        override suspend fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (pos >= src.size) return -1
            val n = minOf(length, src.size - pos)
            System.arraycopy(src, pos, buffer, offset, n)
            pos += n
            return n
        }
    }
}

private sealed interface TrustState {
    data object System : TrustState

    data class Pending(
        val appCtx: Context,
        val bundle: TrustBundle,
    ) : TrustState

    data class Resolved(
        val bundle: TrustBundle,
        val factory: SSLSocketFactory,
        val manager: X509TrustManager,
    ) : TrustState

    data class BareFactory(
        val factory: SSLSocketFactory,
    ) : TrustState
}

/**
 * The app's single HTTP entry point: buffered, JSON, and streaming requests over the
 * shared pooled HTTP/2 engine or HttpURLConnection fallback, with lazily-resolved pinned-CA
 * trust bundles.
 */
object NetworkClient {
    private const val TAG = "NetworkClient"

    /**
     * How much of a non-success body [stream] keeps for the error message. Error bodies are
     * diagnostics, not payloads, so they are read as a bounded prefix rather than in full.
     */
    private const val ERROR_PREFIX_BYTES = 64 * 1024

    /** HTTP 206 Partial Content — streamable like a success. */
    private const val STATUS_PARTIAL_CONTENT = 206

    /** The JSON path only quotes 500 characters, so it needs far less than [ERROR_PREFIX_BYTES]. */
    private const val JSON_ERROR_PREFIX_BYTES = 4 * 1024

    /** HTTP 204 No Content — never has a body to parse. */
    private const val STATUS_NO_CONTENT = 204

    /** Inclusive HTTP 2xx success range. */
    private const val HTTP_OK_MIN = 200
    private const val HTTP_OK_MAX = 299

    /** Characters of an error body quoted into an IOException message. */
    private const val JSON_ERROR_MESSAGE_CHARS = 500

    // Published API – accessible from public inline functions.
    @PublishedApi
    internal val jsonConfig =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            prettyPrint = true
        }

    private val trustLock = Any()

    @Volatile
    private var trustState: TrustState = TrustState.System

    @Volatile
    var currentBundle: TrustBundle = TrustBundle.SYSTEM
        private set

    @Volatile
    private var initialized = false

    /**
     * The active [SSLSocketFactory], resolving a pending lazy [init] bundle on first access.
     * Null when [TrustBundle.SYSTEM] is active. Throws [IllegalStateException] fail-closed if a
     * non-SYSTEM bundle cannot be built.
     */
    val defaultSslSocketFactory: SSLSocketFactory?
        get() =
            when (val state = ensureTrustResolved()) {
                TrustState.System -> null
                is TrustState.Resolved -> state.factory
                is TrustState.BareFactory -> state.factory
                is TrustState.Pending -> error("Unreachable")
            }

    /**
     * The [X509TrustManager] paired with [defaultSslSocketFactory], resolving a pending lazy
     * [init] bundle on first access. Null for SYSTEM trust or bare `initWithFactory` factories.
     */
    val defaultTrustManager: X509TrustManager?
        get() =
            when (val state = ensureTrustResolved()) {
                TrustState.System -> null
                is TrustState.Resolved -> state.manager
                is TrustState.BareFactory -> null
                is TrustState.Pending -> error("Unreachable")
            }

    /** True iff [initWithFactory] installed a non-null bare factory without a trust manager. */
    internal val hasBareDefaultFactory: Boolean
        get() = trustState is TrustState.BareFactory

    /** Test seam: false while a non-SYSTEM [init] bundle is waiting for lazy resolution. */
    internal val isTrustResolved: Boolean
        get() = trustState !is TrustState.Pending

    /**
     * Atomically resolves and returns the default `(SSLSocketFactory, X509TrustManager)` pair.
     * Called on `Dispatchers.IO` by [PooledHttpEngine.clientFor].
     */
    internal fun resolveDefaultTrust(): Pair<SSLSocketFactory?, X509TrustManager?> =
        when (val state = ensureTrustResolved()) {
            TrustState.System -> null to null
            is TrustState.Resolved -> state.factory to state.manager
            is TrustState.BareFactory -> state.factory to null
            is TrustState.Pending -> error("Unreachable")
        }

    /**
     * Configures the app-wide [TrustBundle] without blocking the caller (safe on the main thread).
     * Non-SYSTEM bundles record `(appCtx, bundle)` immediately and build their [BundledTrust]
     * keystore/factory lazily on first trust read or network call on `Dispatchers.IO`.
     */
    fun init(
        context: Context,
        bundle: TrustBundle,
    ) {
        val appCtx = context.applicationContext ?: context
        synchronized(trustLock) {
            if (isAlreadyConfigured(appCtx, bundle)) return
            currentBundle = bundle
            if (bundle == TrustBundle.SYSTEM) {
                trustState = TrustState.System
                Log.status(TAG, "Initialized with SYSTEM bundle (platform default trust)")
            } else {
                trustState = TrustState.Pending(appCtx, bundle)
                Log.status(TAG, "Scheduled lazy init for bundle $bundle")
            }
            initialized = true
        }
        PooledHttpEngine.resetForTrustChange()
    }

    private fun isAlreadyConfigured(
        appCtx: Context,
        bundle: TrustBundle,
    ): Boolean {
        if (!initialized || bundle != currentBundle) return false
        val state = trustState
        if (bundle == TrustBundle.SYSTEM) return state is TrustState.System
        return (state is TrustState.Resolved && state.bundle == bundle) ||
            (state is TrustState.Pending && state.bundle == bundle && state.appCtx === appCtx)
    }

    private fun ensureTrustResolved(): TrustState {
        val current = trustState
        if (current !is TrustState.Pending) return current
        synchronized(trustLock) {
            val locked = trustState
            if (locked !is TrustState.Pending) return locked
            val result = BundledTrust.createFactory(locked.appCtx, locked.bundle)
            if (result == null) {
                // Fail closed: keep Pending so subsequent calls never silently fall back to SYSTEM trust.
                Log.error(
                    TAG,
                    "Bundle ${locked.bundle} produced no factory (missing DERs?); refusing to fall back to system trust",
                )
                throw IllegalStateException(
                    "TrustBundle ${locked.bundle} produced no SSLSocketFactory; refusing system-trust fallback",
                )
            }
            val resolved = TrustState.Resolved(locked.bundle, result.first, result.second)
            trustState = resolved
            Log.status(TAG, "Initialized with bundle ${locked.bundle}")
            return resolved
        }
    }

    fun initWithFactory(
        factory: SSLSocketFactory?,
        bundle: TrustBundle = TrustBundle.SYSTEM,
    ) {
        synchronized(trustLock) {
            currentBundle = bundle
            trustState =
                if (factory != null) {
                    TrustState.BareFactory(factory)
                } else {
                    TrustState.System
                }
            initialized = true
        }
        PooledHttpEngine.resetForTrustChange()
    }

    /**
     * Installs an already-resolved `(SSLSocketFactory, X509TrustManager)` pair so the pooled
     * HTTP/2 engine serves TLS requests against that trust store (e.g. loopback TLS tests).
     */
    fun initWithFactory(
        factory: SSLSocketFactory,
        trustManager: X509TrustManager,
        bundle: TrustBundle = TrustBundle.SYSTEM,
    ) {
        synchronized(trustLock) {
            currentBundle = bundle
            trustState = TrustState.Resolved(bundle, factory, trustManager)
            initialized = true
        }
        PooledHttpEngine.resetForTrustChange()
    }

    /** Test seam: installs a resolved `(SSLSocketFactory, X509TrustManager)` pair for pooled TLS tests. */
    internal fun initForTestWithTrust(
        factory: SSLSocketFactory,
        manager: X509TrustManager,
        bundle: TrustBundle = TrustBundle.FIRST_PARTY,
    ) {
        initWithFactory(factory, manager, bundle)
    }

    private fun resolveFactory(
        explicit: SSLSocketFactory?,
        useSystemTrust: Boolean,
    ): SSLSocketFactory? {
        if (useSystemTrust) return null
        return explicit ?: defaultSslSocketFactory
    }

    /** Reads at most [maxBytes] as UTF-8; a failed read just shortens the diagnostic. */
    private fun readErrorPrefix(
        input: InputStream,
        maxBytes: Int,
    ): String {
        val buffer = ByteArray(maxBytes)
        var used = 0
        try {
            while (used < buffer.size) {
                val n = input.read(buffer, used, buffer.size - used)
                if (n < 0) break
                used += n
            }
        } catch (expected: java.io.IOException) {
            Log.debug(TAG, "Failed to read full error prefix (read $used bytes)", expected)
        }
        return String(buffer, 0, used, Charsets.UTF_8)
    }

    // ------------------------------------------------------------------
    // Bytes / Full / SimpleResponse
    // ------------------------------------------------------------------

    suspend fun performRequestBytes(
        url: String,
        method: String = "GET",
        headers: Map<String, *> = emptyMap<String, Any>(),
        body: Any? = null,
        sslSocketFactory: SSLSocketFactory? = null,
        useSystemTrust: Boolean = false,
    ): Pair<Int, ByteArray> {
        if (PooledHttpEngine.USE_POOLED_ENGINE && PooledHttpEngine.canServe(sslSocketFactory, useSystemTrust)) {
            val r =
                PooledHttpEngine.execute(
                    url,
                    method,
                    headers,
                    body,
                    followRedirects = true,
                    connectTimeoutMs = null,
                    readTimeoutMs = null,
                    useSystemTrust = useSystemTrust,
                )
            return r.status to r.bytes
        }
        PooledHttpEngine.markFallbackUsed()
        val r =
            HttpUrlEngine.internalExecute(
                url,
                method,
                headers,
                HttpUrlEngine.toBodyBytes(body),
                followRedirects = true,
                connectTimeoutMs = null,
                sslSocketFactory = if (useSystemTrust) null else sslSocketFactory,
                useSystemTrust = useSystemTrust,
            )
        return r.status to r.bodyBytes
    }

    suspend fun performRequestBytesFull(
        url: String,
        method: String = "GET",
        headers: Map<String, *> = emptyMap<String, Any>(),
        body: Any? = null,
        sslSocketFactory: SSLSocketFactory? = null,
        useSystemTrust: Boolean = false,
    ): Triple<Int, Map<String, List<String>>, ByteArray> {
        if (PooledHttpEngine.USE_POOLED_ENGINE && PooledHttpEngine.canServe(sslSocketFactory, useSystemTrust)) {
            val r =
                PooledHttpEngine.execute(
                    url,
                    method,
                    headers,
                    body,
                    followRedirects = true,
                    connectTimeoutMs = null,
                    readTimeoutMs = null,
                    useSystemTrust = useSystemTrust,
                )
            return Triple(r.status, r.headers, r.bytes)
        }
        PooledHttpEngine.markFallbackUsed()
        val r =
            HttpUrlEngine.internalExecute(
                url,
                method,
                headers,
                HttpUrlEngine.toBodyBytes(body),
                followRedirects = true,
                connectTimeoutMs = null,
                sslSocketFactory = if (useSystemTrust) null else sslSocketFactory,
                useSystemTrust = useSystemTrust,
            )
        return Triple(r.status, r.headers, r.bodyBytes)
    }

    suspend fun performRequest(
        url: String,
        method: String = "GET",
        headers: Map<String, *> = emptyMap<String, Any>(),
        body: Any? = null,
        sslSocketFactory: SSLSocketFactory? = null,
        useSystemTrust: Boolean = false,
        ifNoneMatch: String? = null,
        ifModifiedSince: String? = null,
    ): SimpleResponse {
        val effectiveHeaders = withConditionalHeaders(headers, ifNoneMatch, ifModifiedSince)
        if (PooledHttpEngine.USE_POOLED_ENGINE && PooledHttpEngine.canServe(sslSocketFactory, useSystemTrust)) {
            return PooledHttpEngine.executeText(
                url,
                method,
                effectiveHeaders,
                body,
                followRedirects = true,
                useSystemTrust = useSystemTrust,
                maxBodyBytes = HttpUrlEngine.MAX_TEXT_BODY_BYTES,
            )
        }
        PooledHttpEngine.markFallbackUsed()
        return withContext(Dispatchers.IO) {
            val response =
                HttpUrlEngine.openResponse(
                    url,
                    method,
                    effectiveHeaders,
                    HttpUrlEngine.toBodyBytes(body),
                    followRedirects = true,
                    connectTimeoutMs = null,
                    sslSocketFactory = resolveFactory(sslSocketFactory, useSystemTrust),
                    useSystemTrust = useSystemTrust,
                )
            response.use {
                val text =
                    try {
                        HttpUrlEngine.readBodyText(it)
                    } catch (e: java.io.IOException) {
                        throw java.io.IOException("Failed to read response body from ${it.finalUrl}", e)
                    }
                SimpleResponse(it.status, it.statusMessage, text, it.headers, it.finalUrl)
            }
        }
    }

    /**
     * Full-control buffered request: binary body, per-request timeouts, conditional-GET
     * validators, and optional redirect suppression. Does not throw on 4xx/5xx — inspect
     * [RawResponse.status] / [RawResponse.isNotModified].
     */
    suspend fun execute(
        url: String,
        method: String = "GET",
        headers: Map<String, *> = emptyMap<String, Any>(),
        body: Any? = null,
        followRedirects: Boolean = true,
        connectTimeoutMs: Long? = null,
        readTimeoutMs: Long? = connectTimeoutMs,
        sslSocketFactory: SSLSocketFactory? = null,
        useSystemTrust: Boolean = false,
        callTimeoutMs: Long? = null,
        maxBodyBytes: Long? = null,
        ifNoneMatch: String? = null,
        ifModifiedSince: String? = null,
    ): RawResponse {
        val effectiveHeaders = withConditionalHeaders(headers, ifNoneMatch, ifModifiedSince)
        if (PooledHttpEngine.USE_POOLED_ENGINE && PooledHttpEngine.canServe(sslSocketFactory, useSystemTrust)) {
            return PooledHttpEngine.execute(
                url,
                method,
                effectiveHeaders,
                body,
                followRedirects,
                connectTimeoutMs,
                readTimeoutMs,
                useSystemTrust,
                callTimeoutMs = callTimeoutMs,
                maxBodyBytes = maxBodyBytes,
            )
        }
        PooledHttpEngine.markFallbackUsed()
        val r =
            HttpUrlEngine.internalExecute(
                url,
                method,
                effectiveHeaders,
                HttpUrlEngine.toBodyBytes(body),
                followRedirects,
                connectTimeoutMs,
                readTimeoutMs,
                sslSocketFactory = if (useSystemTrust) null else sslSocketFactory,
                callTimeoutMs = callTimeoutMs,
                maxBodyBytes = maxBodyBytes,
                useSystemTrust = useSystemTrust,
            )
        return RawResponse(r.status, r.statusMessage, r.bodyBytes, r.headers, r.finalUrl)
    }

    /** GET [url] and return the response body, throwing [java.io.IOException] on non-2xx. */
    suspend fun getBytes(url: String): ByteArray {
        val response = execute(url)
        if (!response.isSuccess) {
            throw java.io.IOException("HTTP ${response.status} for $url")
        }
        return response.bytes
    }

    // ------------------------------------------------------------------
    // Streaming variants
    // ------------------------------------------------------------------

    /**
     * Open a response and hand its body to [block] as a live stream, keeping the
     * connection open for the duration of the callback. On a non-streamable status
     * the block gets a null stream and a bounded prefix of the error body in
     * [SimpleResponse.body].
     */
    suspend fun stream(
        url: String,
        method: String = "GET",
        headers: Map<String, *> = emptyMap<String, Any>(),
        body: Any? = null,
        connectTimeoutMs: Long? = null,
        readTimeoutMs: Long? = connectTimeoutMs,
        sslSocketFactory: SSLSocketFactory? = null,
        useSystemTrust: Boolean = false,
        followRedirects: Boolean = true,
        block: suspend (stream: NetworkDataStream?, response: SimpleResponse) -> Unit,
    ): SimpleResponse {
        var ownedResponse: HttpUrlEngine.OpenResponse? = null

        suspend fun closeResponse() =
            withContext(NonCancellable + Dispatchers.IO) {
                ownedResponse?.close()
                ownedResponse = null
            }
        try {
            currentCoroutineContext().ensureActive()
            val response =
                withContext(NonCancellable + Dispatchers.IO) {
                    HttpUrlEngine
                        .openResponse(
                            url,
                            method,
                            headers,
                            HttpUrlEngine.toBodyBytes(body),
                            followRedirects = followRedirects,
                            connectTimeoutMs = connectTimeoutMs,
                            readTimeoutMs = readTimeoutMs,
                            sslSocketFactory = resolveFactory(sslSocketFactory, useSystemTrust),
                            wrapConnectErrors = false,
                            useSystemTrust = useSystemTrust,
                        ).also { ownedResponse = it }
                }
            currentCoroutineContext().ensureActive()
            var simple =
                SimpleResponse(
                    response.status,
                    response.statusMessage,
                    "",
                    response.headers,
                    response.finalUrl,
                )
            if (simple.isSuccess || simple.status == STATUS_PARTIAL_CONTENT) {
                if (!response.hasStream) {
                    closeResponse()
                    block(null, simple)
                    return simple
                }
                val raw = response.stream
                var closed = false
                val streamObj =
                    object : NetworkDataStream {
                        override val isClosedForRead: Boolean get() = closed

                        override suspend fun read(
                            buffer: ByteArray,
                            offset: Int,
                            length: Int,
                        ): Int =
                            withContext(Dispatchers.IO) {
                                try {
                                    val n = raw.read(buffer, offset, length)
                                    if (n == -1) closed = true
                                    n
                                } catch (expected: java.io.IOException) {
                                    Log.debug(TAG, "Stream read closed on IO error", expected)
                                    closed = true
                                    -1
                                }
                            }
                    }
                block(streamObj, simple)
            } else {
                val errorBody =
                    withContext(Dispatchers.IO) {
                        try {
                            readErrorPrefix(response.stream, ERROR_PREFIX_BYTES)
                        } finally {
                            closeResponse()
                        }
                    }
                simple = simple.copy(body = errorBody)
                block(null, simple)
            }
            return simple
        } finally {
            closeResponse()
        }
    }

    /**
     * Used by youpipe SABR – returns code, headers, InputStream that disconnects on close.
     * Manual redirect handling; no forced Content-Type when body == null.
     */
    suspend fun performRequestInputStream(
        url: String,
        method: String = "GET",
        headers: Map<String, *> = emptyMap<String, Any>(),
        body: Any? = null,
        timeoutMs: Long? = null,
        sslSocketFactory: SSLSocketFactory? = null,
        useSystemTrust: Boolean = false,
    ): Triple<Int, Map<String, List<String>>, InputStream> {
        val response =
            HttpUrlEngine.openResponse(
                url,
                method,
                headers,
                HttpUrlEngine.toBodyBytes(body),
                followRedirects = true,
                connectTimeoutMs = timeoutMs,
                readTimeoutMs = timeoutMs,
                sslSocketFactory = if (useSystemTrust) null else sslSocketFactory,
                wrapConnectErrors = false,
                useSystemTrust = useSystemTrust,
            )
        return Triple(response.status, response.headers, response.stream)
    }

    suspend fun getContentLength(
        url: String,
        headers: Map<String, *> = emptyMap<String, Any>(),
        sslSocketFactory: SSLSocketFactory? = null,
        useSystemTrust: Boolean = false,
    ): Long? =
        withContext(Dispatchers.IO) {
            probeContentLength(url, headers, resolveFactory(sslSocketFactory, useSystemTrust), useSystemTrust)
        }

    private fun probeContentLength(
        url: String,
        headers: Map<String, *>,
        effectiveFactory: SSLSocketFactory?,
        useSystemTrust: Boolean,
    ): Long? {
        var currentUrl = url
        var currentHeaders = headers
        var redirects = 0
        while (true) {
            val conn =
                try {
                    HttpUrlEngine.openConnection(
                        currentUrl,
                        "HEAD",
                        currentHeaders,
                        null,
                        null,
                        sslSocketFactory = effectiveFactory,
                        useSystemTrust = useSystemTrust,
                    )
                } catch (_: java.io.IOException) {
                    return null
                }
            when (val step = inspectLengthResponse(conn, currentUrl, currentHeaders, redirects)) {
                is LengthStep.Redirect -> {
                    currentUrl = step.url
                    currentHeaders = step.headers
                    redirects = step.count
                }
                is LengthStep.Done -> return step.length
            }
        }
    }

    private sealed interface LengthStep {
        data class Redirect(
            val url: String,
            val headers: Map<String, *>,
            val count: Int,
        ) : LengthStep

        data class Done(
            val length: Long?,
        ) : LengthStep
    }

    private fun inspectLengthResponse(
        conn: java.net.HttpURLConnection,
        currentUrl: String,
        currentHeaders: Map<String, *>,
        redirects: Int,
    ): LengthStep =
        try {
            val status = conn.responseCode
            val redirectable =
                status in HttpUrlEngine.REDIRECT_STATUS_MIN..HttpUrlEngine.REDIRECT_STATUS_MAX &&
                    status != HttpUrlEngine.STATUS_NOT_MODIFIED &&
                    redirects < HttpUrlEngine.MAX_REDIRECTS
            val loc =
                if (redirectable) {
                    conn.getHeaderField("Location") ?: conn.getHeaderField("location")
                } else {
                    null
                }
            if (loc != null) {
                val next = URL(URL(currentUrl), loc).toString()
                val nextHeaders = HttpUrlEngine.sanitizeRedirectHeaders(currentHeaders, currentUrl, next)
                LengthStep.Redirect(next, nextHeaders, redirects + 1)
            } else if (status !in HTTP_OK_MIN..HTTP_OK_MAX) {
                LengthStep.Done(null)
            } else {
                val len =
                    conn.getHeaderField("Content-Length")?.toLongOrNull()
                        ?: conn.getHeaderField("Content-Range")?.substringAfterLast("/")?.toLongOrNull()
                val respHeaders = HttpUrlEngine.extractHeaders(conn)
                val resolved =
                    len ?: respHeaders.entries
                        .firstOrNull {
                            it.key.equals("Content-Length", ignoreCase = true)
                        }?.value
                        ?.firstOrNull()
                        ?.toLongOrNull()
                LengthStep.Done(resolved)
            }
        } catch (_: java.io.IOException) {
            LengthStep.Done(null)
        } finally {
            conn.disconnect()
        }

    // ------------------------------------------------------------------
    // JSON
    // ------------------------------------------------------------------

    /**
     * Streaming JSON request. Decodes straight off the pooled HTTP/2 body stream (or
     * [HttpUrlEngine] fallback stream), so no whole-body `ByteArray` or `String` is materialized.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @PublishedApi
    internal suspend fun <T> decodeJsonResponse(
        url: String,
        method: String,
        headers: Map<String, *>,
        body: Any?,
        sslSocketFactory: SSLSocketFactory?,
        useSystemTrust: Boolean,
        deserializer: DeserializationStrategy<T>,
        isBoolean: Boolean,
        isUnit: Boolean,
    ): T {
        if (PooledHttpEngine.USE_POOLED_ENGINE && PooledHttpEngine.canServe(sslSocketFactory, useSystemTrust)) {
            return PooledHttpEngine.openAndUse(
                url,
                method,
                headers,
                body,
                followRedirects = true,
                useSystemTrust = useSystemTrust,
            ) { status, finalUrl, stream ->
                decodeJsonStream(status, finalUrl, stream, deserializer, isBoolean, isUnit)
            }
        }
        PooledHttpEngine.markFallbackUsed()
        return withContext(Dispatchers.IO) {
            val response =
                HttpUrlEngine.openResponse(
                    url,
                    method,
                    headers,
                    HttpUrlEngine.toBodyBytes(body),
                    followRedirects = true,
                    connectTimeoutMs = null,
                    sslSocketFactory = resolveFactory(sslSocketFactory, useSystemTrust),
                    useSystemTrust = useSystemTrust,
                )
            response.use { resp ->
                decodeJsonStream(resp.status, resp.finalUrl, resp.stream, deserializer, isBoolean, isUnit)
            }
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Suppress("UNCHECKED_CAST")
    private fun <T> decodeJsonStream(
        status: Int,
        finalUrl: String,
        stream: InputStream,
        deserializer: DeserializationStrategy<T>,
        isBoolean: Boolean,
        isUnit: Boolean,
    ): T {
        val isSuccess = status in HTTP_OK_MIN..HTTP_OK_MAX
        val peekable = PushbackInputStream(stream, 1)
        val first = skipJsonWhitespace(peekable, finalUrl)
        if (first >= 0) peekable.unread(first)
        val empty = first < 0

        if (status == STATUS_NO_CONTENT || empty) {
            if (isBoolean) return isSuccess as T
            if (isUnit) return Unit as T
        }

        if (!isSuccess) {
            val prefix = readErrorPrefix(peekable, JSON_ERROR_PREFIX_BYTES)
            throw java.io.IOException("HTTP $status: ${prefix.take(JSON_ERROR_MESSAGE_CHARS)}")
        }

        return if (empty) {
            jsonConfig.decodeFromString(deserializer, "null")
        } else {
            jsonConfig.decodeFromStream(deserializer, peekable)
        }
    }

    /** JSON whitespace bytes skipped when probing for an empty body. */
    private val JSON_WHITESPACE = setOf(' '.code, '\t'.code, '\r'.code, '\n'.code)

    private fun skipJsonWhitespace(
        peekable: PushbackInputStream,
        finalUrl: String,
    ): Int =
        try {
            var byte = peekable.read()
            while (byte in JSON_WHITESPACE) {
                byte = peekable.read()
            }
            byte
        } catch (e: java.io.IOException) {
            throw java.io.IOException("Failed to read response body from $finalUrl", e)
        }

    suspend inline fun <reified T> callJson(
        url: String,
        method: String = "GET",
        headers: Map<String, *> = emptyMap<String, Any>(),
        body: Any? = null,
        sslSocketFactory: SSLSocketFactory? = null,
        useSystemTrust: Boolean = false,
    ): T =
        decodeJsonResponse(
            url,
            method,
            headers,
            body,
            sslSocketFactory,
            useSystemTrust,
            deserializer = serializer<T>(),
            isBoolean = T::class == Boolean::class,
            isUnit = T::class == Unit::class,
        )

    suspend inline fun <reified T> getJson(
        url: String,
        headers: Map<String, *> = emptyMap<String, Any>(),
        sslSocketFactory: SSLSocketFactory? = null,
        useSystemTrust: Boolean = false,
    ): T = callJson(url, "GET", headers, null, sslSocketFactory, useSystemTrust)
}
