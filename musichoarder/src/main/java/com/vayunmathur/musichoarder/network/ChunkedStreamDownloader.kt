package com.vayunmathur.musichoarder.network

import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.musichoarder.domain.ByteChunk
import com.vayunmathur.musichoarder.domain.ChunkRangePlanner
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong

/**
 * High-speed DASH `&range=start-end` chunked audio downloader bypassing `googlevideo.com`
 * single-GET throttling (~50 KB/s) to hit full wire speed.
 *
 * Uses 2 MiB bounded `&range=start-end` chunks with per-chunk exponential retry and up to
 * 2 parallel chunk workers on tracks larger than one chunk.
 */
internal object ChunkedStreamDownloader {
    private const val CONNECT_TIMEOUT_MS = 10_000L
    private const val READ_TIMEOUT_MS = 30_000L
    private const val MAX_CHUNK_WORKERS_PER_TRACK = 2
    private const val MAX_OPEN_ENDED_CHUNKS = 256
    private const val HTTP_PARTIAL_CONTENT = 206
    private const val HTTP_RANGE_NOT_SATISFIABLE = 416

    suspend fun downloadToFile(
        streamUrl: String,
        contentLength: Long,
        destFile: File,
        onProgress: suspend (bytesDownloaded: Long, totalBytes: Long) -> Unit,
        chunkSizeBytes: Long = ChunkRangePlanner.DEFAULT_CHUNK_BYTES,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): Long {
        val resolvedLength = resolveLength(streamUrl, contentLength)
        destFile.parentFile?.mkdirs()
        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        var succeeded = false
        try {
            val written =
                if (resolvedLength > 0L) {
                    downloadKnownLength(streamUrl, resolvedLength, partFile, chunkSizeBytes, onProgress, ioDispatcher)
                } else {
                    downloadUnknownLength(streamUrl, partFile, chunkSizeBytes, onProgress, ioDispatcher)
                }
            commitPartFile(partFile, destFile, ioDispatcher)
            succeeded = true
            return written
        } finally {
            if (!succeeded) partFile.delete()
        }
    }

    private suspend fun resolveLength(
        streamUrl: String,
        hintLength: Long,
    ): Long {
        if (hintLength > 0L) return hintLength
        return runCatching {
            NetworkClient.getContentLength(url = streamUrl, useSystemTrust = false)
        }.getOrNull() ?: -1L
    }

    private suspend fun downloadKnownLength(
        streamUrl: String,
        totalLength: Long,
        partFile: File,
        chunkSizeBytes: Long,
        onProgress: suspend (Long, Long) -> Unit,
        ioDispatcher: CoroutineDispatcher,
    ): Long {
        val chunks = ChunkRangePlanner.planChunks(totalLength, chunkSizeBytes)
        withContext(ioDispatcher) {
            RandomAccessFile(partFile, "rw").use { raf -> raf.setLength(totalLength) }
        }
        val downloaded = AtomicLong(0L)
        val workerPool = Semaphore(if (chunks.size > 1) MAX_CHUNK_WORKERS_PER_TRACK else 1)
        val writeLock = Any()

        coroutineScope {
            chunks
                .map { chunk ->
                    async(ioDispatcher) {
                        workerPool.withPermit {
                            val bytes = fetchChunkWithRetry(streamUrl, chunk)
                            synchronized(writeLock) {
                                RandomAccessFile(partFile, "rw").use { raf ->
                                    raf.seek(chunk.start)
                                    raf.write(bytes)
                                }
                            }
                            val current = downloaded.addAndGet(bytes.size.toLong())
                            onProgress(current, totalLength)
                        }
                    }
                }.awaitAll()
        }
        return downloaded.get()
    }

    private suspend fun downloadUnknownLength(
        streamUrl: String,
        partFile: File,
        chunkSizeBytes: Long,
        onProgress: suspend (Long, Long) -> Unit,
        ioDispatcher: CoroutineDispatcher,
    ): Long {
        var offset = 0L
        var index = 0
        withContext(ioDispatcher) {
            FileOutputStream(partFile).use { out ->
                var hasMore = true
                while (hasMore && index < MAX_OPEN_ENDED_CHUNKS) {
                    val chunk = ByteChunk(index = index, start = offset, endInclusive = offset + chunkSizeBytes - 1L)
                    val result = fetchOpenEndedChunk(streamUrl, chunk)
                    if (result == null || result.isEmpty()) {
                        hasMore = false
                    } else {
                        out.write(result)
                        offset += result.size.toLong()
                        onProgress(offset, -1L)
                        hasMore = result.size.toLong() >= chunkSizeBytes
                        index++
                    }
                }
                out.flush()
            }
        }
        if (offset <= 0L) throw IOException("Empty audio response from stream")
        return offset
    }

    private suspend fun fetchChunkWithRetry(
        streamUrl: String,
        chunk: ByteChunk,
    ): ByteArray =
        ChunkRangePlanner.executeWithRetry(
            chunk = chunk,
            sleep = { delay(it) },
        ) { target ->
            val rangeUrl = ChunkRangePlanner.buildRangeUrl(streamUrl, target)
            val resp =
                NetworkClient.execute(
                    url = rangeUrl,
                    headers = mapOf("Accept" to "*/*"),
                    connectTimeoutMs = CONNECT_TIMEOUT_MS,
                    readTimeoutMs = READ_TIMEOUT_MS,
                    useSystemTrust = false,
                )
            if (!resp.isSuccess && resp.status != HTTP_PARTIAL_CONTENT) {
                throw IOException("Chunk ${target.index} HTTP ${resp.status}")
            }
            if (resp.bytes.isEmpty()) {
                throw IOException("Chunk ${target.index} returned empty payload")
            }
            resp.bytes
        }

    private suspend fun fetchOpenEndedChunk(
        streamUrl: String,
        chunk: ByteChunk,
    ): ByteArray? {
        val rangeUrl = ChunkRangePlanner.buildRangeUrl(streamUrl, chunk)
        val resp =
            NetworkClient.execute(
                url = rangeUrl,
                headers = mapOf("Accept" to "*/*"),
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
                useSystemTrust = false,
            )
        if (resp.status == HTTP_RANGE_NOT_SATISFIABLE) return null
        if (!resp.isSuccess && resp.status != HTTP_PARTIAL_CONTENT) {
            throw IOException("Stream chunk ${chunk.index} HTTP ${resp.status}")
        }
        return resp.bytes
    }

    private suspend fun commitPartFile(
        partFile: File,
        destFile: File,
        ioDispatcher: CoroutineDispatcher,
    ) {
        withContext(ioDispatcher) {
            if (destFile.exists()) destFile.delete()
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }
        }
    }
}
