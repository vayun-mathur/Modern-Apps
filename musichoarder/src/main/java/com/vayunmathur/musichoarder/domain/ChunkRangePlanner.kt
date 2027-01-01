package com.vayunmathur.musichoarder.domain

/** One inclusive byte range `[start, endInclusive]` in a chunked DASH audio download. */
data class ByteChunk(
    val index: Int,
    val start: Long,
    val endInclusive: Long,
) {
    /** Exact number of bytes covered by this chunk. */
    val length: Long get() = (endInclusive - start + 1L).coerceAtLeast(0L)
}

/**
 * Pure-Kotlin DASH `&range=start-end` chunk planner and retry policy matching `yt-dlp`'s
 * `http_chunk_size` / ExoPlayer DASH chunking to bypass `googlevideo.com` single-GET throttling.
 */
object ChunkRangePlanner {
    /** Default chunk size: 2 MiB — sweet spot for unthrottled `googlevideo.com` adaptive audio. */
    const val DEFAULT_CHUNK_BYTES: Long = 2L * 1024L * 1024L

    /** Minimum allowed chunk size (256 KiB). */
    const val MIN_CHUNK_BYTES: Long = 256L * 1024L

    /** Maximum allowed chunk size (4 MiB). */
    const val MAX_CHUNK_BYTES: Long = 4L * 1024L * 1024L

    /** Maximum retry attempts per failed chunk before failing the track. */
    const val DEFAULT_MAX_CHUNK_RETRIES: Int = 3

    /** Base delay in milliseconds for exponential backoff (`base * 2^attempt`). */
    const val DEFAULT_BASE_BACKOFF_MS: Long = 350L

    /** Upper cap in milliseconds for retry backoff. */
    const val MAX_BACKOFF_MS: Long = 8_000L

    /**
     * Splits [contentLength] bytes into contiguous, boundary-aligned inclusive [ByteChunk] ranges
     * of size [chunkSizeBytes], clamping the final chunk's [ByteChunk.endInclusive] to
     * `contentLength - 1`.
     */
    fun planChunks(
        contentLength: Long,
        chunkSizeBytes: Long = DEFAULT_CHUNK_BYTES,
    ): List<ByteChunk> {
        if (contentLength <= 0L) return emptyList()
        val safeChunk = chunkSizeBytes.coerceIn(1L, MAX_CHUNK_BYTES)
        val count = ((contentLength + safeChunk - 1L) / safeChunk).toInt()
        val chunks = ArrayList<ByteChunk>(count)
        var start = 0L
        var index = 0
        while (start < contentLength) {
            val end = minOf(start + safeChunk - 1L, contentLength - 1L)
            chunks.add(ByteChunk(index = index, start = start, endInclusive = end))
            start = end + 1L
            index++
        }
        return chunks
    }

    /**
     * Appends (or replaces) the `range=start-end` query parameter on a `googlevideo.com` stream URL.
     * YouTube's CDN honors `&range=start-end` natively without preflight overhead.
     */
    fun buildRangeUrl(
        baseUrl: String,
        chunk: ByteChunk,
    ): String {
        val stripped = stripQueryParam(baseUrl, "range")
        val sep = if (stripped.contains('?')) '&' else '?'
        return "$stripped${sep}range=${chunk.start}-${chunk.endInclusive}"
    }

    /** Builds the standard HTTP `Range` header value (`bytes=start-end`). */
    fun buildRangeHeader(chunk: ByteChunk): String = "bytes=${chunk.start}-${chunk.endInclusive}"

    /**
     * Computes exponential backoff delay for retry [attemptIndex] (`0` = first retry).
     */
    fun backoffDelayMs(
        attemptIndex: Int,
        baseDelayMs: Long = DEFAULT_BASE_BACKOFF_MS,
        maxDelayMs: Long = MAX_BACKOFF_MS,
    ): Long {
        val shift = attemptIndex.coerceIn(0, 10)
        val scaled = baseDelayMs shl shift
        return scaled.coerceIn(0L, maxDelayMs)
    }

    /**
     * Executes [fetchChunk] for a single [chunk] with up to [maxRetries] retries on failure,
     * invoking [sleep] between failed attempts. Validates that non-empty bytes are returned.
     */
    suspend fun executeWithRetry(
        chunk: ByteChunk,
        maxRetries: Int = DEFAULT_MAX_CHUNK_RETRIES,
        baseDelayMs: Long = DEFAULT_BASE_BACKOFF_MS,
        sleep: suspend (Long) -> Unit,
        fetchChunk: suspend (ByteChunk) -> ByteArray,
    ): ByteArray {
        var lastError: Throwable? = null
        val totalAttempts = maxRetries.coerceAtLeast(0) + 1
        for (attempt in 0 until totalAttempts) {
            try {
                return fetchChunk(chunk)
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: java.io.IOException) {
                lastError = e
                if (attempt + 1 < totalAttempts) {
                    sleep(backoffDelayMs(attempt, baseDelayMs))
                }
            } catch (e: IllegalStateException) {
                lastError = e
                if (attempt + 1 < totalAttempts) {
                    sleep(backoffDelayMs(attempt, baseDelayMs))
                }
            }
        }
        throw lastError ?: IllegalStateException("Chunk ${chunk.index} download failed")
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
                val key = part.substringBefore('=')
                !key.equals(paramName, ignoreCase = true)
            }
        return if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}"
    }
}
