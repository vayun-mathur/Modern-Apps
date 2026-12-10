package com.vayunmathur.library.wearlink

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal const val TEST_APP_ID = "watch_conduit"
internal const val TEST_PKG = "com.vayunmathur.watch"
internal val TEST_CERT: String = WearLinkHandshake.certHashHex("test-signing-cert".encodeToByteArray())
internal val TEST_WATCH_PEER = BondedPeer("AA:BB:CC:DD:EE:01", "Pixel Watch")
internal val TEST_FAST_TIMINGS =
    WearLinkTimings(
        handshakeTimeoutMillis = 500L,
        keepaliveIntervalMillis = 120L,
        keepaliveTimeoutMillis = 120L,
        reconcileTimeoutMillis = 120L,
        shortSessionMillis = 300L,
        streamAckWaitMillis = 200L,
        backoffBaseMillis = 80L,
        backoffMaxMillis = 320L,
    )

/** Thread-safe in-memory byte pipe with instant close wakeup (unlike PipedInputStream). */
internal class TestBytePipe {
    private val lock = ReentrantLock()
    private val condition = lock.newCondition()
    private val buffer = ArrayDeque<Byte>()
    private var closed = false
    private var eof = false

    @Volatile
    var failNextWrite = false

    @Volatile
    var blockWrites = false

    @Volatile
    var lastWriteThreadName: String? = null

    val input: InputStream =
        object : InputStream() {
            override fun read(): Int {
                val single = ByteArray(1)
                val n = read(single, 0, 1)
                return if (n < 0) -1 else single[0].toInt() and 0xFF
            }

            override fun read(
                b: ByteArray,
                off: Int,
                len: Int,
            ): Int {
                if (len == 0) return 0
                return lock.withLock {
                    while (buffer.isEmpty() && !closed && !eof) {
                        try {
                            condition.await()
                        } catch (_: InterruptedException) {
                            throw IOException("interrupted")
                        }
                    }
                    if (buffer.isEmpty()) {
                        if (closed) throw IOException("socket closed")
                        return@withLock -1
                    }
                    var count = 0
                    while (count < len && buffer.isNotEmpty()) {
                        b[off + count] = buffer.removeFirst()
                        count++
                    }
                    condition.signalAll()
                    count
                }
            }

            override fun close() = closePipe()
        }

    val output: OutputStream =
        object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(
                b: ByteArray,
                off: Int,
                len: Int,
            ) {
                lastWriteThreadName = Thread.currentThread().name
                if (failNextWrite) throw IOException("injected write failure")
                lock.withLock {
                    while (blockWrites && !closed) {
                        try {
                            condition.await()
                        } catch (_: InterruptedException) {
                            throw IOException("interrupted")
                        }
                    }
                    if (closed || eof) throw IOException("socket closed")
                    for (i in 0 until len) buffer.addLast(b[off + i])
                    condition.signalAll()
                }
            }

            override fun close() = finishOutput()
        }

    fun finishOutput() {
        lock.withLock {
            eof = true
            condition.signalAll()
        }
    }

    fun closePipe() {
        lock.withLock {
            closed = true
            condition.signalAll()
        }
    }
}

internal class TestPipeSocket(
    override val peerLabel: String,
    val readPipe: TestBytePipe,
    val writePipe: TestBytePipe,
) : WearLinkSocket {
    val closedFlag = AtomicBoolean(false)
    override val input: InputStream = readPipe.input
    override val output: OutputStream = writePipe.output

    override fun close() {
        closedFlag.set(true)
        readPipe.closePipe()
        writePipe.closePipe()
    }
}

internal fun testSocketPair(
    clientLabel: String = "watch",
    serverLabel: String = "phone",
): Pair<TestPipeSocket, TestPipeSocket> {
    val c2s = TestBytePipe()
    val s2c = TestBytePipe()
    return TestPipeSocket(clientLabel, s2c, c2s) to TestPipeSocket(serverLabel, c2s, s2c)
}

internal class TestQueueServerSocket : WearLinkServerSocket {
    private val incoming = LinkedBlockingQueue<Any>()
    private val sentinel = Any()
    val closedFlag = AtomicBoolean(false)

    fun enqueue(socket: WearLinkSocket) {
        incoming.put(socket)
    }

