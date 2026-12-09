package com.vayunmathur.home.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.home.protocol.HomeCodec
import com.vayunmathur.home.protocol.HomeMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Threading regression guard for the NetworkOnMainThreadException crash:
 * tapping Connect ran `Socket.connect` on the main thread because
 * `Networking.connect` was a suspend function that never left its caller.
 * These tests drive connect/send from a named "caller" dispatcher and assert
 * the socket work is dispatched to the injected IO dispatcher instead.
 */
@RunWith(RobolectricTestRunner::class)
class NetworkingThreadingTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** Single-thread dispatcher that records the name of each thread it runs on. */
    private class RecordingDispatcher(
        threadName: String,
    ) : CoroutineDispatcher() {
        private val executor =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, threadName).apply { isDaemon = true }
            }
        val executedThreads = CopyOnWriteArrayList<String>()

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            executor.execute {
                executedThreads += Thread.currentThread().name
                block.run()
            }
        }

        fun shutdown() {
            executor.shutdown()
        }
    }

    @Test
    fun connectAndSendRunOnIoDispatcherNotCaller() =
        runBlocking {
            val io = RecordingDispatcher(IO_THREAD)
            val caller = RecordingDispatcher(CALLER_THREAD)
            val listener = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
            listener.soTimeout = SOCKET_TIMEOUT_MS
            try {
                val networking = Networking(context, io)
                val connection =
                    withContext(caller) {
                        assertTrue(
                            Thread.currentThread().name.startsWith(CALLER_THREAD),
                            "caller thread=${Thread.currentThread().name}",
                        )
                        networking.connect(DiscoveredHub(HUB_ID, HUB_NAME, LOOPBACK, listener.localPort))
                    }
                try {
                    assertFalse(connection.isClosed)
                    // The connect (and stream setup) must have been dispatched
                    // to the IO thread; the caller thread never ran it.
                    assertTrue(
                        io.executedThreads.isNotEmpty(),
                        "connect produced no IO dispatch; threads=${io.executedThreads}",
                    )
                    assertTrue(io.executedThreads.all { it == IO_THREAD }, "threads=${io.executedThreads}")

                    // A send from the caller thread must also hop to IO and
                    // deliver the framed Hello to the accepted peer.
                    lateinit var received: HomeMessage
                    val reader =
                        thread(isDaemon = true) {
                            val accepted = listener.accept()
                            val input = DataInputStream(accepted.getInputStream().buffered())
                            val length = input.readInt()
                            val body = ByteArray(length)
                            input.readFully(body)
                            received = HomeCodec.decode(body) ?: error("undecodable frame")
                            accepted.close()
                        }
                    withContext(caller) {
                        connection.send(HomeMessage.Hello(PROTOCOL_VERSION, CLIENT_NAME))
                    }
                    reader.join(JOIN_TIMEOUT_MS)
                    assertFalse(reader.isAlive, "peer did not receive the sent frame")
                    assertEquals(HomeMessage.Hello(PROTOCOL_VERSION, CLIENT_NAME), received)
                    assertTrue(io.executedThreads.all { it == IO_THREAD }, "threads=${io.executedThreads}")
                } finally {
                    connection.close()
                    networking.close()
                }
            } finally {
                listener.close()
                caller.shutdown()
                io.shutdown()
            }
        }

    @Test
    fun connectIsCancellableWhileWaitingForIo() {
        runBlocking {
            val io = RecordingDispatcher(IO_THREAD)
            val caller = RecordingDispatcher(CALLER_THREAD)
            val listener = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
            try {
                val networking = Networking(context, io)
                // Occupy the single IO thread so the connect cannot start:
                // cancelling the awaiting caller must cancel the operation
                // instead of leaving a blocking connect queued/on-device.
                val started = CountDownLatch(1)
                val release = CountDownLatch(1)
                val blocker =
                    CoroutineScope(io).launch {
                        started.countDown()
                        release.await(JOIN_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    }
                assertTrue(started.await(JOIN_TIMEOUT_MS, TimeUnit.MILLISECONDS))
                val deferred =
                    async(caller) {
                        networking.connect(DiscoveredHub(HUB_ID, HUB_NAME, LOOPBACK, listener.localPort))
                    }
                deferred.cancel()
                try {
                    withTimeout(JOIN_TIMEOUT_MS) {
                        assertFailsWith<CancellationException> { deferred.await() }
                    }
                } finally {
                    release.countDown()
                    blocker.join()
                    networking.close()
                }
            } finally {
                listener.close()
                caller.shutdown()
                io.shutdown()
            }
        }
    }

    private companion object {
        const val IO_THREAD = "home-io-test"
        const val CALLER_THREAD = "fake-main-test"
        const val LOOPBACK = "127.0.0.1"
        const val HUB_ID = "hub-test"
        const val HUB_NAME = "Test Hub"
        const val CLIENT_NAME = "Phone test"
        const val PROTOCOL_VERSION = 2
        const val BACKLOG = 50
        const val SOCKET_TIMEOUT_MS = 5_000
        const val JOIN_TIMEOUT_MS = 5_000L
    }
}
