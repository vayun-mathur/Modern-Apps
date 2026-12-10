package com.vayunmathur.home.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.home.Route
import com.vayunmathur.home.data.HomePrefs
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.network.Networking
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.DeviceDto
import com.vayunmathur.home.protocol.HomeCodec
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HomeFraming
import com.vayunmathur.home.protocol.HomeMessage
import com.vayunmathur.home.protocol.HubSnapshotDto
import com.vayunmathur.home.protocol.OnOffCommand
import com.vayunmathur.home.protocol.RoomDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression tests for [HomeViewModel] session handshake, cancellation,
 * refusal handling, hub switching, and request-id attribution.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HomeViewModelSessionTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val mainDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun fastHelloAckAndSnapshotAreNeverDropped() =
        runBlocking {
            val executor = Executors.newFixedThreadPool(4)
            val networking = Networking(app, executor.asCoroutineDispatcher())
            val viewModel = HomeViewModel(app, HomePrefs(app), networking)
            val server = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
            val snapshot = HubSnapshotDto(hubId = "hub-fast", hubName = "Fast Hub")
            val serverDone = CountDownLatch(1)
            val serverThread =
                thread(isDaemon = true) {
                    val client = server.accept()
                    try {
                        val hello = readFrame(client)
                        assertTrue(hello is HomeMessage.Hello)
                        writeFrame(
                            client,
                            HomeMessage.HelloAck(
                                HomeContract.PROTOCOL_VERSION,
                                "hub-fast",
                                "Fast Hub",
                                listOf("onoff"),
                            ),
                        )
                        writeFrame(client, HomeMessage.Snapshot(snapshot))
                        serverDone.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    } finally {
                        client.close()
                    }
                }
            try {
                viewModel.connect(DiscoveredHub("hub-fast", "Fast Hub", LOOPBACK, server.localPort))
                awaitCondition {
                    viewModel.state.value.phase == ClientPhase.CONNECTED &&
                        viewModel.state.value.snapshot == snapshot
                }
                assertEquals(ClientPhase.CONNECTED, viewModel.state.value.phase)
                assertEquals(snapshot, viewModel.state.value.snapshot)
                assertEquals(setOf("onoff"), viewModel.state.value.capabilities)
            } finally {
                serverDone.countDown()
                viewModel.disconnect()
                networking.close()
                server.close()
                serverThread.join(TIMEOUT_MS)
                executor.shutdownNow()
            }
        }

    @Test
    fun refusedStopsReconnectingAndPreservesReason() =
        runBlocking {
            val executor = Executors.newFixedThreadPool(4)
            val networking = Networking(app, executor.asCoroutineDispatcher())
            val viewModel = HomeViewModel(app, HomePrefs(app), networking)
            val server = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
            val acceptCount = AtomicInteger(0)
            val serverThread =
                thread(isDaemon = true) {
                    server.soTimeout = ACCEPT_WINDOW_MS
                    while (true) {
                        val client =
                            try {
                                server.accept()
                            } catch (_: Exception) {
                                break
                            }
                        acceptCount.incrementAndGet()
                        runCatching {
                            readFrame(client)
                            writeFrame(client, HomeMessage.Refused("Hub rejected protocol"))
                        }
                        client.close()
                    }
                }
            try {
                viewModel.connect(DiscoveredHub("hub-refused", "Old Hub", LOOPBACK, server.localPort))
                awaitCondition {
                    viewModel.state.value.phase == ClientPhase.FAILED &&
                        viewModel.state.value.status == "Hub rejected protocol"
                }
                // Wait past ReconnectPolicy.BASE_DELAY_MS (1s) to prove no reconnect is attempted.
                serverThread.join(ACCEPT_WINDOW_MS + 300L)
                assertEquals(1, acceptCount.get(), "refused session must not auto-reconnect")
                assertEquals(ClientPhase.FAILED, viewModel.state.value.phase)
                assertEquals("Hub rejected protocol", viewModel.state.value.status)
            } finally {
                viewModel.disconnect()
                networking.close()
                server.close()
                executor.shutdownNow()
            }
        }

    @Test
    fun disconnectCancelsInFlightConnectAndNeverBecomesConnected() =
        runBlocking {
            val executor = Executors.newSingleThreadExecutor()
            val networking = Networking(app, executor.asCoroutineDispatcher())
            val viewModel = HomeViewModel(app, HomePrefs(app), networking)
            val server = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
            val ioStarted = CountDownLatch(1)
            val releaseIo = CountDownLatch(1)
            try {
                // Occupy the single IO thread so connect() stays in flight while disconnect() runs.
                executor.execute {
                    ioStarted.countDown()
                    releaseIo.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                }
                assertTrue(ioStarted.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))

                viewModel.connect(DiscoveredHub("hub-cancel", "Cancel Hub", LOOPBACK, server.localPort))
                viewModel.disconnect()
                releaseIo.countDown()

                // Give queued tasks a chance to drain.
                val drained = CountDownLatch(1)
                executor.execute { drained.countDown() }
                assertTrue(drained.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))

                assertEquals(ClientPhase.SEARCHING, viewModel.state.value.phase)
                assertNull(viewModel.state.value.connectedHub)
            } finally {
                releaseIo.countDown()
                viewModel.disconnect()
                networking.close()
                server.close()
                executor.shutdownNow()
            }
        }

    @Test
    fun switchingHubClearsPreviousSnapshotAndMatchesShareRequestIds() =
        runBlocking {
            val executor = Executors.newFixedThreadPool(4)
            val networking = Networking(app, executor.asCoroutineDispatcher())
            val viewModel = HomeViewModel(app, HomePrefs(app), networking)
            val serverA = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
            val snapshotA = HubSnapshotDto(hubId = "hub-a", hubName = "Hub A")
            val keepOpen = CountDownLatch(1)
            val serverThread =
                thread(isDaemon = true) {
                    val client = serverA.accept()
                    try {
                        assertTrue(readFrame(client) is HomeMessage.Hello)
                        writeFrame(client, HomeMessage.HelloAck(HomeContract.PROTOCOL_VERSION, "hub-a", "Hub A"))
                        writeFrame(client, HomeMessage.Snapshot(snapshotA))

                        val req1 = readFrame(client) as HomeMessage.OpenCommissioningWindow
                        val req2 = readFrame(client) as HomeMessage.OpenCommissioningWindow
                        assertEquals(1001L, req1.nodeId)
                        assertEquals(1002L, req2.nodeId)
                        // Reply to the FIRST request after the SECOND has already been sent.
                        writeFrame(
                            client,
                            HomeMessage.CommissioningWindowResult(
                                requestId = req1.requestId,
                                success = true,
                                manualCode = "34970112332",
                                qrCode = "MT:Y.K9042C00KA0648G00",
                            ),
                        )
                        keepOpen.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    } finally {
                        client.close()
                    }
                }
            try {
                viewModel.connect(DiscoveredHub("hub-a", "Hub A", LOOPBACK, serverA.localPort))
                awaitCondition { viewModel.state.value.snapshot == snapshotA }

                viewModel.openCommissioningWindow(1001L)
                viewModel.openCommissioningWindow(1002L)
                awaitCondition { viewModel.state.value.sharingCode != null }
                val share = viewModel.state.value.sharingCode
                assertNotNull(share)
                assertEquals(1001L, share.nodeId)
                assertEquals("34970112332", share.manualCode)

                // Connecting to a different hub must immediately drop Hub A's snapshot and sharing code.
                viewModel.connect(DiscoveredHub("hub-b", "Hub B", LOOPBACK, 1))
                assertNull(viewModel.state.value.snapshot)
                assertNull(viewModel.state.value.sharingCode)
                assertNull(viewModel.state.value.connectedHub)
            } finally {
                keepOpen.countDown()
                viewModel.disconnect()
                networking.close()
                serverA.close()
                serverThread.join(TIMEOUT_MS)
                executor.shutdownNow()
            }
        }

    @Test
    fun helloAckProtocolMismatchRefusesAndStopsReconnecting() =
        runBlocking {
            val executor = Executors.newFixedThreadPool(4)
            val networking = Networking(app, executor.asCoroutineDispatcher())
            val viewModel = HomeViewModel(app, HomePrefs(app), networking)
            val server = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
            val acceptCount = AtomicInteger(0)
            val serverThread =
                thread(isDaemon = true) {
                    server.soTimeout = ACCEPT_WINDOW_MS
                    while (true) {
                        val client =
                            try {
                                server.accept()
                            } catch (_: Exception) {
                                break
                            }
                        acceptCount.incrementAndGet()
                        runCatching {
                            readFrame(client)
                            writeFrame(
                                client,
                                HomeMessage.HelloAck(
                                    protocolVersion = HomeContract.PROTOCOL_VERSION + 1,
                                    hubId = "hub-mismatch",
                                    hubName = "Newer Hub",
                                ),
                            )
                        }
                        client.close()
                    }
                }
            try {
                assertTrue(
                    viewModel.connect(DiscoveredHub("hub-mismatch", "Newer Hub", LOOPBACK, server.localPort)),
                )
                awaitCondition { viewModel.state.value.phase == ClientPhase.FAILED }
                serverThread.join(ACCEPT_WINDOW_MS + 300L)
                assertEquals(1, acceptCount.get(), "version mismatch must not auto-reconnect")
                assertTrue(
                    viewModel.state.value.status
                        .contains("protocol v"),
                )
            } finally {
                viewModel.disconnect()
                networking.close()
                server.close()
                executor.shutdownNow()
            }
        }

    @Test
    fun commandsWaitForHandshakeAndSnapshotDeduplicatesAndInvalidConnectTearsDownSession() =
        runBlocking {
            val executor = Executors.newFixedThreadPool(4)
            val networking = Networking(app, executor.asCoroutineDispatcher())
            val viewModel = HomeViewModel(app, HomePrefs(app), networking)
            val server = ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK))
            val allowAck = CountDownLatch(1)
            val keepOpen = CountDownLatch(1)
            val firstFrameWasHello = CountDownLatch(1)
            val serverThread =
                thread(isDaemon = true) {
                    val client = server.accept()
                    try {
                        val first = readFrame(client)
                        if (first is HomeMessage.Hello) firstFrameWasHello.countDown()
                        allowAck.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        writeFrame(
                            client,
                            HomeMessage.HelloAck(HomeContract.PROTOCOL_VERSION, "hub-dedup", "Dedup Hub"),
                        )
                        writeFrame(
                            client,
                            HomeMessage.Snapshot(
                                HubSnapshotDto(
                                    hubId = "hub-dedup",
                                    hubName = "Dedup Hub",
                                    rooms = listOf(RoomDto("r1", "Living"), RoomDto("r1", "Living Duplicate")),
                                    devices =
                                        listOf(
                                            DeviceDto(nodeId = 10L, name = "Lamp", roomId = "r1"),
                                            DeviceDto(nodeId = 10L, name = "Lamp Duplicate", roomId = "r1"),
                                        ),
                                ),
                            ),
                        )
                        keepOpen.await(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    } finally {
                        client.close()
                    }
                }
            try {
                assertTrue(
                    viewModel.connect(DiscoveredHub("hub-dedup", "Dedup Hub", LOOPBACK, server.localPort)),
                )
                assertTrue(firstFrameWasHello.await(TIMEOUT_MS, TimeUnit.MILLISECONDS))
                // Before HelloAck arrives, commands must be blocked rather than racing ahead of handshake.
                viewModel.sendCommand(10L, 1, ClusterId.ON_OFF, OnOffCommand.ON)
                assertTrue(
                    viewModel.state.value.status
                        .contains("not sent"),
                )

                allowAck.countDown()
                awaitCondition { viewModel.state.value.snapshot != null }
                val snap = viewModel.state.value.snapshot
                assertNotNull(snap)
                assertEquals(1, snap.rooms.size)
                assertEquals(1, snap.devices.size)

                // Attempting to connect to an invalid hub must return false and tear down the active session.
                assertFalse(viewModel.connect(DiscoveredHub("bad", "Bad", "", 0)))
                assertEquals(ClientPhase.FAILED, viewModel.state.value.phase)
                assertNull(viewModel.state.value.snapshot)
                assertNull(viewModel.state.value.connectedHub)
            } finally {
                allowAck.countDown()
                keepOpen.countDown()
                viewModel.disconnect()
                networking.close()
                server.close()
                serverThread.join(TIMEOUT_MS)
                executor.shutdownNow()
            }
        }

    @Test
    fun hasLoadedFlipsTrueEvenWhenNoRememberedHubExists() =
        runBlocking {
            val executor = Executors.newSingleThreadExecutor()
            val networking = Networking(app, executor.asCoroutineDispatcher())
            val viewModel = HomeViewModel(app, HomePrefs(app), networking)
            try {
                awaitCondition { viewModel.hasLoaded.value }
                assertTrue(viewModel.hasLoaded.value)
                val encoded = Json.encodeToString(Route.serializer(), Route.Loading)
                assertEquals(Route.Loading, Json.decodeFromString(Route.serializer(), encoded))
            } finally {
                networking.close()
                executor.shutdownNow()
            }
        }

    private fun readFrame(socket: Socket): HomeMessage? {
        val input = DataInputStream(socket.getInputStream().buffered())
        val body = HomeFraming.read({ input.readInt() }, { input.readFully(it) }) ?: return null
        return HomeCodec.decode(body)
    }

    private fun writeFrame(
        socket: Socket,
        message: HomeMessage,
    ) {
        val out = DataOutputStream(socket.getOutputStream())
        out.write(HomeFraming.encode(HomeCodec.encode(message)))
        out.flush()
    }

    private fun awaitCondition(condition: () -> Boolean) {
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)
        while (!condition()) {
            assertTrue(System.nanoTime() < deadlineNanos, "timed out waiting for condition")
            Thread.sleep(POLL_MS)
        }
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val BACKLOG = 10
        const val TIMEOUT_MS = 5_000L
        const val ACCEPT_WINDOW_MS = 1_400
        const val POLL_MS = 10L
    }
}
