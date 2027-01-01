package com.vayunmathur.youpipe.platform

import com.vayunmathur.library.network.NetworkDataStream
import com.vayunmathur.youpipe.domain.YouTubeRangeChunking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DownloadWorkerChunkRetryTest {
    private fun deterministicBytes(size: Int): ByteArray = ByteArray(size) { i -> ((i * 31 + 17) and 0xFF).toByte() }

    private fun byteArrayStream(
        data: ByteArray,
        maxReadStep: Int = 64 * 1024,
    ): NetworkDataStream =
        object : NetworkDataStream {
            private var pos = 0
            override val isClosedForRead: Boolean get() = pos >= data.size

            override suspend fun read(
                buffer: ByteArray,
                offset: Int,
                length: Int,
            ): Int {
                if (pos >= data.size) return -1
                val count = minOf(length, maxReadStep, data.size - pos)
                System.arraycopy(data, pos, buffer, offset, count)
                pos += count
                return count
            }
        }

    private fun parseRangeFromUrl(url: String): Pair<Long, Long> {
        val range = url.substringAfter("range=").substringBefore('&')
        val (s, e) = range.split('-')
        return s.toLong() to e.toLong()
    }

    private fun parseRangeFromHeader(header: String): Pair<Long, Long> {
        val (s, e) = header.removePrefix("bytes=").split('-')
        return s.toLong() to e.toLong()
    }

    @Test
    fun parallelTwoMiBWorkStealing_assemblesExactMultiChunkGoogleVideoFile() =
        runBlocking {
            val totalSize = (5 * 1024 * 1024) + (512 * 1024) // 5.5 MiB -> 3 chunks (2, 2, 1.5 MiB)
            val source = deterministicBytes(totalSize)
            val tmpDir = Files.createTempDirectory("youpipe-chunk-ok").toFile()
            val outFile = File(tmpDir, "video.mp4.part")
            val requestedRanges = Collections.synchronizedList(mutableListOf<String>())
            val progressEvents = Collections.synchronizedList(mutableListOf<Double>())
            try {
                val url = "https://rr1---sn-test.googlevideo.com/videoplayback?itag=137&clen=$totalSize"
                val fetcher =
                    ChunkStreamFetcher { reqUrl, headers, block ->
                        assertTrue(headers.isEmpty(), "googlevideo.com should use &range= query param, not headers")
                        val (start, end) = parseRangeFromUrl(reqUrl)
                        requestedRanges.add("$start-$end")
                        val slice = source.copyOfRange(start.toInt(), end.toInt() + 1)
                        // YouTube CDN responds with HTTP 200 for &range=start-end requests.
                        block(byteArrayStream(slice), 200, slice.size.toLong())
                    }

                val finalBytes =
                    ChunkedFileDownloader.download(
                        url = url,
                        file = outFile,
                        totalBytes = totalSize.toLong(),
                        fetcher = fetcher,
                        onProgress = { progressEvents.add(it) },
                        config =
                            ChunkDownloadConfig(
                                workerCount = 4,
                                chunkSizeBytes = YouTubeRangeChunking.DEFAULT_CHUNK_BYTES,
                                progressIntervalMs = 5L,
                                delayFn = {},
                                jitter = { 0.0 },
                                ioDispatcher = Dispatchers.IO,
                                progressDispatcher = Dispatchers.Default,
                            ),
                    )

                assertEquals(totalSize.toLong(), finalBytes)
                assertContentEquals(source, outFile.readBytes())
                assertEquals(
                    setOf("0-2097151", "2097152-4194303", "4194304-5767167"),
                    requestedRanges.toSet(),
                )
                assertEquals(1.0, progressEvents.last())
                assertTrue(progressEvents.all { it in 0.0..1.0 })
            } finally {
                tmpDir.deleteRecursively()
            }
        }

    @Test
    fun transientFailureAndShortReadOnChunk2_retriesCleanlyWithoutDoubleCounting() =
        runBlocking {
            val totalSize = (5 * 1024 * 1024) + (512 * 1024) // 5.5 MiB: chunks 0, 1, 2
            val source = deterministicBytes(totalSize)
            val tmpDir = Files.createTempDirectory("youpipe-chunk-retry").toFile()
            val outFile = File(tmpDir, "video.mp4.part")
            val attemptsByRange = ConcurrentHashMap<String, AtomicInteger>()
            val recordedDelays = Collections.synchronizedList(mutableListOf<Long>())
            val progressEvents = Collections.synchronizedList(mutableListOf<Double>())
            try {
                val url = "https://rr2---sn-test.googlevideo.com/videoplayback?itag=137&clen=$totalSize"
                val chunk2Range = "4194304-5767167"
                val fetcher =
                    ChunkStreamFetcher { reqUrl, _, block ->
                        val (start, end) = parseRangeFromUrl(reqUrl)
                        val key = "$start-$end"
                        val attempt = attemptsByRange.computeIfAbsent(key) { AtomicInteger(0) }.incrementAndGet()
                        val fullSlice = source.copyOfRange(start.toInt(), end.toInt() + 1)
                        when {
                            key == chunk2Range && attempt == 1 -> {
                                val truncated = fullSlice.copyOfRange(0, 512 * 1024)
                                block(byteArrayStream(truncated), 200, truncated.size.toLong())
                            }
                            key == chunk2Range && attempt == 2 -> block(null, 503, null)
                            else -> block(byteArrayStream(fullSlice), 200, fullSlice.size.toLong())
                        }
                    }

                val finalBytes =
                    ChunkedFileDownloader.download(
                        url = url,
                        file = outFile,
                        totalBytes = totalSize.toLong(),
                        fetcher = fetcher,
                        onProgress = { progressEvents.add(it) },
                        config =
                            ChunkDownloadConfig(
                                workerCount = 4,
                                maxAttempts = 3,
                                progressIntervalMs = 5L,
                                delayFn = { recordedDelays.add(it) },
                                jitter = { 0.0 },
                            ),
                    )

                assertEquals(totalSize.toLong(), finalBytes)
                assertContentEquals(source, outFile.readBytes())
                assertEquals(3, attemptsByRange[chunk2Range]?.get())
                assertEquals(listOf(300L, 900L), recordedDelays)
                assertMonotonicProgress(progressEvents)
            } finally {
                tmpDir.deleteRecursively()
            }
        }

    private fun assertMonotonicProgress(progressEvents: List<Double>) {
        assertTrue(progressEvents.isNotEmpty())
        assertEquals(1.0, progressEvents.last())
        for (i in 1 until progressEvents.size) {
            assertTrue(
                progressEvents[i] >= progressEvents[i - 1],
                "progress jumped backwards: ${progressEvents[i - 1]} -> ${progressEvents[i]}",
            )
            assertTrue(progressEvents[i] <= 1.0, "progress exceeded 100%: ${progressEvents[i]}")
        }
    }

    @Test
    fun nonTransient403_failsImmediatelyWithoutRetrying() =
        runBlocking {
            val totalSize = 4 * 1024 * 1024
            val tmpDir = Files.createTempDirectory("youpipe-chunk-403").toFile()
            val outFile = File(tmpDir, "video.mp4.part")
            val attempts = AtomicInteger(0)
            val recordedDelays = Collections.synchronizedList(mutableListOf<Long>())
            try {
                val url = "https://rr3---sn-test.googlevideo.com/videoplayback?itag=137&clen=$totalSize"
                val fetcher =
                    ChunkStreamFetcher { _, _, block ->
                        attempts.incrementAndGet()
                        block(null, 403, null)
                    }

                val err =
                    assertFailsWith<NonRetryableChunkHttpException> {
                        ChunkedFileDownloader.download(
                            url = url,
                            file = outFile,
                            totalBytes = totalSize.toLong(),
                            fetcher = fetcher,
                            onProgress = {},
                            config =
                                ChunkDownloadConfig(
                                    workerCount = 1,
                                    maxAttempts = 3,
                                    delayFn = { recordedDelays.add(it) },
                                    jitter = { 0.0 },
                                    ioDispatcher = Dispatchers.IO,
                                    progressDispatcher = Dispatchers.Default,
                                ),
                        )
                    }

                assertEquals(403, err.statusCode)
                assertEquals(1, attempts.get(), "403 must abort immediately without retrying")
                assertTrue(recordedDelays.isEmpty(), "403 must not sleep for retry backoff")
            } finally {
                tmpDir.deleteRecursively()
            }
        }

    @Test
    fun nonGoogleVideoUrl_usesHttpRangeHeaderAndAccepts206() =
        runBlocking {
            val totalSize = 3 * 1024 * 1024
            val source = deterministicBytes(totalSize)
            val tmpDir = Files.createTempDirectory("youpipe-chunk-206").toFile()
            val outFile = File(tmpDir, "video.mp4.part")
            val seenHeaders = Collections.synchronizedList(mutableListOf<String>())
            try {
                val url = "https://cdn.example.com/media/video.mp4"
                val fetcher =
                    ChunkStreamFetcher { reqUrl, headers, block ->
                        assertEquals(url, reqUrl)
                        val rangeHeader = headers["Range"] ?: error("Expected Range header")
                        seenHeaders.add(rangeHeader)
                        val (start, end) = parseRangeFromHeader(rangeHeader)
                        val slice = source.copyOfRange(start.toInt(), end.toInt() + 1)
                        block(byteArrayStream(slice), 206, slice.size.toLong())
                    }

                val finalBytes =
                    ChunkedFileDownloader.download(
                        url = url,
                        file = outFile,
                        totalBytes = totalSize.toLong(),
                        fetcher = fetcher,
                        onProgress = {},
                        config =
                            ChunkDownloadConfig(
                                workerCount = 2,
                                delayFn = {},
                                ioDispatcher = Dispatchers.IO,
                                progressDispatcher = Dispatchers.Default,
                            ),
                    )

                assertEquals(totalSize.toLong(), finalBytes)
                assertContentEquals(source, outFile.readBytes())
                assertEquals(
                    setOf("bytes=0-2097151", "bytes=2097152-3145727"),
                    seenHeaders.toSet(),
                )
            } finally {
                tmpDir.deleteRecursively()
            }
        }

    @Test
    fun cancellationException_abortsImmediatelyWithoutRetrying() =
        runBlocking {
            val totalSize = 2 * 1024 * 1024
            val tmpDir = Files.createTempDirectory("youpipe-chunk-cancel").toFile()
            val outFile = File(tmpDir, "video.mp4.part")
            val attempts = AtomicInteger(0)
            val delays = Collections.synchronizedList(mutableListOf<Long>())
            try {
                val fetcher =
                    ChunkStreamFetcher { _, _, _ ->
                        attempts.incrementAndGet()
                        throw CancellationException("caller cancelled")
                    }

                assertFailsWith<CancellationException> {
                    ChunkedFileDownloader.download(
                        url = "https://rr1.googlevideo.com/videoplayback?itag=137&clen=$totalSize",
                        file = outFile,
                        totalBytes = totalSize.toLong(),
                        fetcher = fetcher,
                        onProgress = {},
                        config =
                            ChunkDownloadConfig(
                                workerCount = 1,
                                maxAttempts = 3,
                                delayFn = { delays.add(it) },
                                ioDispatcher = Dispatchers.IO,
                                progressDispatcher = Dispatchers.Default,
                            ),
                    )
                }

                assertEquals(1, attempts.get())
                assertTrue(delays.isEmpty())
            } finally {
                tmpDir.deleteRecursively()
            }
        }

    @Test
    fun exhaustedTransientRetries_failsWithIOException() =
        runBlocking {
            val totalSize = 2 * 1024 * 1024
            val tmpDir = Files.createTempDirectory("youpipe-chunk-exhaust").toFile()
            val outFile = File(tmpDir, "video.mp4.part")
            val attempts = AtomicInteger(0)
            val delays = Collections.synchronizedList(mutableListOf<Long>())
            try {
                val fetcher =
                    ChunkStreamFetcher { _, _, block ->
                        attempts.incrementAndGet()
                        block(null, 429, null)
                    }

                assertFailsWith<IOException> {
                    ChunkedFileDownloader.download(
                        url = "https://rr1.googlevideo.com/videoplayback?itag=137&clen=$totalSize",
                        file = outFile,
                        totalBytes = totalSize.toLong(),
                        fetcher = fetcher,
                        onProgress = {},
                        config =
                            ChunkDownloadConfig(
                                workerCount = 1,
                                maxAttempts = 3,
                                delayFn = { delays.add(it) },
                                jitter = { 0.0 },
                                ioDispatcher = Dispatchers.IO,
                                progressDispatcher = Dispatchers.Default,
                            ),
                    )
                }

                assertEquals(3, attempts.get())
                assertEquals(listOf(300L, 900L), delays)
            } finally {
                tmpDir.deleteRecursively()
            }
        }
}
