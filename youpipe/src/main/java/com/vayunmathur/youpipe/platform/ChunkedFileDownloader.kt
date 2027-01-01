package com.vayunmathur.youpipe.platform

import com.vayunmathur.library.network.NetworkDataStream
import com.vayunmathur.youpipe.domain.ByteRangeChunk
import com.vayunmathur.youpipe.domain.ChunkRequestSpec
import com.vayunmathur.youpipe.domain.YouTubeRangeChunking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.Channels
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/** Abstraction over streaming HTTP chunk reads so [ChunkedFileDownloader] is unit-testable. */
internal fun interface ChunkStreamFetcher {
    suspend fun openStream(
        url: String,
        headers: Map<String, String>,
        block: suspend (stream: NetworkDataStream?, statusCode: Int, contentLength: Long?) -> Unit,
    )
}

/** Non-transient HTTP failure (e.g. 403/404) that aborts chunk retries immediately. */
internal class NonRetryableChunkHttpException(
    val statusCode: Int,
    message: String,
) : IOException(message)

/** Configuration for [ChunkedFileDownloader.download]. */
internal data class ChunkDownloadConfig(
    val workerCount: Int = DEFAULT_WORKER_COUNT,
    val chunkSizeBytes: Long = YouTubeRangeChunking.DEFAULT_CHUNK_BYTES,
    val maxAttempts: Int = YouTubeRangeChunking.DEFAULT_MAX_CHUNK_ATTEMPTS,
    val progressIntervalMs: Long = DEFAULT_PROGRESS_INTERVAL_MS,
    val delayFn: suspend (Long) -> Unit = { delay(it) },
    val jitter: () -> Double = { Random.nextDouble() },
    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    val progressDispatcher: CoroutineDispatcher = Dispatchers.Default,
    val isStopped: () -> Boolean = { false },
) {
    /** Defaults shared between [DownloadWorker] and unit tests. */
    companion object {
        const val DEFAULT_WORKER_COUNT = 4
        const val DEFAULT_PROGRESS_INTERVAL_MS = 250L
    }
}

/**
 * Work-stealing bounded `2 MiB` chunked downloader with per-chunk jittered exponential-backoff
 * retries and rollback-safe monotonic progress accounting.
 */
internal object ChunkedFileDownloader {
    private const val HTTP_OK = 200
    private const val HTTP_PARTIAL_CONTENT = 206
    private const val READ_BUFFER_SIZE = 64 * 1024
    private const val WRITE_BUFFER_SIZE = 256 * 1024

    private data class ChunkRunContext(
        val url: String,
        val file: File,
        val totalBytes: Long,
        val downloadedBytes: AtomicLong,
        val fetcher: ChunkStreamFetcher,
        val config: ChunkDownloadConfig,
    )

    /**
     * Downloads [totalBytes] from [url] into [file] using a work-stealing queue of bounded
     * [ChunkDownloadConfig.chunkSizeBytes] chunks across [ChunkDownloadConfig.workerCount]
     * concurrent coroutines. Returns exact committed byte count (`== totalBytes` on success).
     */
    suspend fun download(
        url: String,
        file: File,
        totalBytes: Long,
        fetcher: ChunkStreamFetcher,
        onProgress: (Double) -> Unit,
        config: ChunkDownloadConfig = ChunkDownloadConfig(),
    ): Long =
        coroutineScope {
            require(totalBytes > 0L) { "totalBytes must be positive: $totalBytes" }
            val chunks = YouTubeRangeChunking.planChunks(totalBytes, config.chunkSizeBytes)
            withContext(config.ioDispatcher) {
                RandomAccessFile(file, "rw").use { raf -> raf.setLength(totalBytes) }
            }
            val downloadedBytes = AtomicLong(0L)
            val progressEmitter = MonotonicProgressEmitter(totalBytes, onProgress)
            val progressJob = launchProgressReporter(downloadedBytes, totalBytes, progressEmitter, config)
            val runContext = ChunkRunContext(url, file, totalBytes, downloadedBytes, fetcher, config)
            try {
                runWorkStealingPool(chunks, runContext)
            } finally {
                progressJob.cancel()
                progressEmitter.emit(downloadedBytes.get())
            }
            val finalBytes = downloadedBytes.get()
            if (finalBytes != totalBytes) {
                throw IOException("Incomplete download: $finalBytes of $totalBytes bytes")
            }
            finalBytes
        }