    override fun accept(): WearLinkSocket {
        if (closedFlag.get()) throw IOException("server closed")
        val item =
            try {
                incoming.take()
            } catch (_: InterruptedException) {
                throw IOException("server interrupted")
            }
        if (item === sentinel || closedFlag.get()) throw IOException("server closed")
        return item as WearLinkSocket
    }

    override fun close() {
        if (closedFlag.compareAndSet(false, true)) {
            incoming.offer(sentinel)
        }
    }
}

internal class TestBridgeTransport(
    private val peer: BondedPeer = TEST_WATCH_PEER,
    private val onConnect: (() -> WearLinkSocket)? = null,
    private val onListen: (() -> WearLinkServerSocket)? = null,
    private val bondedProvider: () -> List<BondedPeer> = { listOf(peer) },
) : WearLinkTransport {
    val server = TestQueueServerSocket()

    override fun isAvailable(): Boolean = true

    override fun bondedPeers(): List<BondedPeer> = bondedProvider()

    override fun connect(
        peer: BondedPeer,
        serviceUuid: UUID,
    ): WearLinkSocket {
        onConnect?.let { return it() }
        val (client, srv) = testSocketPair(peer.label, "phone")
        server.enqueue(srv)
        return client
    }

    override fun listen(
        serviceUuid: UUID,
        serviceName: String,
    ): WearLinkServerSocket = onListen?.invoke() ?: server

    override fun serviceProof(
        peer: BondedPeer,
        serviceUuid: UUID,
    ): ServiceProof = if (serviceUuid == WearLinkProtocol.SERVICE_UUID) ServiceProof.PROVEN else ServiceProof.ABSENT
}

internal fun awaitCondition(
    timeoutMs: Long = 3_000L,
    predicate: () -> Boolean,
): Boolean {
    val deadline = System.nanoTime() + timeoutMs * 1_000_000L
    while (System.nanoTime() < deadline) {
        if (predicate()) return true
        Thread.sleep(10)
    }
    return predicate()
}

internal fun testWearLinkNode(
    role: WearLinkRole,
    transport: WearLinkTransport,
    listener: WearLinkListener = object : WearLinkListener {},
    timings: WearLinkTimings = TEST_FAST_TIMINGS,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
): WearLinkNode =
    WearLinkNode(
        appId = TEST_APP_ID,
        listener = listener,
        role = role,
        transport = transport,
        certHashHex = TEST_CERT,
        packageName = TEST_PKG,
        parentScope = scope,
        peerCache = InMemoryPeerAddressCache(),
        timings = timings,
    )

internal fun completeTestClientHandshake(
    client: TestPipeSocket,
    seed: Int,
) {
    val nonce = ByteArray(WearLinkHandshake.NONCE_BYTES) { (it + seed).toByte() }
    val hello =
        HelloMessage(
            WearLinkProtocol.PROTOCOL_VERSION,
            TEST_APP_ID,
            TEST_PKG,
            "client-$seed",
            nonce,
            WearLinkHandshake.token(TEST_CERT, nonce, TEST_APP_ID, WearLinkRole.PHONE, HandshakeStage.INIT_HELLO),
            WearLinkRole.PHONE,
        )
    FrameCodec.encode(WearLinkFrame(FrameType.HELLO, 0, "", hello.encode()), client.output)
    val ackFrame = FrameCodec.decode(client.input)
    assertNotNull(ackFrame)
    assertEquals(FrameType.HELLO_ACK, ackFrame.type)
    val ack = HelloMessage.decode(ackFrame.body)!!
    val confirm =
        HelloMessage(
            WearLinkProtocol.PROTOCOL_VERSION,
            TEST_APP_ID,
            TEST_PKG,
            "client-$seed",
            ack.nonce,
            WearLinkHandshake.token(
                TEST_CERT,
                nonce + ack.nonce,
                TEST_APP_ID,
                WearLinkRole.PHONE,
                HandshakeStage.INIT_CONFIRM,
            ),
            WearLinkRole.PHONE,
        )
    FrameCodec.encode(WearLinkFrame(FrameType.HELLO_ACK, 0, "", confirm.encode()), client.output)
}

