package com.vayunmathur.library.wearlink

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearLinkStreamSessionTest {
    @Test
    fun `stream sink write failure aborts stream and reports verified false`() =
        runBlocking {
            val bridge = TestBridgeTransport()
            val closeVerdicts = CopyOnWriteArrayList<Boolean>()
            val watchListener =
                object : WearLinkListener {
                    override fun onStreamOpen(
                        path: String,
                        header: StreamHeader,
                    ): StreamSink =
                        object : StreamSink {
                            override fun write(
                                bytes: ByteArray,
                                offset: Long,
                            ) = throw IOException("disk full")

                            override fun close(verified: Boolean) {
                                closeVerdicts.add(verified)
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
                val payload = ByteArray(20_000) { (it % 251).toByte() }
                val source =
                    object : StreamSource {
                        override val size: Long = payload.size.toLong()
                        override val sha256: String = Sha256.hex(payload)

                        override fun readAt(
                            offset: Long,
                            length: Int,
                        ): ByteArray = payload.copyOfRange(offset.toInt(), offset.toInt() + length)
                    }
                phone.sendStream("/apk", source)
                assertTrue(awaitCondition { closeVerdicts.isNotEmpty() })
                Thread.sleep(100)
                assertEquals(listOf(false), closeVerdicts.toList())
            } finally {
                phone.stop()
                watch.stop()
                scope.cancel()
            }
        }

    @Test
    fun `old session readLoop cleanup does not wipe newly adopted session streams`() {
        val bridge = TestBridgeTransport()
        val oldSinkClosed = CountDownLatch(1)
        val newSinkClosed = AtomicBoolean(false)
        val newSinkVerified = AtomicReference<Boolean?>(null)
        val sinkCount = AtomicInteger(0)

        val watchListener =
            object : WearLinkListener {
                override fun onStreamOpen(
                    path: String,
                    header: StreamHeader,
                ): StreamSink {
                    val idx = sinkCount.incrementAndGet()
                    return object : StreamSink {
                        override fun write(
                            bytes: ByteArray,
                            offset: Long,
                        ) {}

                        override fun close(verified: Boolean) {
                            if (idx == 1) {
                                Thread.sleep(120)
                                oldSinkClosed.countDown()
                            } else {
                                newSinkVerified.set(verified)
                                newSinkClosed.set(true)
                            }
                        }
                    }
                }
            }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val watch =
            testWearLinkNode(
                WearLinkRole.WATCH,
                bridge,
                watchListener,
                timings = TEST_FAST_TIMINGS.copy(reconcileTimeoutMillis = 80L, keepaliveIntervalMillis = 60_000L),
                scope = scope,
            )
        try {
            watch.start()
            val (c1, s1) = testSocketPair()
            bridge.server.enqueue(s1)
            completeTestClientHandshake(c1, seed = 61)
            assertTrue(awaitCondition { watch.isConnected })
            val payload = "hello-stream".encodeToByteArray()
            val header = StreamHeader(payload.size.toLong(), Sha256.hex(payload))
            FrameCodec.encode(WearLinkFrame(FrameType.STREAM_OPEN, 7L, "/s1", header.encodeBody()), c1.output)
            val ack1 = FrameCodec.decode(c1.input)
            assertEquals(FrameType.STREAM_ACK, ack1?.type)

            val (c2, s2) = testSocketPair()
            bridge.server.enqueue(s2)
            completeTestClientHandshake(c2, seed = 71)
            FrameCodec.encode(WearLinkFrame(FrameType.STREAM_OPEN, 7L, "/s2", header.encodeBody()), c2.output)
            val ack2 = FrameCodec.decode(c2.input)
            assertEquals(FrameType.STREAM_ACK, ack2?.type)

            assertTrue(oldSinkClosed.await(2, TimeUnit.SECONDS))
            assertFalse(newSinkClosed.get())
            FrameCodec.encode(WearLinkFrame(FrameType.STREAM_CHUNK, 7L, "/s2", payload), c2.output)
            FrameCodec.encode(WearLinkFrame(FrameType.STREAM_CLOSE, 7L, "/s2", ByteArray(0)), c2.output)
            assertTrue(awaitCondition { newSinkClosed.get() })
            assertEquals(true, newSinkVerified.get())
            c1.close()
            c2.close()
        } finally {
            watch.stop()
            scope.cancel()
        }
    }

    @Test
    fun `invalid stream header, bad resume offset, and duplicate id do not crash readLoop or leak sinks`() {
        val bridge = TestBridgeTransport()
        val badResumeClosed = AtomicReference<Boolean?>(null)
        val displacedClosed = AtomicReference<Boolean?>(null)
        val dupCount = AtomicInteger(0)

        val watchListener =
            object : WearLinkListener {
                override fun onStreamOpen(
                    path: String,
                    header: StreamHeader,
                ): StreamSink? =
                    when (path) {
                        "/bad-resume" ->
                            object : StreamSink {
                                override val resumeOffset: Long = header.totalSize + 10

                                override fun write(
                                    bytes: ByteArray,
                                    offset: Long,
                                ) {}

                                override fun close(verified: Boolean) {
                                    badResumeClosed.set(verified)
                                }
                            }
                        "/dup" -> {
                            val idx = dupCount.incrementAndGet()
                            object : StreamSink {
                                override fun write(
                                    bytes: ByteArray,
                                    offset: Long,
                                ) {}

                                override fun close(verified: Boolean) {
                                    if (idx == 1) displacedClosed.set(verified)
                                }
                            }
                        }
                        else -> null
                    }
            }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val watch = testWearLinkNode(WearLinkRole.WATCH, bridge, watchListener, scope = scope)
        try {
            watch.start()
            val (client, server) = testSocketPair()
            bridge.server.enqueue(server)
            completeTestClientHandshake(client, seed = 81)
            assertTrue(awaitCondition { watch.isConnected })

            val negHeader = StreamHeader(-5L, Sha256.hex(ByteArray(0))).encodeBody()
            FrameCodec.encode(WearLinkFrame(FrameType.STREAM_OPEN, 1L, "/neg", negHeader), client.output)
            val negAck = FrameCodec.decode(client.input)!!
            assertEquals(FrameType.STREAM_ACK, negAck.type)
            assertEquals(-1L, decodeOffsetBody(negAck.body))

            val okHeader = StreamHeader(10L, Sha256.hex(ByteArray(10))).encodeBody()
            FrameCodec.encode(WearLinkFrame(FrameType.STREAM_OPEN, 2L, "/bad-resume", okHeader), client.output)
            val badAck = FrameCodec.decode(client.input)!!
            assertEquals(FrameType.STREAM_ACK, badAck.type)
            assertEquals(-1L, decodeOffsetBody(badAck.body))
            assertEquals(false, badResumeClosed.get())

            FrameCodec.encode(WearLinkFrame(FrameType.STREAM_OPEN, 3L, "/dup", okHeader), client.output)
            assertEquals(0L, decodeOffsetBody(FrameCodec.decode(client.input)!!.body))
            FrameCodec.encode(WearLinkFrame(FrameType.STREAM_OPEN, 3L, "/dup", okHeader), client.output)
            assertEquals(0L, decodeOffsetBody(FrameCodec.decode(client.input)!!.body))
            assertEquals(false, displacedClosed.get())

            assertTrue(watch.isConnected)
            client.close()
        } finally {
            watch.stop()
            scope.cancel()
        }
    }

    @Test
    fun `refused stream and stream ack timeout abort sendStream cleanly`() =
        runBlocking {
            val bridge = TestBridgeTransport()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val watch = testWearLinkNode(WearLinkRole.WATCH, bridge, scope = scope)
            val phone = testWearLinkNode(WearLinkRole.PHONE, bridge, scope = scope)
            val readCalled = AtomicBoolean(false)
            val source =
                object : StreamSource {
                    override val size: Long = 100L
                    override val sha256: String = Sha256.hex(ByteArray(100))

                    override fun readAt(
                        offset: Long,
                        length: Int,
                    ): ByteArray {
                        readCalled.set(true)
                        return ByteArray(length)
                    }
                }
            try {
                watch.start()
                phone.start()
                assertTrue(awaitCondition { phone.isConnected && watch.isConnected })
                assertFalse(phone.sendStream("/refused", source))
                assertFalse(readCalled.get())
            } finally {
                phone.stop()
                watch.stop()
                scope.cancel()
            }

            val silentTransport =
                TestBridgeTransport(
                    onConnect = {
                        val (client, srv) = testSocketPair()
                        Thread {
                            runCatching {
                                val hf = FrameCodec.decode(srv.input) ?: return@runCatching
                                val h = HelloMessage.decode(hf.body)!!
                                val ackNonce = ByteArray(WearLinkHandshake.NONCE_BYTES) { (it + 9).toByte() }
                                val ack =
                                    HelloMessage(
                                        WearLinkProtocol.PROTOCOL_VERSION,
                                        TEST_APP_ID,
                                        TEST_PKG,
                                        "no-ack-watch",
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
                                    // Drop STREAM_OPEN without replying STREAM_ACK.
                                }
                            }
                        }.start()
                        client
                    },
                )
            val timeoutScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val timeoutPhone =
                testWearLinkNode(
                    WearLinkRole.PHONE,
                    silentTransport,
                    timings = TEST_FAST_TIMINGS.copy(streamAckWaitMillis = 120L, keepaliveIntervalMillis = 60_000L),
                    scope = timeoutScope,
                )
            try {
                timeoutPhone.start()
                assertTrue(awaitCondition { timeoutPhone.isConnected })
                assertFalse(timeoutPhone.sendStream("/timeout", source))
                assertFalse(readCalled.get())
            } finally {
                timeoutPhone.stop()
                timeoutScope.cancel()
            }
        }
}