    private fun CoroutineScope.launchProgressReporter(
        downloadedBytes: AtomicLong,
        totalBytes: Long,
        emitter: MonotonicProgressEmitter,
        config: ChunkDownloadConfig,
    ) = launch(config.progressDispatcher) {
        while (isActive) {
            val done = downloadedBytes.get()
            emitter.emit(done)
            if (done >= totalBytes) break
            delay(config.progressIntervalMs)
        }
    }

    private suspend fun runWorkStealingPool(
        chunks: List<ByteRangeChunk>,
        ctx: ChunkRunContext,
    ) = coroutineScope {
        val nextIndex = AtomicInteger(0)
        val workerCount = minOf(ctx.config.workerCount.coerceAtLeast(1), chunks.size)
        val workers =
            List(workerCount) {
                async(ctx.config.ioDispatcher) {
                    drainChunkQueue(chunks, nextIndex, ctx)
                }
            }
        workers.awaitAll()
    }

    private suspend fun drainChunkQueue(
        chunks: List<ByteRangeChunk>,
        nextIndex: AtomicInteger,
        ctx: ChunkRunContext,
    ) {
        while (!ctx.config.isStopped()) {
            val idx = nextIndex.getAndIncrement()
            if (idx >= chunks.size) break
            fetchChunkWithRetry(chunks[idx], ctx)
        }
        if (ctx.config.isStopped()) {
            throw CancellationException("Download stopped")
        }
    }

    private suspend fun fetchChunkWithRetry(
        chunk: ByteRangeChunk,
        ctx: ChunkRunContext,
    ) {
        val request = YouTubeRangeChunking.buildChunkRequest(ctx.url, chunk)
        val totalAttempts = ctx.config.maxAttempts.coerceAtLeast(1)
        var lastError: IOException? = null
        var attempt = 0
        var completed = false
        while (attempt < totalAttempts && !completed) {
            checkNotStopped(ctx)
            val failure = tryChunkAttempt(request, chunk, ctx)
            if (failure == null) {
                completed = true
            } else {
                lastError = failure
                attempt++
                if (attempt < totalAttempts && !ctx.config.isStopped()) {
                    val backoffMs = YouTubeRangeChunking.backoffDelayMs(attempt - 1, ctx.config.jitter())
                    ctx.config.delayFn(backoffMs)
                }
            }
        }
        if (!completed) {
            throw lastError ?: IOException("Chunk ${chunk.index} failed after $totalAttempts attempts")
        }
    }

    private fun checkNotStopped(ctx: ChunkRunContext) {
        if (ctx.config.isStopped()) throw CancellationException("Download stopped")
    }

    private suspend fun tryChunkAttempt(
        request: ChunkRequestSpec,
        chunk: ByteRangeChunk,
        ctx: ChunkRunContext,
    ): IOException? {
        var attemptWritten = 0L
        return try {
            executeChunkAttempt(request, chunk, ctx) { delta -> attemptWritten += delta }
            null
        } catch (e: CancellationException) {
            rollbackAttemptBytes(ctx.downloadedBytes, attemptWritten)
            throw e
        } catch (e: NonRetryableChunkHttpException) {
            rollbackAttemptBytes(ctx.downloadedBytes, attemptWritten)
            throw e
        } catch (e: IOException) {
            rollbackAttemptBytes(ctx.downloadedBytes, attemptWritten)
            e
        }
    }

