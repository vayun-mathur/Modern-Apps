package com.vayunmathur.appstore.data.play

import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.RetryAfter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * [PlayTransport] implementation backed directly by `:library:network`'s [NetworkClient.execute]
 * (pooled HTTP/2, OS-enforced `network_security_config.xml` CA pinning, cross-origin credential
 * stripping, HTTPS downgrade prevention, and redirect following).
 *
 * Requests are paced and a refusal (429/503) is waited out rather than passed straight through:
 * browse, update checks, and installs all spend from the same anonymous Play account budget.
 */
class PlayHttpClient : PlayTransport {
    /** Holds HTTP timeout, pacing, and status constants for Play requests. */
    companion object {
        private const val CONNECT_TIMEOUT_MS = 30_000L
        private const val READ_TIMEOUT_MS = 30_000L

        private const val TOO_MANY_REQUESTS = 429
        private const val SERVICE_UNAVAILABLE = 503
        private const val NETWORK_FAILURE_CODE = -1

        /** Smallest gap between two requests starting, before anything has been refused. */
        private const val MIN_REQUEST_GAP_MS = 250L
        private const val MAX_RETRIES = 3
        private const val BACKOFF_BASE_MS = 2_000L
        private const val BACKOFF_CEILING_MS = 30_000L

        /** Spread so several waiting callers don't all return at the same instant. */
        private const val BACKOFF_JITTER_MS = 500L

        private val pacingLock = Any()

        /** Earliest the next request may start. Shared: the limit is per account, not per client. */
        private var nextRequestAtMs = 0L

        private val waiting = AtomicInteger(0)
        private val _throttled = MutableStateFlow(false)

        /** True while any caller is sitting out a refusal, for a status line rather than an error. */
        val throttled: StateFlow<Boolean> = _throttled.asStateFlow()

        /**
         * Test seam: resets process-global pacing/backoff state so a refusal test cannot stall
         * subsequent tests in the same JVM.
         */
        internal fun resetPacingForTest() {
            synchronized(pacingLock) { nextRequestAtMs = 0L }
            waiting.set(0)
            _throttled.value = false
        }

        /**
         * Parses a `Retry-After` header value (RFC 9110 §10.2.3) to milliseconds from [nowMs].
         */
        internal fun parseRetryAfterMs(
            header: String?,
            nowMs: Long = System.currentTimeMillis(),
        ): Long = RetryAfter.parseMs(header, nowMs)
    }

    /**
     * How waits are slept. Production sleeps for real; tests substitute a no-op so exercising
     * the retry loop does not cost wall-clock time.
     */
    internal var sleeper: (Long) -> Unit = { millis ->
        try {
            Thread.sleep(millis)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw e
        }
    }

    private val _responseCode = MutableStateFlow(0)
    override val responseCode: StateFlow<Int> get() = _responseCode.asStateFlow()

    override suspend fun get(
        url: String,
        headers: Map<String, String>,
    ): PlayResponse = execute(url, "GET", headers, rawBody = null, defaultContentType = null)

    override suspend fun get(
        url: String,
        headers: Map<String, String>,
        params: Map<String, String>,
    ): PlayResponse = execute(appendParams(url, params), "GET", headers, rawBody = null, defaultContentType = null)

    override suspend fun get(
        url: String,
        headers: Map<String, String>,
        paramString: String,
    ): PlayResponse {
        val fullUrl =
            if (paramString.isNotEmpty()) {
                if (paramString.startsWith("?")) "$url$paramString" else "$url?$paramString"
            } else {
                url
            }
        return execute(fullUrl, "GET", headers, rawBody = null, defaultContentType = null)
    }

    override suspend fun getAuth(url: String): PlayResponse =
        execute(url, "GET", emptyMap(), rawBody = null, defaultContentType = null)

    override suspend fun post(
        url: String,
        headers: Map<String, String>,
        params: Map<String, String>,
    ): PlayResponse =
        execute(
            appendParams(url, params),
            "POST",
            headers,
            rawBody = ByteArray(0),
            defaultContentType = null,
        )

    override suspend fun post(
        url: String,
        headers: Map<String, String>,
        body: ByteArray,
    ): PlayResponse =
        execute(
            url,
            "POST",
            headers,
            rawBody = body,
            defaultContentType = "application/x-protobuf",
        )

