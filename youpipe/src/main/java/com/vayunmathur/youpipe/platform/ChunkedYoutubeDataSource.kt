package com.vayunmathur.youpipe.platform

import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.vayunmathur.youpipe.domain.YouTubeRangeChunking
import java.io.IOException

/**
 * Transparent Media3 [DataSource] that slices open-ended (or `> 4 MiB`) non-SABR
 * `googlevideo.com` stream reads into sequential bounded `2 MiB` `&range=start-end` upstream
 * requests so playback, seeking, and 2x speed bypass YouTube's single-GET throttle.
 *
 * Non-`googlevideo.com` URLs, local files, live streams/manifests, and requests that already
 * specify a bounded length `<= 4 MiB` pass through untouched.
 */
@OptIn(UnstableApi::class)
class ChunkedYoutubeDataSource(
    private val upstream: DataSource,
    private val chunkSizeBytes: Long = YouTubeRangeChunking.DEFAULT_CHUNK_BYTES,
) : DataSource {
    /** [DataSource.Factory] wrapping an upstream factory with [ChunkedYoutubeDataSource]. */
    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val chunkSizeBytes: Long = YouTubeRangeChunking.DEFAULT_CHUNK_BYTES,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            ChunkedYoutubeDataSource(upstreamFactory.createDataSource(), chunkSizeBytes)
    }

    private var passthrough: Boolean = false
    private var upstreamOpen: Boolean = false
    private var eof: Boolean = false
    private var originalDataSpec: DataSpec? = null
    private var baseUrl: String = ""
    private var currentPosition: Long = 0L
    private var endPosition: Long = C.LENGTH_UNSET.toLong()
    private var currentChunkExpectedLength: Long = 0L
    private var currentChunkBytesRead: Long = 0L

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        closeUpstreamSafely()
        resetChunkState()
        originalDataSpec = dataSpec

        if (!shouldChunk(dataSpec)) {
            passthrough = true
            val openedLength = upstream.open(dataSpec)
            upstreamOpen = true
            return openedLength
        }

        passthrough = false
        baseUrl = dataSpec.uri.toString()
        currentPosition = dataSpec.position.coerceAtLeast(0L)
        val clen = YouTubeRangeChunking.parseContentLengthFromUrl(baseUrl)
        endPosition = resolveEndPosition(dataSpec, currentPosition, clen)

        if (endPosition != C.LENGTH_UNSET.toLong() && currentPosition >= endPosition) {
            eof = true
            return 0L
        }

        val firstChunkLength = openNextChunk(isInitialOpen = true)
        return computeOpenReturnLength(firstChunkLength)
    }

    @Throws(IOException::class)
    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (length == 0) return 0
        if (passthrough) return upstream.read(buffer, offset, length)
        if (eof) return C.RESULT_END_OF_INPUT
        return readFromChunkedStream(buffer, offset, length)
    }

    override fun getUri(): Uri? =
        if (passthrough) {
            upstream.uri
        } else {
            originalDataSpec?.uri ?: upstream.uri
        }

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    @Throws(IOException::class)
    override fun close() {
        try {
            closeUpstreamIfOpen()
        } finally {
            resetChunkState()
            originalDataSpec = null
            baseUrl = ""
        }
    }

    private fun readFromChunkedStream(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        while (!eof) {
            if (!upstreamOpen && openNextChunk(isInitialOpen = false) == EOF_SENTINEL) {
                return C.RESULT_END_OF_INPUT
            }
            val remainingInChunk = (currentChunkExpectedLength - currentChunkBytesRead).coerceAtLeast(0L)
            if (remainingInChunk == 0L) {
                closeUpstreamIfOpen()
            } else {
                val toRead = minOf(length.toLong(), remainingInChunk).toInt()
                val bytesRead = upstream.read(buffer, offset, toRead)
                if (bytesRead == C.RESULT_END_OF_INPUT) {
                    handleUpstreamChunkEof()
                } else {
                    advanceAfterRead(bytesRead)
                    return bytesRead
                }
            }
        }
        return C.RESULT_END_OF_INPUT
    }

    private fun handleUpstreamChunkEof() {
        val shortChunk = currentChunkBytesRead < currentChunkExpectedLength
        val readAny = currentChunkBytesRead > 0L
        closeUpstreamIfOpen()
        if (!readAny || (endPosition == C.LENGTH_UNSET.toLong() && shortChunk)) {
            eof = true
        }
    }

    private fun advanceAfterRead(bytesRead: Int) {
        currentPosition += bytesRead.toLong()
        currentChunkBytesRead += bytesRead.toLong()
        if (currentChunkBytesRead >= currentChunkExpectedLength) {
            closeUpstreamIfOpen()
        }
    }

    private fun resolveEndPosition(
        dataSpec: DataSpec,
        startPos: Long,
        clen: Long?,
    ): Long {
        if (clen != null) {
            if (startPos > clen) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
            return if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
                clen
            } else {
                minOf(clen, startPos + dataSpec.length)
            }
        }
        return if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            C.LENGTH_UNSET.toLong()
        } else {
            startPos + dataSpec.length
        }
    }

    private fun computeOpenReturnLength(firstChunkLength: Long): Long {
        if (eof || firstChunkLength == EOF_SENTINEL) return 0L
        if (endPosition != C.LENGTH_UNSET.toLong()) {
            return (endPosition - currentPosition).coerceAtLeast(0L)
        }
        if (firstChunkLength in 0L until currentChunkExpectedLength) {
            endPosition = currentPosition + firstChunkLength
            return firstChunkLength
        }
        return C.LENGTH_UNSET.toLong()
    }

    @Throws(IOException::class)
    private fun openNextChunk(isInitialOpen: Boolean): Long {
        closeUpstreamIfOpen()
        if (endPosition != C.LENGTH_UNSET.toLong() && currentPosition >= endPosition) {
            eof = true
            return EOF_SENTINEL
        }
        val chunkStart = currentPosition
        val chunkLen =
            if (endPosition != C.LENGTH_UNSET.toLong()) {
                minOf(chunkSizeBytes, endPosition - chunkStart)
            } else {
                chunkSizeBytes
            }
        val chunkEnd = chunkStart + chunkLen - 1L
        currentChunkExpectedLength = chunkLen
        currentChunkBytesRead = 0L

        val chunkSpec = buildChunkDataSpec(chunkStart, chunkEnd)
        val openedLength = openUpstreamChunk(chunkSpec, isInitialOpen)
        if (openedLength == EOF_SENTINEL || openedLength == 0L) {
            closeUpstreamSafely()
            eof = true
            return EOF_SENTINEL
        }
        upstreamOpen = true
        return openedLength
    }

    private fun buildChunkDataSpec(
        chunkStart: Long,
        chunkEnd: Long,
    ): DataSpec {
        val spec = checkNotNull(originalDataSpec)
        val rangeUrl = YouTubeRangeChunking.withRangeParam(baseUrl, chunkStart, chunkEnd)
        val cleanedHeaders = spec.httpRequestHeaders.filterKeys { !it.equals("Range", ignoreCase = true) }
        return spec
            .buildUpon()
            .setUri(rangeUrl.toUri())
            .setPosition(0L)
            .setLength(C.LENGTH_UNSET.toLong())
            .setHttpRequestHeaders(cleanedHeaders)
            .build()
    }

    @Throws(IOException::class)
    private fun openUpstreamChunk(
        chunkSpec: DataSpec,
        isInitialOpen: Boolean,
    ): Long =
        try {
            upstream.open(chunkSpec)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            if (!isInitialOpen && e.responseCode == HTTP_RANGE_NOT_SATISFIABLE) {
                EOF_SENTINEL
            } else {
                throw e
            }
        } catch (e: DataSourceException) {
            if (!isInitialOpen && e.reason == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) {
                EOF_SENTINEL
            } else {
                throw e
            }
        }

    @Throws(IOException::class)
    private fun closeUpstreamIfOpen() {
        if (!upstreamOpen) return
        upstreamOpen = false
        upstream.close()
    }

    private fun closeUpstreamSafely() {
        if (!upstreamOpen) return
        upstreamOpen = false
        runCatching { upstream.close() }
    }

    private fun resetChunkState() {
        passthrough = false
        upstreamOpen = false
        eof = false
        currentPosition = 0L
        endPosition = C.LENGTH_UNSET.toLong()
        currentChunkExpectedLength = 0L
        currentChunkBytesRead = 0L
    }

    /** Constants and eligibility helper for [ChunkedYoutubeDataSource]. */
    companion object {
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        private const val EOF_SENTINEL = -2L

        internal fun shouldChunk(dataSpec: DataSpec): Boolean {
            if (dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET) return false
            val url = dataSpec.uri.toString()
            if (!YouTubeRangeChunking.isGoogleVideoUrl(url)) return false
            if (YouTubeRangeChunking.isLiveStreamUrl(url)) return false
            val len = dataSpec.length
            return len == C.LENGTH_UNSET.toLong() || len > YouTubeRangeChunking.MAX_BOUNDED_PASSTHROUGH_BYTES
        }
    }
}