    private suspend fun executeChunkAttempt(
        request: ChunkRequestSpec,
        chunk: ByteRangeChunk,
        ctx: ChunkRunContext,
        onBytesAdded: (Long) -> Unit,
    ): Long {
        var written = 0L
        ctx.fetcher.openStream(request.url, request.headers) { stream, statusCode, _ ->
            validateChunkResponse(stream, statusCode, request, chunk, ctx.totalBytes)
            val dataStream = checkNotNull(stream)
            RandomAccessFile(ctx.file, "rw").use { raf ->
                raf.seek(chunk.start)
                BufferedOutputStream(
                    Channels.newOutputStream(raf.channel),
                    WRITE_BUFFER_SIZE,
                ).use { out ->
                    written =
                        copyChunkStream(
                            stream = dataStream,
                            out = out,
                            expectedLength = chunk.length,
                            downloadedBytes = ctx.downloadedBytes,
                            isStopped = ctx.config.isStopped,
                            onBytesAdded = onBytesAdded,
                        )
                }
            }
        }
        if (ctx.config.isStopped()) throw CancellationException("Download stopped")
        if (written != chunk.length) {
            throw IOException(
                "Short read on chunk ${chunk.index} (${chunk.start}-${chunk.endInclusive}): " +
                    "got $written of ${chunk.length} bytes",
            )
        }
        return written
    }

    private fun validateChunkResponse(
        stream: NetworkDataStream?,
        statusCode: Int,
        request: ChunkRequestSpec,
        chunk: ByteRangeChunk,
        totalBytes: Long,
    ) {
        val acceptsOk = request.usesRangeQueryParam || (chunk.start == 0L && chunk.length == totalBytes)
        val statusAccepted = statusCode == HTTP_PARTIAL_CONTENT || (statusCode == HTTP_OK && acceptsOk)
        if (!statusAccepted) {
            val detail =
                "Range request failed for chunk ${chunk.index} " +
                    "(${chunk.start}-${chunk.endInclusive}, status=$statusCode)"
            val error =
                if (YouTubeRangeChunking.isTransientHttpStatus(statusCode)) {
                    IOException(detail)
                } else {
                    NonRetryableChunkHttpException(statusCode, detail)
                }
            throw error
        }
        if (stream == null) {
            throw IOException("Missing stream body for chunk ${chunk.index} (status=$statusCode)")
        }
    }

    @Suppress("LongParameterList")
    private suspend fun copyChunkStream(
        stream: NetworkDataStream,
        out: BufferedOutputStream,
        expectedLength: Long,
        downloadedBytes: AtomicLong,
        isStopped: () -> Boolean,
        onBytesAdded: (Long) -> Unit,
    ): Long {
        val buffer = ByteArray(READ_BUFFER_SIZE)
        var written = 0L
        while (!stream.isClosedForRead && written < expectedLength && !isStopped()) {
            val bytesRead = stream.read(buffer)
            if (bytesRead == -1) break
            val toWrite = minOf(bytesRead.toLong(), expectedLength - written).toInt()
            if (toWrite > 0) {
                out.write(buffer, 0, toWrite)
                val delta = toWrite.toLong()
                written += delta
                downloadedBytes.addAndGet(delta)
                onBytesAdded(delta)
            }
        }
        out.flush()
        return written
    }

    private fun rollbackAttemptBytes(
        downloadedBytes: AtomicLong,
        attemptWritten: Long,
    ) {
        if (attemptWritten > 0L) {
            downloadedBytes.addAndGet(-attemptWritten)
        }
    }

    private class MonotonicProgressEmitter(
        private val totalBytes: Long,
        private val onProgress: (Double) -> Unit,
    ) {
        private val lock = Any()
        private var maxFraction = 0.0

        fun emit(doneBytes: Long) {
            val raw = (doneBytes.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 1.0)
            val monotonic =
                synchronized(lock) {
                    if (raw > maxFraction) maxFraction = raw
                    maxFraction
                }
            onProgress(monotonic)
        }
    }
}