class WearLinkNodeTest {
    @Test
    fun `three-way handshake connects phone and watch and delivers 256 KiB messages and streams`() =
        runBlocking {
            val bridge = TestBridgeTransport()
            val receivedMsg = AtomicReference<ByteArray?>(null)
            val streamBytes = ByteArrayOutputStream()
            val streamVerified = AtomicReference<Boolean?>(null)
            val streamDone = CountDownLatch(1)

            val watchListener =
                object : WearLinkListener {
                    override fun onMessage(
                        path: String,
                        body: ByteArray,
                    ) {
                        if (path == "/communicate/thread-page") receivedMsg.set(body)
                    }

                    override fun onRequest(
                        path: String,
                        body: ByteArray,
                    ): ByteArray? = if (path == "/echo") body else null

                    override fun onStreamOpen(
                        path: String,
                        header: StreamHeader,
                    ): StreamSink =
                        object : StreamSink {
                            override fun write(
                                bytes: ByteArray,
                                offset: Long,
                            ) {
                                streamBytes.write(bytes)
                            }

                            override fun close(verified: Boolean) {
                                streamVerified.set(verified)
                                streamDone.countDown()
                            }
                        }
                }

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val watch = testWearLinkNode(WearLinkRole.WATCH, bridge, watchListener, scope = scope)
            val phone = testWearLinkNode(WearLinkRole.PHONE, bridge, scope = scope)
            try {
                watch.start()
                phone.start()
                assertTrue(awaitCondition { phone.isConnected && watch.isConnected })

                val bigPayload = ByteArray(WearLinkProtocol.MAX_MESSAGE_BYTES) { (it % 251).toByte() }
                assertTrue(phone.sendMessage("/communicate/thread-page", bigPayload, requireAck = true))
                assertTrue(awaitCondition { receivedMsg.get() != null })
                assertTrue(bigPayload.contentEquals(receivedMsg.get()!!))

                val reply = phone.request("/echo", "ping-body".encodeToByteArray())
                assertEquals("ping-body", reply?.decodeToString())

                val data = ByteArray(40_000) { ((it * 7) % 251).toByte() }
                val source =
                    object : StreamSource {
                        override val size: Long = data.size.toLong()
                        override val sha256: String = Sha256.hex(data)

                        override fun readAt(
                            offset: Long,
                            length: Int,
                        ): ByteArray = data.copyOfRange(offset.toInt(), offset.toInt() + length)
                    }
                assertTrue(phone.sendStream("/apk", source))
                assertTrue(streamDone.await(3, TimeUnit.SECONDS))
                assertEquals(true, streamVerified.get())
                assertTrue(data.contentEquals(streamBytes.toByteArray()))
            } finally {
                phone.stop()
                watch.stop()
                scope.cancel()
            }
        }

    @Test
    fun `acceptor rejects wrong frame type, replayed hello, and reflected hello ack in leg 3`() {
        val bridge = TestBridgeTransport()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val watch = testWearLinkNode(WearLinkRole.WATCH, bridge, scope = scope)
        try {
            watch.start()

            val nonce1 = ByteArray(WearLinkHandshake.NONCE_BYTES) { (it + 1).toByte() }
            val hello1 =
                HelloMessage(
                    WearLinkProtocol.PROTOCOL_VERSION,
                    TEST_APP_ID,
                    TEST_PKG,
                    "p1",
                    nonce1,
                    WearLinkHandshake.token(
                        TEST_CERT,
                        nonce1,
                        TEST_APP_ID,
                        WearLinkRole.PHONE,
                        HandshakeStage.INIT_HELLO,
                    ),
                    WearLinkRole.PHONE,
                )

            // 1. Wrong frame type (HELLO_ACK instead of HELLO) is rejected.
            val (c1, s1) = testSocketPair()
            bridge.server.enqueue(s1)
            FrameCodec.encode(WearLinkFrame(FrameType.HELLO_ACK, 0, "", hello1.encode()), c1.output)
            assertTrue(awaitCondition { s1.closedFlag.get() })
            assertFalse(watch.isConnected)
            c1.close()

            // 2. Valid HELLO but reflecting watch's HELLO_ACK back as leg 3 fails.
            val (c2, s2) = testSocketPair()
            bridge.server.enqueue(s2)
            FrameCodec.encode(WearLinkFrame(FrameType.HELLO, 0, "", hello1.encode()), c2.output)
            val ackFrame = FrameCodec.decode(c2.input)
            assertNotNull(ackFrame)
            assertEquals(FrameType.HELLO_ACK, ackFrame.type)
            FrameCodec.encode(ackFrame, c2.output)
            assertTrue(awaitCondition { s2.closedFlag.get() })
            assertFalse(watch.isConnected)
            c2.close()

            // 3. Replaying the same HELLO nonce is rejected immediately without HELLO_ACK.
            val (c3, s3) = testSocketPair()
            bridge.server.enqueue(s3)
            FrameCodec.encode(WearLinkFrame(FrameType.HELLO, 0, "", hello1.encode()), c3.output)
            assertTrue(awaitCondition { s3.closedFlag.get() })
            assertFalse(watch.isConnected)
            c3.close()
        } finally {
            watch.stop()
            scope.cancel()
        }
    }

