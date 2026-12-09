package com.vayunmathur.home.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.home.protocol.HomeFraming
import com.vayunmathur.home.protocol.HomeMessage
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Regression tests for framing errors, invalid ports, and broken-pipe handling in [Networking]. */
@RunWith(RobolectricTestRunner::class)
class HubConnectionResilienceTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun corruptFrameLengthClosesCleanlyWithoutUncaughtCrash() =
        runBlocking {
            val executor = Executors.newFixedThreadPool(2)
            val dispatcher = executor.asCoroutineDispatcher()
            val server = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
            val uncaught = AtomicInteger(0)
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { _, _ -> uncaught.incrementAndGet() }
            try {
                val peer =
                    thread(isDaemon = true) {
                        val accepted = server.accept()
                        val out = DataOutputStream(accepted.getOutputStream())
                        // Send an oversized length header that triggers HomeFraming's require().
                        out.writeInt(HomeFraming.MAX_FRAME_BYTES + 100)
                        out.flush()
                        accepted.close()
                    }
                val networking = Networking(context, dispatcher)
                val closedLatch = CountDownLatch(1)
                val closeCount = AtomicInteger(0)
                try {
                    val conn = networking.connect(DiscoveredHub("hub-1", "Hub", LOOPBACK, server.localPort))
                    conn.startReading {
                        closeCount.incrementAndGet()
                        closedLatch.countDown()
                    }
                    assertTrue(closedLatch.await(TIMEOUT_MS, TimeUnit.MILLISECONDS), "connection did not close")
                    peer.join(TIMEOUT_MS)
                    assertTrue(conn.isClosed)
                    assertEquals(1, closeCount.get())
                    assertEquals(0, uncaught.get(), "corrupt frame must not escape as uncaught exception")
                } finally {
                    networking.close()
                }
            } finally {
                Thread.setDefaultUncaughtExceptionHandler(previousHandler)
                server.close()
                executor.shutdownNow()
            }
        }

    @Test
    fun connectRejectsOutOfRangePortWithIOException() {
        runBlocking {
            val executor = Executors.newSingleThreadExecutor()
            val dispatcher = executor.asCoroutineDispatcher()
            val networking = Networking(context, dispatcher)
            try {
                assertFailsWith<IOException> {
                    networking.connect(DiscoveredHub("hub-1", "Hub", LOOPBACK, 70_000))
                }
                assertFailsWith<IOException> {
                    networking.connect(DiscoveredHub("hub-1", "Hub", LOOPBACK, -1))
                }
            } finally {
                networking.close()
                executor.shutdownNow()
            }
        }
    }

    @Test
    fun sendReturnsFalseWhenConnectionAlreadyClosed() =
        runBlocking {
            val executor = Executors.newFixedThreadPool(2)
            val dispatcher = executor.asCoroutineDispatcher()
            val server = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
            try {
                val peer =
                    thread(isDaemon = true) {
                        server.accept().close()
                    }
                val networking = Networking(context, dispatcher)
                try {
                    val conn = networking.connect(DiscoveredHub("hub-1", "Hub", LOOPBACK, server.localPort))
                    conn.close()
                    assertFalse(conn.send(HomeMessage.Ping(1L)))
                    peer.join(TIMEOUT_MS)
                } finally {
                    networking.close()
                }
            } finally {
                server.close()
                executor.shutdownNow()
            }
        }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val BACKLOG = 10
        const val TIMEOUT_MS = 5_000L
    }
}
