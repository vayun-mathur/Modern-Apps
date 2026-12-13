package com.vayunmathur.library.network

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.serializer
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Static copies of user-independent server answers on Cloudflare R2.
 *
 * The server publishes everything whose answer is the same for every user —
 * video-catalog shards, rates, the TMDB catalog, traffic squares — to a public
 * bucket served at [BASE] (an R2 custom domain on the same Cloudflare zone as
 * `api.maproj.org`, so the `FIRST_PARTY` pins cover it). Apps read the static
 * object first and fall back to the old endpoint when it is missing, failing,
 * or older than they accept, so server cost stops growing with users and
 * nothing breaks before the bucket goes live (location_share_server
 * `src/static_r2`, `cloudflare/STATIC-R2.md`).
 */
object StaticMirror {
    /** Public origin of the static bucket. */
    const val BASE = "https://static.maproj.org"

    /** Result of a conditional static fetch via [getStaticIfChanged]. */
    sealed interface ConditionalResult {
        /** The server answered `304 Not Modified`; the caller's cached copy is still current. */
        data class NotModified(
            val etag: String? = null,
            val lastModified: String? = null,
        ) : ConditionalResult

        /** A usable `2xx` static response (within `maxAgeMs` when specified). */
        data class Modified(
            val response: RawResponse,
        ) : ConditionalResult

        /** Static copy was unreachable, non-2xx/non-304, or older than `maxAgeMs`. */
        data object Unavailable : ConditionalResult
    }

    /** Test seam: when set, serves every request instead of [NetworkClient]. */
    internal var transport: (suspend (url: String) -> RawResponse)? = null

    /** Test seam for conditional requests: receives the outgoing request headers. */
    internal var headerTransport: (suspend (url: String, headers: Map<String, String>) -> RawResponse)? = null

    private suspend fun fetch(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): RawResponse =
        headerTransport?.invoke(url, headers)
            ?: transport?.invoke(url)
            ?: NetworkClient.execute(url, headers = headers)

    /**
     * The static object at [staticUrl] when it is usable ([accept]), else null —
     * for callers whose fallback is not a plain GET, or for whom a 200 is
     * authoritative (e.g. a catalog shard that simply lacks the item).
     */
    suspend fun getStatic(
        staticUrl: String,
        maxAgeMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): RawResponse? {
        val resp =
            try {
                fetch(staticUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return null
            }
        return resp.takeIf { accept(it, maxAgeMs, nowMs) }
    }

    /**
     * Conditional GET for [staticUrl]: sends `If-None-Match` when [ifNoneMatch] is non-blank and
     * `If-Modified-Since` when [ifModifiedSince] is non-blank.
     *
     * Returns [ConditionalResult.NotModified] on `304` (unless [maxAgeMs] is given and the
     * response carries a stale `Last-Modified`), [ConditionalResult.Modified] when the response
     * is usable per [accept], or [ConditionalResult.Unavailable] otherwise.
     */
    suspend fun getStaticIfChanged(
        staticUrl: String,
        ifNoneMatch: String? = null,
        ifModifiedSince: String? = null,
        maxAgeMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): ConditionalResult {
        val headers =
            buildMap {
                if (!ifNoneMatch.isNullOrBlank()) put("If-None-Match", ifNoneMatch)
                if (!ifModifiedSince.isNullOrBlank()) put("If-Modified-Since", ifModifiedSince)
            }
        val resp =
            try {
                fetch(staticUrl, headers)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return ConditionalResult.Unavailable
            }
        if (resp.isNotModified) {
            val modifiedMs = resp.lastModified?.let(::parseHttpDate)
            if (maxAgeMs != null && modifiedMs != null && nowMs - modifiedMs > maxAgeMs) {
                return ConditionalResult.Unavailable
            }
            return ConditionalResult.NotModified(etag = resp.etag, lastModified = resp.lastModified)
        }
        return if (accept(resp, maxAgeMs, nowMs)) {
            ConditionalResult.Modified(resp)
        } else {
            ConditionalResult.Unavailable
        }
    }

    /**
     * GET [staticUrl]; when that throws, is not 2xx, or — with [maxAgeMs] — has no
     * `Last-Modified` within that age, GET [fallbackUrl] instead and return its
     * response whatever its status.
     */
    suspend fun get(
        staticUrl: String,
        fallbackUrl: String,
        maxAgeMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): RawResponse = getStatic(staticUrl, maxAgeMs, nowMs) ?: fetch(fallbackUrl)

    /**
     * [get] decoded as JSON with the shared lenient config. A static copy that
     * does not decode also falls back. A non-2xx fallback throws an
     * `IOException("HTTP <status>: ...")`, like [NetworkClient.getJson].
     */
    suspend fun <T> getJson(
        staticUrl: String,
        fallbackUrl: String,
        deserializer: DeserializationStrategy<T>,
        maxAgeMs: Long? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): T {
        getStatic(staticUrl, maxAgeMs, nowMs)?.let { primary ->
            runCatching { NetworkClient.jsonConfig.decodeFromString(deserializer, primary.text) }
                .onSuccess { return it }
        }
        val resp = fetch(fallbackUrl)
        if (!resp.isSuccess) {
            throw java.io.IOException("HTTP ${resp.status}: ${resp.text.take(ERROR_PREFIX_CHARS)}")
        }
        return NetworkClient.jsonConfig.decodeFromString(deserializer, resp.text)
    }

    /** Reified [getJson]. */
    suspend inline fun <reified T> getJson(
        staticUrl: String,
        fallbackUrl: String,
        maxAgeMs: Long? = null,
    ): T = getJson(staticUrl, fallbackUrl, serializer<T>(), maxAgeMs)

    /** Whether a static response is usable: 2xx and, with [maxAgeMs], fresh enough. */
    fun accept(
        resp: RawResponse,
        maxAgeMs: Long?,
        nowMs: Long,
    ): Boolean {
        if (!resp.isSuccess) return false
        if (maxAgeMs == null) return true
        val modified = resp.header("Last-Modified")?.let(::parseHttpDate) ?: return false
        return nowMs - modified <= maxAgeMs
    }

    /** RFC 1123 HTTP date (`Fri, 13 Nov 2026 22:01:58 GMT`) to epoch millis, or null. */
    fun parseHttpDate(value: String): Long? =
        runCatching {
            ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull()

    private const val ERROR_PREFIX_CHARS = 200
}
