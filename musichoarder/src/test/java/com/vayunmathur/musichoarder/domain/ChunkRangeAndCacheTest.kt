package com.vayunmathur.musichoarder.domain

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class ChunkRangeAndCacheTest {
    @Test
    fun planChunks_alignsBoundariesAndClampsLastChunk() {
        val chunkSize = 2L * 1024L * 1024L // 2 MiB
        val total = (5L * 1024L * 1024L) + 123L // 5 MiB + 123 bytes -> 3 chunks
        val chunks = ChunkRangePlanner.planChunks(total, chunkSize)

        assertEquals(3, chunks.size)
        assertEquals(ByteChunk(0, 0L, chunkSize - 1L), chunks[0])
        assertEquals(ByteChunk(1, chunkSize, 2L * chunkSize - 1L), chunks[1])
        assertEquals(ByteChunk(2, 2L * chunkSize, total - 1L), chunks[2])
        assertEquals(total, chunks.sumOf { it.length })
    }

    @Test
    fun planChunks_handlesExactMultiplesSubChunkAndZero() {
        val exact = ChunkRangePlanner.planChunks(4_000L, 1_000L)
        assertEquals(4, exact.size)
        assertEquals(3_999L, exact.last().endInclusive)

        val small = ChunkRangePlanner.planChunks(512L, ChunkRangePlanner.DEFAULT_CHUNK_BYTES)
        assertEquals(1, small.size)
        assertEquals(ByteChunk(0, 0L, 511L), small[0])

        assertTrue(ChunkRangePlanner.planChunks(0L).isEmpty())
    }

    @Test
    fun buildRangeUrl_appendsOrReplacesRangeParameterCleanly() {
        val chunk = ByteChunk(1, 2_097_152L, 4_194_303L)
        val fresh = ChunkRangePlanner.buildRangeUrl("https://rr1.googlevideo.com/videoplayback?itag=140&n=abc", chunk)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=140&n=abc&range=2097152-4194303", fresh)

        val replaced =
            ChunkRangePlanner.buildRangeUrl(
                "https://rr1.googlevideo.com/videoplayback?itag=140&range=0-100&mime=audio",
                chunk,
            )
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=140&mime=audio&range=2097152-4194303", replaced)
        assertEquals("bytes=2097152-4194303", ChunkRangePlanner.buildRangeHeader(chunk))
    }

    @Test
    fun executeWithRetry_retriesFailedChunkWithExponentialBackoffAndSucceeds() =
        runTest {
            val chunk = ByteChunk(0, 0L, 1023L)
            val attempts = AtomicInteger(0)
            val recordedDelays = mutableListOf<Long>()
            val expected = byteArrayOf(1, 2, 3, 4)

            val result =
                ChunkRangePlanner.executeWithRetry(
                    chunk = chunk,
                    maxRetries = 3,
                    baseDelayMs = 100L,
                    sleep = { ms -> recordedDelays.add(ms) },
                ) {
                    val current = attempts.incrementAndGet()
                    if (current < 3) throw IOException("Transient 503 on attempt $current")
                    expected
                }

            assertArrayEquals(expected, result)
            assertEquals(3, attempts.get())
            assertEquals(listOf(100L, 200L), recordedDelays)
        }

    @Test
    fun artworkMemoryCache_coalesces15ConcurrentAlbumTrackRequestsIntoSingleFetch() =
        runTest {
            val cache = ArtworkMemoryCache(maxEntries = 16, maxTotalBytes = 1024L * 1024L)
            val fetchCalls = AtomicInteger(0)
            val albumCoverUrl = "https://lh3.googleusercontent.com/cover-discovery=w1200-h1200-l90-rj"
            val payload = ByteArray(256) { 0x7F }

            val results =
                (1..15)
                    .map {
                        async {
                            cache.getOrFetch(albumCoverUrl) {
                                fetchCalls.incrementAndGet()
                                delay(25L)
                                payload
                            }
                        }
                    }.awaitAll()

            assertEquals(1, fetchCalls.get())
            assertEquals(1, cache.size())
            for (bytes in results) {
                assertArrayEquals(payload, bytes)
            }

            // Subsequent sequential read hits LRU cache with 0 additional fetches
            val cached =
                cache.getOrFetch(albumCoverUrl) {
                    fetchCalls.incrementAndGet()
                    payload
                }
            assertEquals(1, fetchCalls.get())
            assertArrayEquals(payload, cached)
        }

    @Test
    fun artworkMemoryCache_evictsOldestEntryWhenMaxEntriesExceeded() =
        runTest {
            val cache = ArtworkMemoryCache(maxEntries = 2, maxTotalBytes = 10_000L)
            val fetches = AtomicInteger(0)
            cache.getOrFetch("url-a") {
                fetches.incrementAndGet()
                byteArrayOf(1)
            }
            cache.getOrFetch("url-b") {
                fetches.incrementAndGet()
                byteArrayOf(2)
            }
            cache.getOrFetch("url-c") {
                fetches.incrementAndGet()
                byteArrayOf(3)
            }

            assertEquals(2, cache.size())
            assertEquals(3, fetches.get())

            // url-a was evicted so fetching it again triggers a new fetch
            cache.getOrFetch("url-a") {
                fetches.incrementAndGet()
                byteArrayOf(1)
            }
            assertEquals(4, fetches.get())
        }
}