    @Test
    fun `initiator rejects wrong frame type and empty-nonce reflection`() {
        val attempts = AtomicInteger(0)
        val clientSockets = CopyOnWriteArrayList<TestPipeSocket>()
        val serverSockets = CopyOnWriteArrayList<TestPipeSocket>()
        val transport =
            TestBridgeTransport(
                onConnect = {
                    val attempt = attempts.incrementAndGet()
                    val (client, srv) = testSocketPair()
                    clientSockets.add(client)
                    serverSockets.add(srv)
                    Thread {
                        runCatching {
                            val helloFrame = FrameCodec.decode(srv.input) ?: return@runCatching
                            if (attempt == 1) {
                                FrameCodec.encode(helloFrame, srv.output)
                            } else {
                                val hello = HelloMessage.decode(helloFrame.body)!!
                                val badAck = hello.copy(nonce = ByteArray(0), role = WearLinkRole.WATCH)
                                FrameCodec.encode(
                                    WearLinkFrame(FrameType.HELLO_ACK, 0, "", badAck.encode()),
                                    srv.output,
                                )
                            }
                        }
                    }.start()
                    client
                },
            )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val phone = testWearLinkNode(WearLinkRole.PHONE, transport, scope = scope)
        try {
            phone.start()
            assertTrue(awaitCondition { attempts.get() >= 2 })
            assertTrue(
                awaitCondition {
                    clientSockets.size >= 2 &&
                        clientSockets[0].closedFlag.get() &&
                        clientSockets[1].closedFlag.get()
                },
            )
            assertFalse(phone.isConnected)
        } finally {
            phone.stop()
            serverSockets.forEach { it.close() }
            scope.cancel()
        }
    }

    @Test
    fun `keepalive keeps idle session alive with pong and closes silent half-open peer`() {
        val bridge = TestBridgeTransport()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val timings = TEST_FAST_TIMINGS.copy(keepaliveIntervalMillis = 80L, keepaliveTimeoutMillis = 100L)
        val watch = testWearLinkNode(WearLinkRole.WATCH, bridge, timings = timings, scope = scope)
        val phone = testWearLinkNode(WearLinkRole.PHONE, bridge, timings = timings, scope = scope)
        try {
            watch.start()
            phone.start()
            assertTrue(awaitCondition { phone.isConnected && watch.isConnected })
            Thread.sleep(320)
            assertTrue(phone.isConnected)
            assertTrue(watch.isConnected)
        } finally {
            phone.stop()
            watch.stop()
            scope.cancel()
        }

        val silentClientClosed = AtomicBoolean(false)
        val silentTransport =
            TestBridgeTransport(
                onConnect = {
                    val (client, srv) = testSocketPair()
                    Thread {
                        runCatching {
                            val hf = FrameCodec.decode(srv.input) ?: return@runCatching
                            val h = HelloMessage.decode(hf.body)!!
                            val ackNonce = ByteArray(WearLinkHandshake.NONCE_BYTES) { (it + 5).toByte() }
                            val ack =
                                HelloMessage(
                                    WearLinkProtocol.PROTOCOL_VERSION,
                                    TEST_APP_ID,
                                    TEST_PKG,
                                    "silent-watch",
                                    ackNonce,
                                    WearLinkHandshake.token(
                                        TEST_CERT,
                                        h.nonce + ackNonce,
                                        TEST_APP_ID,
                                        WearLinkRole.WATCH,
                                        HandshakeStage.ACCEPT_ACK,
                                    ),
                                    WearLinkRole.WATCH,
                                )
                            FrameCodec.encode(WearLinkFrame(FrameType.HELLO_ACK, 0, "", ack.encode()), srv.output)
                            FrameCodec.decode(srv.input)
                            while (FrameCodec.decode(srv.input) != null) {
                                // Ignore PINGs to simulate half-open RFCOMM.
                            }
                        }
                        silentClientClosed.set(true)
                    }.start()
                    client
                },
            )
        val silentScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val silentPhone =
            testWearLinkNode(
                WearLinkRole.PHONE,
                silentTransport,
                timings = TEST_FAST_TIMINGS.copy(keepaliveIntervalMillis = 60L, keepaliveTimeoutMillis = 80L),
                scope = silentScope,
            )
        try {
            silentPhone.start()
            assertTrue(awaitCondition { silentPhone.isConnected })
            assertTrue(awaitCondition(2_000L) { silentClientClosed.get() })
        } finally {
            silentPhone.stop()
            silentScope.cancel()
        }
    }

