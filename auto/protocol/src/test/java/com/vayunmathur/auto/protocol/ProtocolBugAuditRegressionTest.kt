package com.vayunmathur.auto.protocol

import com.vayunmathur.auto.protocol.gal.ChannelOpenResponse
import com.vayunmathur.auto.protocol.gal.Service
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression tests for protocol-layer framing, TLS handshake, channel-open
 * matching, and connection teardown bugs.
 */
class ProtocolBugAuditRegressionTest {

    @Test
    fun `closing GalConnection wakes a sender queued behind an in-flight write`() {
        val writeEntered = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        val transport = object : GalTransport {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = -1
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                writeEntered.countDown()
                try {
                    releaseWrite.await(5, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    // Unblocked by close() -> shutdownNow().
                }
            }
            override fun flush() = Unit
            override fun close() {
                releaseWrite.countDown()
            }
        }
        val conn = GalConnection(transport, TestTls.context(), deviceModel = "Pixel 8")
        val msg = OutboundMessage(
            type = GalMessage.Control.PING_RESPONSE,
            payload = byteArrayOf(0x08, 0x01),
            encrypted = false,
        )
        val firstDone = CountDownLatch(1)
        val secondDone = CountDownLatch(1)
        val first = Thread {
            try {
                conn.send(msg)
            } finally {
                firstDone.countDown()
            }
        }.apply { start() }
        assertTrue(writeEntered.await(5, TimeUnit.SECONDS), "first send must enter transport.write")

        val second = Thread {
            try {
                conn.send(msg)
            } finally {
                secondDone.countDown()
            }
        }.apply { start() }
        // Give the second thread a moment to submit into io's queue and block in Future.get().
        Thread.sleep(100)

        conn.close()

        assertTrue(firstDone.await(5, TimeUnit.SECONDS), "in-flight sender must unblock on close")
        assertTrue(
            secondDone.await(5, TimeUnit.SECONDS),
            "queued sender must wake up instead of hanging forever in Future.get()",
        )
        first.join(1_000)
        second.join(1_000)
    }

    @Test
    fun `FrameReader stops draining after a decrypt error and drops trailing frames`() {
        val writer = FrameWriter()
        val badEncrypted = writer.frame(0, byteArrayOf(1, 2, 3, 4), encrypted = false).single().also {
            it[1] = (it[1].toInt() or FrameFlags.ENCRYPTED).toByte()
        }
        val trailingValid = writer.frame(2, byteArrayOf(9, 8, 7, 6), encrypted = false).single()

        var errors = 0
        val reader = FrameReader(
            decrypt = { error("bad mac") },
            onFramingError = { errors++ },
        )

        val emitted = reader.offer(badEncrypted + trailingValid)
        assertTrue(emitted.isEmpty(), "trailing frames after a decrypt error must not be emitted")
        assertEquals(1, errors, "framing error must fire once and stop draining")
    }

    @Test
    fun `FrameReader triggers framing error when fragmented message exceeds maxMessageSize`() {
        var errors = 0
        val reader = FrameReader(
            onFramingError = { errors++ },
            maxMessageSize = 32,
        )
        val writer = FrameWriter(maxFrameSize = 24)
        val oversized = ByteArray(48) { it.toByte() }
        val frames = writer.frame(3, oversized)
        assertTrue(frames.size > 1)

        val emitted = frames.flatMap { reader.offer(it) }
        assertTrue(emitted.isEmpty())
        assertEquals(1, errors)
        assertFalse(reader.hasPartialMessages)
    }

    @Test
    fun `GalControlSession fails or ignores malformed control payloads without throwing`() {
        val ctx = TestTls.context()
        val garbage = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x01)

        val s1 = GalControlSession(GalCredential.serverEngine(ctx), "Pixel 8")
        s1.onMessage(GalMessage.Control.VERSION_REQUEST, byteArrayOf(0x01))
        assertEquals(SessionState.CLOSED, s1.state)
        assertNotNull(s1.failure)

