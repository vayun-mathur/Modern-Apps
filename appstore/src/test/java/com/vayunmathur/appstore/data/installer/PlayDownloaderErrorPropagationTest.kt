package com.vayunmathur.appstore.data.installer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.data.play.PlayDownloadFile
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Verifies [PlayDownloader] preserves and propagates real transport [IOException]s
 * ([ConnectException], [SocketTimeoutException]) across retries instead of replacing
 * them with generic `"No response"` / `"Empty body"` placeholders.
 */
@RunWith(RobolectricTestRunner::class)
class PlayDownloaderErrorPropagationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `connect exception during openConnection preserves ConnectException instead of No response`() =
        runTest {
            val closedPort =
                ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val sleepCalls = AtomicInteger(0)
            val downloader =
                PlayDownloader(context).apply {
                    sleeper = { sleepCalls.incrementAndGet() }
                }

            val result =
                downloader.downloadFiles(
                    "com.example.connrefused",
                    1L,
                    listOf(
                        PlayDownloadFile(
                            name = "base.apk",
                            url = "http://127.0.0.1:$closedPort/base.apk",
                            sha256 = "",
                            sizeBytes = 1024L,
                        ),
                    ),
                )

            assertTrue(result.isFailure)
            val error = result.exceptionOrNull()
            assertIs<ConnectException>(error, "expected ConnectException, got $error")
            assertNotEquals("No response", error.message)
            assertTrue(
                !error.message.isNullOrBlank(),
                "ConnectException should keep its OS detail message",
            )
            assertEquals(3, sleepCalls.get(), "should retry transport aborts across all attempts")
        }

    @Test
    fun `socket timeout waiting for response headers preserves SocketTimeoutException`() =
        runTest {
            val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
            val accepted = CopyOnWriteArrayList<Socket>()
            val running = AtomicBoolean(true)
            val acceptThread =
                thread(isDaemon = true) {
                    while (running.get()) {
                        try {
                            accepted += server.accept()
                        } catch (_: IOException) {
                            break
                        }
                    }
                }
            try {
                val sleepCalls = AtomicInteger(0)
                val downloader =
                    PlayDownloader(context).apply {
                        readTimeoutMs = 150
                        sleeper = { sleepCalls.incrementAndGet() }
                    }

                val result =
                    downloader.downloadFiles(
                        "com.example.headertimeout",
                        1L,
                        listOf(
                            PlayDownloadFile(
                                name = "base.apk",
                                url = "http://127.0.0.1:${server.localPort}/base.apk",
                                sha256 = "",
                                sizeBytes = 1024L,
                            ),
                        ),
                    )

                assertTrue(result.isFailure)
                val error = result.exceptionOrNull()
                assertIs<SocketTimeoutException>(error, "expected SocketTimeoutException, got $error")
                assertNotEquals("No response", error.message)
                assertTrue(
                    !error.message.isNullOrBlank(),
                    "SocketTimeoutException should keep its detail message",
                )
                assertEquals(3, sleepCalls.get())
            } finally {
                running.set(false)
                server.close()
                accepted.forEach { runCatching { it.close() } }
                acceptThread.join(1000)
            }
        }

    @Test
    fun `socket timeout while reading response body preserves SocketTimeoutException`() =
        runTest {
            val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
            val accepted = CopyOnWriteArrayList<Socket>()
            val running = AtomicBoolean(true)
            val acceptThread =
                thread(isDaemon = true) {
                    while (running.get()) {
                        try {
                            val socket = server.accept()
                            accepted += socket
                            val out = socket.getOutputStream()
                            out.write(
                                "HTTP/1.1 200 OK\r\nContent-Length: 4096\r\nConnection: close\r\n\r\n"
                                    .toByteArray(Charsets.US_ASCII),
                            )
                            out.flush()
                        } catch (_: IOException) {
                            break
                        }
                    }
                }
            try {
                val downloader =
                    PlayDownloader(context).apply {
                        readTimeoutMs = 150
                        sleeper = {}
                    }

                val result =
                    downloader.downloadFiles(
                        "com.example.bodytimeout",
                        1L,
                        listOf(
                            PlayDownloadFile(
                                name = "base.apk",
                                url = "http://127.0.0.1:${server.localPort}/base.apk",
                                sha256 = "",
                                sizeBytes = 4096L,
                            ),
                        ),
                    )

                assertTrue(result.isFailure)
                val error = result.exceptionOrNull()
                assertIs<SocketTimeoutException>(error, "expected SocketTimeoutException, got $error")
                assertNotEquals("Empty body", error.message)
                assertNotEquals("No response", error.message)
            } finally {
                running.set(false)
                server.close()
                accepted.forEach { runCatching { it.close() } }
                acceptThread.join(1000)
            }
        }
}