    @Test
    fun `session closes immediately when write throws IOException`() =
        runBlocking {
            val lastClientSocket = AtomicReference<TestPipeSocket?>(null)
            val bridge = TestBridgeTransport()
            val phoneTransport =
                TestBridgeTransport(
                    onConnect = {
                        val (client, srv) = testSocketPair()
                        lastClientSocket.set(client)
                        bridge.server.enqueue(srv)
                        client
                    },
                )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val watch = testWearLinkNode(WearLinkRole.WATCH, bridge, scope = scope)
            val phone = testWearLinkNode(WearLinkRole.PHONE, phoneTransport, scope = scope)
            try {
                watch.start()
                phone.start()
                assertTrue(awaitCondition { phone.isConnected && watch.isConnected })
                val sock = lastClientSocket.get()!!
                sock.writePipe.failNextWrite = true
                assertFalse(phone.sendMessage("/fail", "boom".encodeToByteArray()))
                assertTrue(sock.closedFlag.get())
            } finally {
                phone.stop()
                watch.stop()
                scope.cancel()
            }
        }

    @Test
    fun `watch reconciles stale session before HELLO_ACK and rejects duplicate while live`() {
        val bridge = TestBridgeTransport()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val watch =
            testWearLinkNode(
                WearLinkRole.WATCH,
                bridge,
                timings = TEST_FAST_TIMINGS.copy(keepaliveIntervalMillis = 60_000L, reconcileTimeoutMillis = 100L),
                scope = scope,
            )
        val phone =
            testWearLinkNode(
                WearLinkRole.PHONE,
                bridge,
                timings = TEST_FAST_TIMINGS.copy(keepaliveIntervalMillis = 60_000L),
                scope = scope,
            )
        try {
            watch.start()
            phone.start()
            assertTrue(awaitCondition { phone.isConnected && watch.isConnected })

            val dupNonce = ByteArray(WearLinkHandshake.NONCE_BYTES) { (it + 11).toByte() }
            val dupHello =
                HelloMessage(
                    WearLinkProtocol.PROTOCOL_VERSION,
                    TEST_APP_ID,
                    TEST_PKG,
                    "dup-phone",
                    dupNonce,
                    WearLinkHandshake.token(
                        TEST_CERT,
                        dupNonce,
                        TEST_APP_ID,
                        WearLinkRole.PHONE,
                        HandshakeStage.INIT_HELLO,
                    ),
                    WearLinkRole.PHONE,
                )
            val (dupClient, dupServer) = testSocketPair()
            bridge.server.enqueue(dupServer)
            FrameCodec.encode(WearLinkFrame(FrameType.HELLO, 0, "", dupHello.encode()), dupClient.output)
            assertTrue(awaitCondition { dupServer.closedFlag.get() })
            val maybeAck = runCatching { FrameCodec.decode(dupClient.input) }.getOrNull()
            assertNull(maybeAck)
            dupClient.close()

            phone.stop()
            assertTrue(awaitCondition { !watch.isConnected })

            val (staleClient, staleServer) = testSocketPair()
            bridge.server.enqueue(staleServer)
            completeTestClientHandshake(staleClient, seed = 21)
            assertTrue(awaitCondition { watch.isConnected })

            val (freshClient, freshServer) = testSocketPair()
            bridge.server.enqueue(freshServer)
            completeTestClientHandshake(freshClient, seed = 41)
            assertTrue(awaitCondition { staleServer.closedFlag.get() })
            assertTrue(awaitCondition { watch.isConnected })
            assertFalse(freshServer.closedFlag.get())
            staleClient.close()
            freshClient.close()
        } finally {
            phone.stop()
            watch.stop()
            scope.cancel()
        }
    }