        val s2 = GalControlSession(GalCredential.serverEngine(ctx), "Pixel 8")
        s2.onMessage(GalMessage.Control.AUTH_COMPLETE, garbage)
        assertEquals(SessionState.CLOSED, s2.state)
        assertNotNull(s2.failure)

        val s3 = GalControlSession(GalCredential.serverEngine(ctx), "Pixel 8")
        s3.onMessage(GalMessage.Control.SERVICE_DISCOVERY_RESPONSE, garbage)
        assertEquals(SessionState.CLOSED, s3.state)
        assertNotNull(s3.failure)

        val s4 = GalControlSession(GalCredential.serverEngine(ctx), "Pixel 8")
        assertTrue(s4.onMessage(GalMessage.Control.SERVICE_DISCOVERY_UPDATE, garbage).isEmpty())
        assertTrue(s4.onMessage(GalMessage.Control.PING_REQUEST, garbage).isEmpty())
        assertTrue(s4.onMessage(GalMessage.Control.AUDIO_FOCUS_NOTIFICATION, garbage).isEmpty())
        assertTrue(s4.onMessage(GalMessage.Control.NAVIGATION_FOCUS_NOTIFICATION, garbage).isEmpty())
        assertNull(s4.failure)
    }

    @Test
    fun `GalControlSession fails cleanly on corrupt TLS handshake record and buffer overflow`() {
        val ctx = TestTls.context()
        val versionReq = ByteBuffer.allocate(4).putShort(1).putShort(7).array()

        val corrupt = GalControlSession(GalCredential.serverEngine(ctx), "Pixel 8")
        corrupt.onMessage(GalMessage.Control.VERSION_REQUEST, versionReq)
        // Malformed TLS record header + body that causes SSLEngine.unwrap to throw SSLException.
        val badRecord = byteArrayOf(0x16, 0x03, 0x03, 0x00, 0x05, 0x7F, 0x7F, 0x7F, 0x7F, 0x7F)
        assertTrue(corrupt.onMessage(GalMessage.Control.SSL_HANDSHAKE, badRecord).isEmpty())
        assertEquals(SessionState.CLOSED, corrupt.state)
        assertNotNull(corrupt.failure)

        val flooded = GalControlSession(GalCredential.serverEngine(ctx), "Pixel 8")
        flooded.onMessage(GalMessage.Control.VERSION_REQUEST, versionReq)
        // Incomplete TLS record larger than HandshakePump's 256 KiB cap.
        val hugeChunk = ByteArray(300 * 1024)
        assertTrue(flooded.onMessage(GalMessage.Control.SSL_HANDSHAKE, hugeChunk).isEmpty())
        assertEquals(SessionState.CLOSED, flooded.state)
        assertTrue(flooded.failure?.contains("overflow") == true)
    }

    @Test
    fun `out-of-order channel open response opens the matching channelId`() {
        val inbound = ByteArrayOutputStream()
        val transport = object : GalTransport {
            private var cursor = 0
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val bytes = inbound.toByteArray()
                if (cursor >= bytes.size) return -1
                val count = minOf(length, bytes.size - cursor)
                System.arraycopy(bytes, cursor, buffer, offset, count)
                cursor += count
                return count
            }
            override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
            override fun flush() = Unit
            override fun close() = Unit
        }
        val conn = GalConnection(transport, TestTls.context(), deviceModel = "Pixel 8")
        try {
            conn.session.openChannel(Service.newBuilder().setId(2).build())
            conn.session.openChannel(Service.newBuilder().setId(8).build())

            val resp8 = FrameWriter().frame(
                channelId = 8,
                payload = MessageCodec.encode(
                    GalMessage.Control.CHANNEL_OPEN_RESPONSE,
                    ChannelOpenResponse.newBuilder().setStatus(0).build().toByteArray(),
                ),
                isControl = true,
                encrypted = false,
            ).single()
            inbound.write(resp8)

            assertTrue(conn.pump())
            assertEquals(setOf(8), conn.session.openChannels)
            assertEquals(listOf(2), conn.session.pendingChannels)
        } finally {
            conn.close()
        }
    }
}
