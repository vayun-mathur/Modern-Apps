package com.vayunmathur.youpipe.domain

import java.util.Locale

/** One inclusive byte range `[start, endInclusive]` in a chunked media transfer. */
data class ByteRangeChunk(
    val index: Int,
    val start: Long,
    val endInclusive: Long,
) {
    /** Exact number of bytes covered by this chunk. */
    val length: Long get() = (endInclusive - start + 1L).coerceAtLeast(0L)
}

/** Resolved HTTP request parameters for fetching a single [ByteRangeChunk]. */
data class ChunkRequestSpec(
    val url: String,
    val headers: Map<String, String>,
    val usesRangeQueryParam: Boolean,
)

/**
 * Pure-Kotlin YouTube `googlevideo.com` `&range=start-end` chunk planner, URL query parser,
 * and retry backoff policy matching `yt-dlp` / ExoPlayer DASH chunking to bypass single-GET
 * CDN throttling above ~10 MiB.
 */
object YouTubeRangeChunking {
    /** Default chunk size: 2 MiB — avoids `googlevideo.com` single-GET throttling. */
    const val DEFAULT_CHUNK_BYTES: Long = 2L * 1024L * 1024L

    /** Maximum bounded request length passed through untouched by playback chunking (4 MiB). */
    const val MAX_BOUNDED_PASSTHROUGH_BYTES: Long = 4L * 1024L * 1024L

    /** Maximum allowed chunk size (4 MiB). */
    const val MAX_CHUNK_BYTES: Long = 4L * 1024L * 1024L

    /** Default per-chunk attempt budget (1 initial attempt + 2 retries). */
    const val DEFAULT_MAX_CHUNK_ATTEMPTS: Int = 3

    /** Base backoff delay before the first retry (300 ms). */
    const val FIRST_RETRY_DELAY_MS: Long = 300L

    /** Exponential backoff factor per retry (`300 ms -> 900 ms`). */
    const val RETRY_BACKOFF_MULTIPLIER: Long = 3L

    /** Maximum fractional additive jitter applied to retry backoff (20%). */
    const val MAX_JITTER_FRACTION: Double = 0.2

    /** Upper cap on per-chunk retry backoff delay. */
    const val MAX_RETRY_DELAY_MS: Long = 5_000L

    private const val GOOGLEVIDEO_DOMAIN = "googlevideo.com"
    private const val MANIFEST_HOST = "manifest.googlevideo.com"
    private val LIVE_PATH_MARKERS = listOf("/hls_playlist/", "/hls_variant/", "/api/manifest/")
    private val LIVE_PATH_EXTENSIONS = listOf(".m3u8", ".mpd")
    private const val HTTP_REQUEST_TIMEOUT = 408
    private const val HTTP_TOO_MANY_REQUESTS = 429
    private const val HTTP_SERVER_ERROR_START = 500
    private const val HTTP_SERVER_ERROR_END = 599

    /**
     * Returns true when [url] is an HTTP(S) URL whose host is `googlevideo.com` or any subdomain
     * (e.g. `rr1---sn-abc.googlevideo.com`). Rejects non-HTTP schemes and spoofed host suffixes.
     */
    fun isGoogleVideoUrl(url: String): Boolean {
        val host = extractHttpHost(url) ?: return false
        return host == GOOGLEVIDEO_DOMAIN || host.endsWith(".$GOOGLEVIDEO_DOMAIN")
    }

    /**
     * Returns true when [url] looks like a live broadcast stream or HLS/DASH manifest that must
     * not be sliced into static byte-range chunks.
     */
    fun isLiveStreamUrl(url: String): Boolean {
        val host = extractHttpHost(url) ?: return false
        if (host == MANIFEST_HOST) return true
        val withoutFragment = url.substringBefore('#')
        val path = withoutFragment.substringBefore('?').lowercase(Locale.ROOT)
        if (isLiveManifestPath(path)) return true
        val query = withoutFragment.substringAfter('?', "")
        if (query.isEmpty()) return false
        return query.split('&').any { part ->
            val eqIdx = part.indexOf('=')
            if (eqIdx <= 0) {
                false
            } else {
                val key = part.substring(0, eqIdx).lowercase(Locale.ROOT)
                val value = part.substring(eqIdx + 1).lowercase(Locale.ROOT)
                (key == "live" && value == "1") ||
                    (key == "source" && value == "yt_live_broadcast")
            }
        }
    }

    /**
     * Parses a positive `clen=<bytes>` content-length query parameter directly from [url],
     * returning null when absent, blank, non-numeric, or non-positive.
     */
    fun parseContentLengthFromUrl(url: String): Long? {
        val withoutFragment = url.substringBefore('#')
        val qIdx = withoutFragment.indexOf('?')
        if (qIdx < 0) return null
        val query = withoutFragment.substring(qIdx + 1)
        for (part in query.split('&')) {
            val eqIdx = part.indexOf('=')
            if (eqIdx <= 0) continue
            val key = part.substring(0, eqIdx)
            if (key.equals("clen", ignoreCase = true)) {
                return part.substring(eqIdx + 1).toLongOrNull()?.takeIf { it > 0L }
            }
        }
        return null
    }