    @Test
    fun `phone applies exponential backoff when newly adopted session dies immediately`() {
        val connectTimesNanos = CopyOnWriteArrayList<Long>()
        val transport =
            TestBridgeTransport(
                onConnect = {
                    connectTimesNanos.add(System.nanoTime())
                    val (client, srv) = testSocketPair()
                    Thread {
                        runCatching {
                            val hf = FrameCodec.decode(srv.input) ?: return@runCatching
                            val h = HelloMessage.decode(hf.body)!!
                            val ackNonce = ByteArray(WearLinkHandshake.NONCE_BYTES) { (it + 7).toByte() }
                            val ack =
                                HelloMessage(
                                    WearLinkProtocol.PROTOCOL_VERSION,
                                    TEST_APP_ID,
                                    TEST_PKG,
                                    "flappy-watch",
                                    ackNonce,
                                    WearLinkHandshake.token(
                                        TEST_CERT,
                                        h.nonce + ackNonce,
                                        TEST_APP_ID,
                                        WearLinkRole.WATCH,
                                        HandshakeStage.ACCEPT_ACK,
                                    ),
                                    WearLinkRole.WATCH,
                                )
                            FrameCodec.encode(WearLinkFrame(FrameType.HELLO_ACK, 0, "", ack.encode()), srv.output)
                            FrameCodec.decode(srv.input)
                            srv.close()
                        }
                    }.start()
                    client
                },
            )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val phone =
            testWearLinkNode(
                WearLinkRole.PHONE,
                transport,
                timings =
                    TEST_FAST_TIMINGS.copy(
                        shortSessionMillis = 500L,
                        backoffBaseMillis = 80L,
                        backoffMaxMillis = 320L,
                    ),
                scope = scope,
            )
        try {
            phone.start()
            assertTrue(awaitCondition(3_000L) { connectTimesNanos.size >= 3 })
            val gap1Ms = (connectTimesNanos[1] - connectTimesNanos[0]) / 1_000_000L
            val gap2Ms = (connectTimesNanos[2] - connectTimesNanos[1]) / 1_000_000L
            assertTrue(gap1Ms >= 50L, "expected first backoff >= 50ms, got ${gap1Ms}ms")
            assertTrue(gap2Ms >= 120L, "expected second backoff >= 120ms, got ${gap2Ms}ms")
        } finally {
            phone.stop()
            scope.cancel()
        }
    }

    @Test
    fun `stop closes active server socket and handshaking socket and never races into Connected`() {
        val bridge = TestBridgeTransport()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val watch =
            testWearLinkNode(
                WearLinkRole.WATCH,
                bridge,
                timings = TEST_FAST_TIMINGS.copy(handshakeTimeoutMillis = 5_000L),
                scope = scope,
            )
        try {
            watch.start()
            val (stalledClient, stalledServer) = testSocketPair()
            bridge.server.enqueue(stalledServer)
            Thread.sleep(50)
            watch.stop()
            assertTrue(bridge.server.closedFlag.get())
            assertTrue(awaitCondition { stalledServer.closedFlag.get() })
            assertEquals(WearLinkState.Stopped, watch.state.value)
            assertFalse(watch.isConnected)
            stalledClient.close()
        } finally {
            watch.stop()
            scope.cancel()
        }
    }

    @Test
    fun `stalled handshake is closed by handshake watchdog timeout`() {
        val bridge = TestBridgeTransport()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val watch =
            testWearLinkNode(
                WearLinkRole.WATCH,
                bridge,
                timings = TEST_FAST_TIMINGS.copy(handshakeTimeoutMillis = 120L),
                scope = scope,
            )
        try {
            watch.start()
            val (stalledClient, stalledServer) = testSocketPair()
            bridge.server.enqueue(stalledServer)
            assertTrue(awaitCondition(1_500L) { stalledServer.closedFlag.get() })
            assertFalse(watch.isConnected)
            stalledClient.close()
        } finally {
            watch.stop()
            scope.cancel()
        }
    }

