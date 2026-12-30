package com.vayunmathur.library.downloadservice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ParallelDownloadTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val ds: DataStoreUtils = DataStoreUtils.getInstance(context)

    private val origMin = ParallelRangeDownloader.minParallelBytes
    private val origChunk = ParallelRangeDownloader.chunkSizeBytes
    private val origConc = ParallelRangeDownloader.parallelConnections

    @AfterTest
    fun restoreThresholds() {
        ParallelRangeDownloader.minParallelBytes = origMin
        ParallelRangeDownloader.chunkSizeBytes = origChunk
        ParallelRangeDownloader.parallelConnections = origConc
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun rangeServer(
        payloadRef: AtomicReference<ByteArray>,
        etagRef: AtomicReference<String?> = AtomicReference("\"v1\""),
        acceptsRanges: Boolean = true,
        failFirstChunkIndex: AtomicInteger? = null,
    ): Triple<HttpServer, AtomicInteger, ConcurrentHashMap<String, Int>> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newFixedThreadPool(8)
        val rangeHits = AtomicInteger(0)
        val seenRanges = ConcurrentHashMap<String, Int>()
        server.createContext("/") { ex ->
            val payload = payloadRef.get()
            val etag = etagRef.get()
            if (etag != null) ex.responseHeaders.set("ETag", etag)
            if (acceptsRanges) ex.responseHeaders.set("Accept-Ranges", "bytes")
            if (ex.requestMethod == "HEAD") {
                ex.responseHeaders.set("Content-Length", payload.size.toString())
                ex.sendResponseHeaders(200, -1)
                ex.close()
                return@createContext
            }
            val range = ex.requestHeaders.getFirst("Range")
            val ifRange = ex.requestHeaders.getFirst("If-Range")
            val etagOk = ifRange == null || ifRange == etag
            if (range != null && acceptsRanges && etagOk) {
                rangeHits.incrementAndGet()
                seenRanges.merge(range, 1, Int::plus)
                val spec = range.removePrefix("bytes=")
                val parts = spec.split("-")
                val start = parts[0].toInt()
                val end = if (parts.size > 1 && parts[1].isNotEmpty()) parts[1].toInt() else payload.size - 1
                if (failFirstChunkIndex != null && failFirstChunkIndex.compareAndSet(start, -1)) {
                    ex.sendResponseHeaders(500, -1)
                    ex.close()
                    return@createContext
                }
                val slice = payload.copyOfRange(start, end + 1)
                ex.responseHeaders.set("Content-Range", "bytes $start-$end/${payload.size}")
                ex.sendResponseHeaders(206, slice.size.toLong())
                ex.responseBody.use { it.write(slice) }
            } else {
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
        }
        server.start()
        return Triple(server, rangeHits, seenRanges)
    }

    @Test
    fun parallelDownloadWithKnownSizeUsesMultipleRangesAndVerifies() =
        runBlocking<Unit> {
            ParallelRangeDownloader.minParallelBytes = 16_384L
            ParallelRangeDownloader.chunkSizeBytes = 4_096L
            ParallelRangeDownloader.parallelConnections = 6

            val payload = ByteArray(40_000) { ((it * 31 + 7) and 0xFF).toByte() }
            val (server, rangeHits, _) = rangeServer(AtomicReference(payload))
            val dir =
                kotlin.io.path
                    .createTempDirectory("dl_par_known")
                    .toFile()
            try {
                val spec =
                    DownloadSpec(
                        fileName = "big.bin",
                        description = "Big",
                        url = "http://127.0.0.1:${server.address.port}/big.bin",
                        sha256 = sha256(payload),
                        expectedBytes = payload.size.toLong(),
                    )
                assertTrue(runDownloadsCore(context, ds, listOf(spec), dir))
                assertEquals(10, rangeHits.get(), "40,000 B / 4,096 B = 10 range chunks")
                assertTrue(File(dir, "big.bin").readBytes().contentEquals(payload))
                assertFalse(File(dir, "big.bin.part").exists())
                assertFalse(File(dir, "big.bin.part.chunks").exists())
            } finally {
                server.stop(0)
            }
        }

    @Test
    fun parallelUpgradeWithUnknownExpectedBytesSkipsHeadProbe() =
        runBlocking<Unit> {
            ParallelRangeDownloader.minParallelBytes = 16_384L
            ParallelRangeDownloader.chunkSizeBytes = 4_096L
            ParallelRangeDownloader.parallelConnections = 6

            val payload = ByteArray(32_768) { ((it * 17 + 3) and 0xFF).toByte() }
            val (server, rangeHits, _) = rangeServer(AtomicReference(payload))
            val dir =
                kotlin.io.path
                    .createTempDirectory("dl_par_upgrade")
                    .toFile()
            try {
                val spec =
                    DownloadSpec(
                        fileName = "unknown_big.bin",
                        description = "UnknownBig",
                        url = "http://127.0.0.1:${server.address.port}/unknown_big.bin",
                        sha256 = sha256(payload),
                        expectedBytes = null,
                    )
                assertTrue(runDownloadsCore(context, ds, listOf(spec), dir))
                // Chunk 0 came from the initial GET 200; chunks 1..7 came from 7 Range GETs.
                assertEquals(7, rangeHits.get())
                assertTrue(File(dir, "unknown_big.bin").readBytes().contentEquals(payload))
            } finally {
                server.stop(0)
            }
        }

    @Test
    fun fallsBackToSingleStreamWhenServerOmitsAcceptRanges() =
        runBlocking<Unit> {
            ParallelRangeDownloader.minParallelBytes = 8_192L
            ParallelRangeDownloader.chunkSizeBytes = 4_096L

            val payload = ByteArray(20_000) { (it and 0xFF).toByte() }
            val (server, rangeHits, _) = rangeServer(AtomicReference(payload), acceptsRanges = false)
            val dir =
                kotlin.io.path
                    .createTempDirectory("dl_par_fallback")
                    .toFile()
            try {
                val spec =
                    DownloadSpec(
                        fileName = "noranges.bin",
                        description = "NoRanges",
                        url = "http://127.0.0.1:${server.address.port}/noranges.bin",
                        sha256 = sha256(payload),
                        expectedBytes = payload.size.toLong(),
                    )
                assertTrue(runDownloadsCore(context, ds, listOf(spec), dir))
                assertEquals(0, rangeHits.get())
                assertTrue(File(dir, "noranges.bin").readBytes().contentEquals(payload))
            } finally {
                server.stop(0)
            }
        }

    @Test
    fun fetchRangesFetchesArbitraryRangesInParallelWithRetry() =
        runBlocking<Unit> {
            val payload = ByteArray(32_768) { ((it * 13 + 5) and 0xFF).toByte() }
            val failOnce = AtomicInteger(8_192)
            val (server, rangeHits, _) =
                rangeServer(
                    AtomicReference(payload),
                    failFirstChunkIndex = failOnce,
                )
            try {
                val ranges =
                    listOf(
                        ByteRange(0L, 4_096L),
                        ByteRange(8_192L, 4_096L),
                        ByteRange(20_000L, 2_500L),
                        ByteRange(28_000L, 4_768L),
                    )
                val received = ConcurrentHashMap<Int, ByteArray>()
                val validator =
                    ParallelRangeDownloader.fetchRanges(
                        url = "http://127.0.0.1:${server.address.port}/archive.mamaps",
                        ranges = ranges,
                        concurrency = 4,
                    ) { idx, _, bytes ->
                        received[idx] = bytes
                    }
                assertEquals("\"v1\"", validator)
                assertEquals(5, rangeHits.get(), "4 ranges + 1 retry for the injected 500")
                ranges.forEachIndexed { idx, r ->
                    val expected = payload.copyOfRange(r.offset.toInt(), (r.offset + r.length).toInt())
                    assertTrue(received[idx]!!.contentEquals(expected), "range $idx mismatch")
                }
            } finally {
                server.stop(0)
            }
        }
}