    /**
     * Splits [totalBytes] into contiguous, inclusive [ByteRangeChunk] slices of at most
     * [chunkSizeBytes], clamping the final chunk's [ByteRangeChunk.endInclusive] to
     * `totalBytes - 1`.
     */
    fun planChunks(
        totalBytes: Long,
        chunkSizeBytes: Long = DEFAULT_CHUNK_BYTES,
    ): List<ByteRangeChunk> {
        if (totalBytes <= 0L) return emptyList()
        val safeChunk = chunkSizeBytes.coerceIn(1L, MAX_CHUNK_BYTES)
        val count = ((totalBytes + safeChunk - 1L) / safeChunk).toInt()
        val chunks = ArrayList<ByteRangeChunk>(count)
        var start = 0L
        var index = 0
        while (start < totalBytes) {
            val end = minOf(start + safeChunk - 1L, totalBytes - 1L)
            chunks.add(ByteRangeChunk(index = index, start = start, endInclusive = end))
            start = end + 1L
            index++
        }
        return chunks
    }

    /**
     * Appends or replaces the `range=<start>-<endInclusive>` query parameter on [url], stripping
     * any existing `range=` parameter(s) and preserving URL fragments.
     */
    fun withRangeParam(
        url: String,
        start: Long,
        endInclusive: Long,
    ): String {
        require(start >= 0L) { "Range start must be non-negative: $start" }
        require(endInclusive >= start) { "Range end ($endInclusive) must be >= start ($start)" }
        val hashIdx = url.indexOf('#')
        val mainPart = if (hashIdx >= 0) url.substring(0, hashIdx) else url
        val fragment = if (hashIdx >= 0) url.substring(hashIdx) else ""
        val stripped = stripQueryParam(mainPart, "range")
        val sep = if (stripped.contains('?')) '&' else '?'
        return "$stripped${sep}range=$start-$endInclusive$fragment"
    }

    /**
     * Builds the request URL and headers for [chunk]: uses `&range=start-end` on `googlevideo.com`
     * URLs and standard HTTP `Range: bytes=start-end` headers for all other hosts.
     */
    fun buildChunkRequest(
        url: String,
        chunk: ByteRangeChunk,
    ): ChunkRequestSpec =
        if (isGoogleVideoUrl(url)) {
            ChunkRequestSpec(
                url = withRangeParam(url, chunk.start, chunk.endInclusive),
                headers = emptyMap(),
                usesRangeQueryParam = true,
            )
        } else {
            ChunkRequestSpec(
                url = url,
                headers = mapOf("Range" to "bytes=${chunk.start}-${chunk.endInclusive}"),
                usesRangeQueryParam = false,
            )
        }

    /**
     * Returns true for transient HTTP status codes (`408`, `429`, `5xx`) that should be retried.
     * Non-transient client errors (`403`, `404`, `410`, etc.) return false.
     */
    fun isTransientHttpStatus(statusCode: Int): Boolean =
        statusCode == HTTP_TOO_MANY_REQUESTS ||
            statusCode == HTTP_REQUEST_TIMEOUT ||
            statusCode in HTTP_SERVER_ERROR_START..HTTP_SERVER_ERROR_END

    /**
     * Computes jittered exponential backoff delay in milliseconds for retry [retryIndex]
     * (`0` -> `300 ms` base, `1` -> `900 ms` base) using [jitterFraction] in `[0.0, 1.0]`.
     */
    fun backoffDelayMs(
        retryIndex: Int,
        jitterFraction: Double = 0.0,
    ): Long {
        var base = FIRST_RETRY_DELAY_MS
        val steps = retryIndex.coerceIn(0, 6)
        repeat(steps) {
            base = (base * RETRY_BACKOFF_MULTIPLIER).coerceAtMost(MAX_RETRY_DELAY_MS)
        }
        val clampedJitter = jitterFraction.coerceIn(0.0, 1.0)
        val jitterMs = (base * MAX_JITTER_FRACTION * clampedJitter).toLong()
        return (base + jitterMs).coerceAtMost(MAX_RETRY_DELAY_MS)
    }

    private fun isLiveManifestPath(lowerPath: String): Boolean =
        LIVE_PATH_MARKERS.any { lowerPath.contains(it) } ||
            LIVE_PATH_EXTENSIONS.any { lowerPath.endsWith(it) }

    private fun extractHttpHost(url: String): String? {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd <= 0) return null
        val scheme = url.substring(0, schemeEnd).lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return null
        val rest = url.substring(schemeEnd + 3)
        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (authorityEnd >= 0) rest.substring(0, authorityEnd) else rest
        if (authority.isEmpty()) return null
        val hostPort = authority.substringAfterLast('@')
        if (hostPort.isEmpty() || hostPort.startsWith('[')) return null
        val host = hostPort.substringBefore(':').lowercase(Locale.ROOT)
        return host.takeIf { it.isNotEmpty() }
    }

    private fun stripQueryParam(
        url: String,
        paramName: String,
    ): String {
        val qIdx = url.indexOf('?')
        if (qIdx < 0) return url
        val base = url.substring(0, qIdx)
        val query = url.substring(qIdx + 1)
        val kept =
            query.split('&').filter { part ->
                part.isNotEmpty() && !part.substringBefore('=').equals(paramName, ignoreCase = true)
            }
        return if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}"
    }
}
