package com.vayunmathur.appstore.data.installer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import com.vayunmathur.appstore.data.DownloadCache
import com.vayunmathur.appstore.data.play.PlayDownloadFile
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Regression tests for [PlayDownloader]: path traversal rejection, stale oversize
 * `.tmp` cleanup (avoiding HTTP 416 loops), mismatched Content-Range rejection,
 * and truncated response detection.
 */
@RunWith(RobolectricTestRunner::class)
class PlayDownloaderSecurityAndResumeTest {
    private lateinit var server: HttpServer
    private lateinit var base: String
    private val payload = ByteArray(4096) { (it % 251).toByte() }
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/full") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            if (range != null) {
                exchange.sendResponseHeaders(416, -1)
            } else {
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { it.write(payload) }
            }
            exchange.close()
        }
        server.createContext("/bad-range") { exchange ->
            val part = payload.copyOfRange(0, 1000)
            exchange.responseHeaders.add("Content-Range", "bytes 0-999/${payload.size}")
            exchange.sendResponseHeaders(206, part.size.toLong())
            exchange.responseBody.use { it.write(part) }
            exchange.close()
        }
        server.createContext("/truncated") { exchange ->
            val partial = payload.copyOf(1000)
            exchange.sendResponseHeaders(200, partial.size.toLong())
            exchange.responseBody.use { it.write(partial) }
            exchange.close()
        }
        server.start()
        base = "http://127.0.0.1:${server.address.port}"
    }

    @AfterTest
    fun tearDown() = server.stop(0)

    @Test
    fun `path traversal play file names are rejected before writing`() =
        runTest {
            val pkg = "com.example.traversal"
            val escaped = File(context.cacheDir, "escaped-play.apk")
            escaped.delete()

            val result =
                PlayDownloader(context).downloadFiles(
                    pkg,
                    1L,
                    listOf(
                        PlayDownloadFile(
                            name = "../../../escaped-play.apk",
                            url = "$base/full",
                            sha256 = "",
                            sizeBytes = payload.size.toLong(),
                        ),
                    ),
                )
            assertTrue(result.isFailure)
            assertIs<SecurityException>(result.exceptionOrNull())
            assertFalse(escaped.exists())
        }

    @Test
    fun `stale tmp at or above expected size is discarded instead of triggering 416`() =
        runTest {
            val pkg = "com.example.stale416"
            val dir = DownloadCache.playDir(context.cacheDir, pkg, 2L).apply { mkdirs() }
            File(dir, "base.apk.tmp").writeBytes(ByteArray(payload.size + 128) { 1 })

            val result =
                PlayDownloader(context).downloadFiles(
                    pkg,
                    2L,
                    listOf(
                        PlayDownloadFile(
                            name = "base.apk",
                            url = "$base/full",
                            sha256 = "",
                            sizeBytes = payload.size.toLong(),
                        ),
                    ),
                )
            assertTrue(result.isSuccess, "failed: ${result.exceptionOrNull()}")
            assertContentEquals(payload, result.getOrThrow().single().readBytes())
        }

    @Test
    fun `mismatched content-range on 206 is rejected instead of corrupting file`() =
        runTest {
            val pkg = "com.example.badrange"
            val dir = DownloadCache.playDir(context.cacheDir, pkg, 3L).apply { mkdirs() }
            val tmp = File(dir, "base.apk.tmp").apply { writeBytes(payload.copyOf(2000)) }

            val result =
                PlayDownloader(context).downloadFiles(
                    pkg,
                    3L,
                    listOf(
                        PlayDownloadFile(
                            name = "base.apk",
                            url = "$base/bad-range",
                            sha256 = "",
                            sizeBytes = payload.size.toLong(),
                        ),
                    ),
                )
            assertTrue(result.isFailure)
            assertFalse(tmp.exists())
            assertFalse(File(dir, "base.apk").exists())
        }

    @Test
    fun `truncated response body fails instead of promoting incomplete apk`() =
        runTest {
            val pkg = "com.example.trunc"
            val dir = DownloadCache.playDir(context.cacheDir, pkg, 4L)
            dir.deleteRecursively()

            val result =
                PlayDownloader(context).downloadFiles(
                    pkg,
                    4L,
                    listOf(
                        PlayDownloadFile(
                            name = "base.apk",
                            url = "$base/truncated",
                            sha256 = "",
                            sizeBytes = payload.size.toLong(),
                        ),
                    ),
                )
            assertTrue(result.isFailure)
            assertFalse(File(dir, "base.apk").exists())
        }
}
