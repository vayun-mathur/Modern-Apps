package com.vayunmathur.library.wearlink.conduit

import com.vayunmathur.library.wearlink.BondedPeer
import com.vayunmathur.library.wearlink.ServiceProof
import com.vayunmathur.library.wearlink.StreamHeader
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkNode
import com.vayunmathur.library.wearlink.WearLinkRole
import com.vayunmathur.library.wearlink.WearLinkServerSocket
import com.vayunmathur.library.wearlink.WearLinkSocket
import com.vayunmathur.library.wearlink.WearLinkTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * End-to-end conduit delivery over two real [WearLinkNode]s on in-memory
 * pipes: wire delivery, router replay to a late registrant, and healing
 * after a peer dies leaving its session half-open (no EOF ever arrives).
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class ConduitDeliveryTest {
    private val context get() = org.robolectric.RuntimeEnvironment.getApplication()

    private class PipeSocket(
        override val input: InputStream,
        override val output: OutputStream,
        override val peerLabel: String,
    ) : WearLinkSocket {
        override fun close() {
            runCatching { input.close() }
            runCatching { output.close() }
        }
    }

    private class PipeNetwork {
        val accepted = LinkedBlockingQueue<WearLinkSocket>()

        @Volatile var closed = false

        fun connect(): WearLinkSocket {
            val phoneOut = PipedOutputStream()
            val watchIn = PipedInputStream(phoneOut, 256 * 1024)
            val watchOut = PipedOutputStream()
            val phoneIn = PipedInputStream(watchOut, 256 * 1024)
            accepted.add(PipeSocket(watchIn, watchOut, "phone"))
            return PipeSocket(phoneIn, phoneOut, "watch")
        }

        fun accept(): WearLinkSocket {
            while (true) {
                val socket = accepted.poll(100, TimeUnit.MILLISECONDS)
                if (socket != null) return socket
                if (closed) throw java.io.IOException("server closed")
            }
        }
    }

    private class PipeTransport(
        private val network: PipeNetwork,
        private val dials: Boolean,
    ) : WearLinkTransport {
        override fun isAvailable(): Boolean = true

        override fun bondedPeers(): List<BondedPeer> = listOf(BondedPeer("AA:03", "watch"))

        override fun connect(
            peer: BondedPeer,
            serviceUuid: UUID,
        ): WearLinkSocket = network.connect()

        override fun listen(
            serviceUuid: UUID,
            serviceName: String,
        ): WearLinkServerSocket =
            object : WearLinkServerSocket {
                override fun accept(): WearLinkSocket = network.accept()

                override fun close() {
                    network.closed = true
                }
            }

        override fun serviceProof(
            peer: BondedPeer,
            serviceUuid: UUID,
        ): ServiceProof = ServiceProof.PROVEN
    }

    private class RecordingListener : WearLinkListener {
        val data = LinkedBlockingQueue<Pair<String, ByteArray>>()
        val messages = LinkedBlockingQueue<Pair<String, ByteArray>>()

        override fun onData(
            path: String,
            body: ByteArray,
        ) {
            data.add(path to body)
        }

        override fun onMessage(
            path: String,
            body: ByteArray,
        ) {
            messages.add(path to body)
        }
    }

    private class FakeDownstream : ConduitDownstream {
        val data = LinkedBlockingQueue<Pair<String, ByteArray>>()
        val statuses = LinkedBlockingQueue<String>()

        override fun deliverMessage(
            path: String,
            body: ByteArray,
        ): Boolean = true

        override fun deliverData(
            path: String,
            body: ByteArray,
        ): Boolean {
            data.add(path to body)
            return true
        }

        override fun deliverStatus(
            state: String,
            peerLabel: String?,
            reason: String?,
        ): Boolean {
            statuses.add(state)
            return true
        }

        override fun deliverStreamOpen(
            streamId: Long,
            path: String,
            header: StreamHeader,
        ): Boolean = false

        override fun deliverStreamChunk(
            streamId: Long,
            body: ByteArray,
        ): Boolean = true

        override fun deliverStreamClose(
            streamId: Long,
            verified: Boolean,
        ): Boolean = true
    }

    @Test
    fun `phone node data reaches watch node listener`() =
        runBlocking {
            val network = PipeNetwork()
            val cert = "ab".repeat(32)
            val watchListener = RecordingListener()
            val phoneListener = RecordingListener()
            val watchNode =
                WearLinkNode(
                    context,
                    ConduitProtocol.CONDUIT_APP_ID,
                    watchListener,
                    WearLinkRole.WATCH,
                    transport = PipeTransport(network, dials = false),
                    certHashHex = cert,
                    packageName = "com.vayunmathur.watch",
                )
            val phoneNode =
                WearLinkNode(
                    context,
                    ConduitProtocol.CONDUIT_APP_ID,
                    phoneListener,
                    WearLinkRole.PHONE,
                    transport = PipeTransport(network, dials = true),
                    certHashHex = cert,
                    packageName = "com.vayunmathur.watch",
                )
            watchNode.start()
            phoneNode.start()
            try {
                val connected =
                    withTimeoutOrNull(10_000) {
                        while (!phoneNode.isConnected || !watchNode.isConnected) delay(50)
                        true
                    }
                assertNotNull(
                    connected,
                    "nodes never connected: phone=${phoneNode.state.value} watch=${watchNode.state.value}",
                )

                // A contacts-like 50 KB chunk + manifest, phone -> watch.
                val chunkBody = ByteArray(50_000) { (it % 251).toByte() }
                assertTrue(phoneNode.putData("/contacts/snapshot/chunk/0", chunkBody), "chunk putData refused")
                assertTrue(
                    phoneNode.putData("/contacts/snapshot/manifest", "manifest".encodeToByteArray()),
                    "manifest putData refused",
                )

                val first = watchListener.data.poll(10, TimeUnit.SECONDS)
                val second = watchListener.data.poll(10, TimeUnit.SECONDS)
                assertNotNull(first, "watch received nothing (1st)")
                assertNotNull(second, "watch received nothing (2nd)")
                val byPath = mapOf(first.first to first.second, second.first to second.second)
                assertTrue(chunkBody.contentEquals(byPath["/contacts/snapshot/chunk/0"]), "chunk bytes differ")
                assertEquals("manifest", byPath["/contacts/snapshot/manifest"]?.decodeToString())
            } finally {
                phoneNode.stop()
                watchNode.stop()
            }
            Unit
        }

    @Test
    fun `full conduit stack delivers to late registering watch client`() =
        runBlocking {
            val network = PipeNetwork()
            val cert = "ab".repeat(32)

            // Watch host side: router + node whose listener feeds the router,
            // mirroring ConduitHost.peerListener.
            lateinit var watchRouter: ConduitRouter
            val watchNodeListener =
                object : WearLinkListener {
                    override fun onData(
                        path: String,
                        body: ByteArray,
                    ) {
                        watchRouter.onPeerData(path, body)
                    }

                    override fun onMessage(
                        path: String,
                        body: ByteArray,
                    ) {
                        watchRouter.onPeerMessage(path, body)
                    }
                }
            val watchNode =
                WearLinkNode(
                    context,
                    ConduitProtocol.CONDUIT_APP_ID,
                    watchNodeListener,
                    WearLinkRole.WATCH,
                    transport = PipeTransport(network, dials = false),
                    certHashHex = cert,
                    packageName = "com.vayunmathur.watch",
                )
            // Phone host side: router whose upstream forwards to its node,
            // mirroring ConduitHost.upstream (minus the scope.launch hop).
            lateinit var phoneNode: WearLinkNode
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val phoneUpstream =
                object : ConduitUpstream {
                    override fun sendMessage(
                        path: String,
                        body: ByteArray,
                        requireAck: Boolean,
                    ): Boolean {
                        scope.launch { phoneNode.sendMessage(path, body, requireAck) }
                        return true
                    }

                    override fun putData(
                        path: String,
                        body: ByteArray,
                    ): Boolean {
                        scope.launch { phoneNode.putData(path, body) }
                        return true
                    }

                    override fun sendStream(
                        path: String,
                        header: StreamHeader,
                        chunks: List<ByteArray>,
                    ): Boolean = false
                }
            val phoneRouter = ConduitRouter(upstream = phoneUpstream)
            val phoneNodeListener =
                object : WearLinkListener {
                    override fun onData(
                        path: String,
                        body: ByteArray,
                    ) {
                        phoneRouter.onPeerData(path, body)
                    }

                    override fun onMessage(
                        path: String,
                        body: ByteArray,
                    ) {
                        phoneRouter.onPeerMessage(path, body)
                    }
                }
            phoneNode =
                WearLinkNode(
                    context,
                    ConduitProtocol.CONDUIT_APP_ID,
                    phoneNodeListener,
                    WearLinkRole.PHONE,
                    transport = PipeTransport(network, dials = true),
                    certHashHex = cert,
                    packageName = "com.vayunmathur.watch",
                )
            watchRouter =
                ConduitRouter(
                    upstream =
                        object : ConduitUpstream {
                            override fun sendMessage(
                                path: String,
                                body: ByteArray,
                                requireAck: Boolean,
                            ): Boolean = true

                            override fun putData(
                                path: String,
                                body: ByteArray,
                            ): Boolean = true

                            override fun sendStream(
                                path: String,
                                header: StreamHeader,
                                chunks: List<ByteArray>,
                            ): Boolean = false
                        },
                )

            watchNode.start()
            phoneNode.start()
            try {
                val connected =
                    withTimeoutOrNull(10_000) {
                        while (!phoneNode.isConnected || !watchNode.isConnected) delay(50)
                        true
                    }
                assertNotNull(connected, "nodes never connected")

                // Phone Contacts publishes BEFORE watch Contacts registers.
                val chunkBody = ByteArray(50_000) { (it % 251).toByte() }
                assertTrue(phoneRouter.onLocalData("contacts", "/contacts/snapshot/chunk/0", chunkBody))
                assertTrue(
                    phoneRouter.onLocalData("contacts", "/contacts/snapshot/manifest", "manifest".encodeToByteArray()),
                )

                // Wait until the watch router cache holds both items.
                val cached =
                    withTimeoutOrNull(10_000) {
                        while (watchRouter.cachedDataCount() < 2) delay(50)
                        true
                    }
                assertNotNull(cached, "watch router cache never filled: count=${watchRouter.cachedDataCount()}")

                // Late registration must replay both items.
                val downstream = FakeDownstream()
                watchRouter.register("contacts", downstream)
                val paths = mutableSetOf<String>()
                repeat(2) {
                    val item = downstream.data.poll(5, TimeUnit.SECONDS)
                    assertNotNull(item, "late registrant missed replay item ${paths.size}")
                    paths.add(item.first)
                    if (item.first == "/contacts/snapshot/chunk/0") {
                        assertTrue(chunkBody.contentEquals(item.second), "replayed chunk bytes differ")
                    }
                }
                assertEquals(setOf("/contacts/snapshot/chunk/0", "/contacts/snapshot/manifest"), paths)
            } finally {
                phoneNode.stop()
                watchNode.stop()
            }
            Unit
        }

    /** InputStream that, once killed, blocks forever: no EOF, no data (RFCOMM half-open). */
    private class KillableInput(
        private val delegate: InputStream,
    ) : InputStream() {
        @Volatile var killed = false

        @Volatile private var closedFlag = false
        private val latch = java.util.concurrent.CountDownLatch(1)

        private fun blockUntilClosed(): Nothing {
            while (!closedFlag) latch.await(50, TimeUnit.MILLISECONDS)
            throw java.io.IOException("socket closed")
        }

        override fun read(): Int {
            if (killed) blockUntilClosed()
            return delegate.read()
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            if (killed) blockUntilClosed()
            return delegate.read(b, off, len)
        }

        fun unblock() {
            closedFlag = true
        }

        override fun close() {
            closedFlag = true
            runCatching { delegate.close() }
        }
    }

    private class KillableSocket(
        private val delegate: WearLinkSocket,
        val killableInput: KillableInput,
    ) : WearLinkSocket {
        override val input: InputStream get() = killableInput
        override val output: OutputStream get() = delegate.output
        override val peerLabel: String get() = delegate.peerLabel

        override fun close() {
            killableInput.unblock()
            delegate.close()
        }
    }

    @Test
    fun `zombie session wedges the watch against a reconnected phone`() =
        runBlocking {
            val network = PipeNetwork()
            val cert = "ab".repeat(32)
            val watchListener = RecordingListener()

            // Watch transport wraps accepted sockets in killable streams so the
            // test can sever the phone without ever EOFing the watch's reader.
            lateinit var watchKillable: KillableInput
            val watchTransport =
                object : WearLinkTransport {
                    override fun isAvailable(): Boolean = true

                    override fun bondedPeers(): List<BondedPeer> = emptyList()

                    override fun connect(
                        peer: BondedPeer,
                        serviceUuid: UUID,
                    ): WearLinkSocket = throw IllegalStateException("watch never dials")

                    override fun listen(
                        serviceUuid: UUID,
                        serviceName: String,
                    ): WearLinkServerSocket =
                        object : WearLinkServerSocket {
                            override fun accept(): WearLinkSocket {
                                val raw = network.accept()
                                val killable = KillableInput(raw.input)
                                watchKillable = killable
                                return KillableSocket(raw, killable)
                            }

                            override fun close() {
                                network.closed = true
                            }
                        }

                    override fun serviceProof(
                        peer: BondedPeer,
                        serviceUuid: UUID,
                    ): ServiceProof = ServiceProof.PROVEN
                }
            val watchNode =
                WearLinkNode(
                    context,
                    ConduitProtocol.CONDUIT_APP_ID,
                    watchListener,
                    WearLinkRole.WATCH,
                    transport = watchTransport,
                    certHashHex = cert,
                    packageName = "com.vayunmathur.watch",
                    pingIntervalMillis = 200,
                    staleSessionMillis = 800,
                )

            fun newPhoneNode(): WearLinkNode =
                WearLinkNode(
                    context,
                    ConduitProtocol.CONDUIT_APP_ID,
                    RecordingListener(),
                    WearLinkRole.PHONE,
                    transport = PipeTransport(network, dials = true),
                    certHashHex = cert,
                    packageName = "com.vayunmathur.watch",
                    pingIntervalMillis = 200,
                    staleSessionMillis = 800,
                )
            watchNode.start()
            // Phone 1's transport: once "dead", every later dial throws before
            // any pipe is created, so the abandoned node can never compete
            // with its replacement (a real dead process dials nothing).
            val phone1Transport =
                object : WearLinkTransport {
                    private val delegate = PipeTransport(network, dials = true)

                    @Volatile var dead = false

                    override fun isAvailable(): Boolean = true

                    override fun bondedPeers(): List<BondedPeer> = delegate.bondedPeers()

                    override fun connect(
                        peer: BondedPeer,
                        serviceUuid: UUID,
                    ): WearLinkSocket {
                        if (dead) throw java.io.IOException("process dead")
                        return delegate.connect(peer, serviceUuid)
                    }

                    override fun listen(
                        serviceUuid: UUID,
                        serviceName: String,
                    ): WearLinkServerSocket = delegate.listen(serviceUuid, serviceName)

                    override fun serviceProof(
                        peer: BondedPeer,
                        serviceUuid: UUID,
                    ): ServiceProof = ServiceProof.PROVEN
                }
            val phone1 =
                WearLinkNode(
                    context,
                    ConduitProtocol.CONDUIT_APP_ID,
                    RecordingListener(),
                    WearLinkRole.PHONE,
                    transport = phone1Transport,
                    certHashHex = cert,
                    packageName = "com.vayunmathur.watch",
                    pingIntervalMillis = 200,
                    staleSessionMillis = 800,
                )
            phone1.start()
            try {
                val connected =
                    withTimeoutOrNull(10_000) {
                        while (!phone1.isConnected || !watchNode.isConnected) delay(50)
                        true
                    }
                assertNotNull(connected, "first session never connected")
                assertTrue(phone1.putData("/contacts/snapshot/manifest", "one".encodeToByteArray()))
                assertNotNull(watchListener.data.poll(10, TimeUnit.SECONDS), "first delivery failed")

                // Phone process dies without closing its socket: the watch-side
                // reader never sees EOF (killed stream blocks forever). phone1 is
                // simply abandoned, exactly like a killed process's node.
                watchKillable.killed = true
                phone1Transport.dead = true

                // A fresh phone process dials again: handshake completes, but the
                // watch still holds the zombie session.
                val phone2 = newPhoneNode()
                phone2.start()
                try {
                    // Like the real publishers, the fresh phone (re)sends on
                    // every Connected transition until the watch confirms: loop
                    // the send until delivery or the deadline.
                    var delivered: Pair<String, ByteArray>? = null
                    val deadline = System.currentTimeMillis() + 12_000
                    while (delivered == null && System.currentTimeMillis() < deadline) {
                        if (phone2.isConnected) {
                            phone2.putData("/contacts/snapshot/manifest", "two".encodeToByteArray())
                        }
                        delivered = watchListener.data.poll(300, TimeUnit.MILLISECONDS)
                    }
                    assertNotNull(delivered, "WEDGED: reconnected phone's data never reached the watch")
                    assertEquals("two", delivered.second.decodeToString())
                } finally {
                    phone2.stop()
                }
            } finally {
                watchNode.stop()
            }
            Unit
        }
}