    @Test
    fun `connectLoop survives SecurityException from bondedPeers and recovers`() {
        val calls = AtomicInteger(0)
        val watchBridge = TestBridgeTransport()
        val phoneTransport =
            TestBridgeTransport(
                onConnect = {
                    val (client, srv) = testSocketPair()
                    watchBridge.server.enqueue(srv)
                    client
                },
                bondedProvider = {
                    if (calls.incrementAndGet() == 1) {
                        throw SecurityException("BLUETOOTH_CONNECT revoked")
                    }
                    listOf(TEST_WATCH_PEER)
                },
            )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val watch = testWearLinkNode(WearLinkRole.WATCH, watchBridge, scope = scope)
        val phone = testWearLinkNode(WearLinkRole.PHONE, phoneTransport, scope = scope)
        try {
            watch.start()
            phone.start()
            assertTrue(awaitCondition(2_500L) { phone.isConnected && watch.isConnected })
            assertTrue(calls.get() >= 2)
        } finally {
            phone.stop()
            watch.stop()
            scope.cancel()
        }
    }

    @Test
    fun `suspend send APIs run blocking IO off caller thread and propagate CancellationException`() =
        runBlocking {
            val lastClientSocket = AtomicReference<TestPipeSocket?>(null)
            val watchBridge = TestBridgeTransport()
            val phoneTransport =
                TestBridgeTransport(
                    onConnect = {
                        val (client, srv) = testSocketPair()
                        lastClientSocket.set(client)
                        watchBridge.server.enqueue(srv)
                        client
                    },
                )
            val callerExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "wearlink-test-caller") }
            val callerDispatcher = callerExecutor.asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val watch = testWearLinkNode(WearLinkRole.WATCH, watchBridge, scope = scope)
            val phone = testWearLinkNode(WearLinkRole.PHONE, phoneTransport, scope = scope)
            try {
                watch.start()
                phone.start()
                assertTrue(awaitCondition { phone.isConnected && watch.isConnected })
                val sock = lastClientSocket.get()!!

                val sent =
                    async(callerDispatcher) {
                        phone.sendMessage("/off-main", "abc".encodeToByteArray())
                    }.await()
                assertTrue(sent)
                assertFalse(
                    sock.writePipe.lastWriteThreadName == "wearlink-test-caller",
                    "blocking write must run on Dispatchers.IO, not caller thread",
                )

                val reqJob =
                    launch(callerDispatcher) {
                        assertFailsWith<CancellationException> {
                            phone.request("/no-reply", "hi".encodeToByteArray(), timeoutMillis = 10_000L)
                        }
                    }
                delay(50)
                reqJob.cancel()
                reqJob.join()
            } finally {
                phone.stop()
                watch.stop()
                scope.cancel()
                callerDispatcher.close()
                callerExecutor.shutdownNow()
            }
        }

    @Test
    fun `listener exceptions do not tear down the shared RFCOMM session`() =
        runBlocking {
            val bridge = TestBridgeTransport()
            val goodMessages = CopyOnWriteArrayList<String>()
            val goodData = CopyOnWriteArrayList<String>()
            val watchListener =
                object : WearLinkListener {
                    override fun onMessage(
                        path: String,
                        body: ByteArray,
                    ) {
                        if (path == "/boom-msg") throw IllegalStateException("bad listener msg")
                        goodMessages.add(path)
                    }

                    override fun onRequest(
                        path: String,
                        body: ByteArray,
                    ): ByteArray? {
                        if (path == "/boom-req") throw IllegalArgumentException("bad listener req")
                        return if (path == "/echo") body else null
                    }

                    override fun onData(
                        path: String,
                        body: ByteArray,
                    ) {
                        if (path == "/boom-data") throw RuntimeException("bad listener data")
                        goodData.add(path)
                    }

                    override fun onStreamOpen(
                        path: String,
                        header: StreamHeader,
                    ): StreamSink? {
                        if (path == "/boom-stream") throw RuntimeException("bad stream open")
                        return null
                    }
                }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val watch = testWearLinkNode(WearLinkRole.WATCH, bridge, watchListener, scope = scope)
            val phone = testWearLinkNode(WearLinkRole.PHONE, bridge, scope = scope)
            try {
                watch.start()
                phone.start()
                assertTrue(awaitCondition { phone.isConnected && watch.isConnected })

                assertTrue(phone.sendMessage("/boom-msg", "x".encodeToByteArray(), requireAck = true))
                assertTrue(phone.sendMessage("/boom-req", "x".encodeToByteArray(), requireAck = true))
                assertTrue(phone.putData("/boom-data", "x".encodeToByteArray()))
                val streamPayload = "abc".encodeToByteArray()
                val source =
                    object : StreamSource {
                        override val size: Long = streamPayload.size.toLong()
                        override val sha256: String = Sha256.hex(streamPayload)

                        override fun readAt(
                            offset: Long,
                            length: Int,
                        ): ByteArray = streamPayload.copyOfRange(offset.toInt(), offset.toInt() + length)
                    }
                assertFalse(phone.sendStream("/boom-stream", source))

                // Session must still be alive and handle subsequent traffic cleanly.
                assertEquals("still-up", phone.request("/echo", "still-up".encodeToByteArray())?.decodeToString())
                assertTrue(phone.sendMessage("/ok-msg", "y".encodeToByteArray(), requireAck = true))
                assertTrue(phone.putData("/ok-data", "y".encodeToByteArray()))
                assertTrue(awaitCondition { "/ok-msg" in goodMessages && "/ok-data" in goodData })
                assertTrue(phone.isConnected && watch.isConnected)
            } finally {
                phone.stop()
                watch.stop()
                scope.cancel()
            }
        }

    @Test
    fun `rapid stop and start closes stale run server socket without clobbering new run`() {
        val listenCalls = AtomicInteger(0)
        val firstListenEntered = CountDownLatch(1)
        val releaseFirstListen = CountDownLatch(1)
        val firstServer = TestQueueServerSocket()
        val secondServer = TestQueueServerSocket()
        val transport =
            TestBridgeTransport(
                onListen = {
                    if (listenCalls.incrementAndGet() == 1) {
                        firstListenEntered.countDown()
                        releaseFirstListen.await(3, TimeUnit.SECONDS)
                        firstServer
                    } else {
                        secondServer
                    }
                },
            )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val watch = testWearLinkNode(WearLinkRole.WATCH, transport, scope = scope)
        try {
            watch.start()
            assertTrue(firstListenEntered.await(2, TimeUnit.SECONDS))
            watch.stop()
            watch.start()
            assertTrue(awaitCondition { listenCalls.get() >= 2 })
            releaseFirstListen.countDown()
            assertTrue(awaitCondition { firstServer.closedFlag.get() })
            assertFalse(secondServer.closedFlag.get())
            // Second run still accepts connections cleanly.
            val (client, srv) = testSocketPair()
            secondServer.enqueue(srv)
            completeTestClientHandshake(client, seed = 91)
            assertTrue(awaitCondition { watch.isConnected })
            client.close()
        } finally {
            releaseFirstListen.countDown()
            watch.stop()
            scope.cancel()
        }
    }

    @Test
    fun `peer process restart resets data reassembler so lower generation is not dropped`() {
        val bridge = TestBridgeTransport()
        val received = CopyOnWriteArrayList<String>()
        val watchListener =
            object : WearLinkListener {
                override fun onData(
                    path: String,
                    body: ByteArray,
                ) {
                    received.add(body.decodeToString())
                }
            }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val watch =
            testWearLinkNode(
                WearLinkRole.WATCH,
                bridge,
                watchListener,
                timings = TEST_FAST_TIMINGS.copy(keepaliveIntervalMillis = 60_000L, reconcileTimeoutMillis = 80L),
                scope = scope,
            )
        try {
            watch.start()
            // Peer process 1 sends generation 5000.
            val (c1, s1) = testSocketPair()
            bridge.server.enqueue(s1)
            completeTestClientHandshake(c1, seed = 101)
            assertTrue(awaitCondition { watch.isConnected })
            DataItemCodec.chunk("/clock/snap", 5_000L, "from-peer-1".encodeToByteArray()).forEach {
                FrameCodec.encode(it, c1.output)
            }
            assertTrue(awaitCondition { received == listOf("from-peer-1") })
            c1.close()
            assertTrue(awaitCondition { !watch.isConnected })

            // Fresh peer process 2 (different instanceId) sends lower generation 1000.
            val (c2, s2) = testSocketPair()
            bridge.server.enqueue(s2)
            completeTestClientHandshake(c2, seed = 102)
            assertTrue(awaitCondition { watch.isConnected })
            DataItemCodec.chunk("/clock/snap", 1_000L, "from-peer-2".encodeToByteArray()).forEach {
                FrameCodec.encode(it, c2.output)
            }
            assertTrue(awaitCondition { received == listOf("from-peer-1", "from-peer-2") })
            c2.close()
        } finally {
            watch.stop()
            scope.cancel()
        }
    }
}