    override suspend fun postAuth(
        url: String,
        body: ByteArray,
    ): PlayResponse =
        execute(
            url,
            "POST",
            emptyMap(),
            rawBody = body,
            defaultContentType = "application/json",
        )

    /** One attempt's answer, plus how long the server asked us to wait before the next. */
    internal data class Attempt(
        val response: PlayResponse,
        val retryAfterMs: Long,
    )

    private suspend fun execute(
        url: String,
        method: String,
        headers: Map<String, String>,
        rawBody: ByteArray?,
        defaultContentType: String?,
    ): PlayResponse {
        var attempt = 0
        while (true) {
            awaitTurn()
            val (response, retryAfterMs) = executeOnce(url, method, headers, rawBody, defaultContentType)
            val refused = response.code == TOO_MANY_REQUESTS || response.code == SERVICE_UNAVAILABLE
            if (!refused || attempt >= MAX_RETRIES) return response
            backOff(attempt, retryAfterMs)
            attempt++
        }
    }

    private fun awaitTurn() {
        val wait =
            synchronized(pacingLock) {
                val now = System.currentTimeMillis()
                val startAt = maxOf(now, nextRequestAtMs)
                nextRequestAtMs = startAt + MIN_REQUEST_GAP_MS
                startAt - now
            }
        if (wait > 0) sleep(wait)
    }

    private fun backOff(
        attempt: Int,
        retryAfterMs: Long,
    ) {
        val delay =
            (retryAfterMs.takeIf { it > 0 } ?: (BACKOFF_BASE_MS shl attempt))
                .coerceAtMost(BACKOFF_CEILING_MS)
        synchronized(pacingLock) {
            nextRequestAtMs = maxOf(nextRequestAtMs, System.currentTimeMillis() + delay)
        }
        waiting.incrementAndGet()
        _throttled.value = true
        try {
            sleep(delay + Random.nextLong(BACKOFF_JITTER_MS))
        } finally {
            _throttled.value = waiting.decrementAndGet() > 0
        }
    }

    private fun sleep(millis: Long) = sleeper(millis)

    private suspend fun executeOnce(
        url: String,
        method: String,
        headers: Map<String, String>,
        rawBody: ByteArray?,
        defaultContentType: String?,
    ): Attempt {
        val effectiveHeaders = applyDefaultContentType(headers, defaultContentType)
        return try {
            val raw =
                NetworkClient.execute(
                    url = url,
                    method = method,
                    headers = effectiveHeaders,
                    body = rawBody,
                    followRedirects = true,
                    connectTimeoutMs = CONNECT_TIMEOUT_MS,
                    readTimeoutMs = READ_TIMEOUT_MS,
                )
            val code = raw.status
            _responseCode.value = code
            val retryAfter = parseRetryAfterMs(raw.header("Retry-After"))
            val isSuccessful = raw.isSuccess
            val errStr = if (!isSuccessful) raw.statusMessage.ifEmpty { "Error $code" } else ""
            Attempt(
                PlayResponse(
                    responseBytes = if (isSuccessful) raw.bytes else ByteArray(0),
                    errorBytes = if (!isSuccessful) raw.bytes else ByteArray(0),
                    errorString = errStr,
                    isSuccessful = isSuccessful,
                    code = code,
                    contentType = raw.header("Content-Type"),
                ),
                retryAfter,
            )
        } catch (expected: IOException) {
            networkFailure(expected)
        } catch (expected: IllegalStateException) {
            networkFailure(expected)
        } catch (expected: SecurityException) {
            networkFailure(expected)
        }
    }

    private fun applyDefaultContentType(
        headers: Map<String, String>,
        defaultContentType: String?,
    ): Map<String, String> {
        if (defaultContentType == null) return headers
        if (headers.keys.any { it.equals("Content-Type", ignoreCase = true) }) return headers
        return headers + ("Content-Type" to defaultContentType)
    }

    private fun appendParams(
        url: String,
        params: Map<String, String>,
    ): String {
        if (params.isEmpty()) return url
        val query =
            params.entries.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }
        return if (url.contains("?")) "$url&$query" else "$url?$query"
    }

    private fun networkFailure(e: Exception): Attempt =
        Attempt(
            PlayResponse(
                isSuccessful = false,
                code = NETWORK_FAILURE_CODE,
                errorString = e.message ?: "Network error",
                errorBytes = ByteArray(0),
                responseBytes = ByteArray(0),
            ),
            0L,
        )
}
