package com.vayunmathur.cast.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regression tests for framing bounds, HTTP keep-alive smuggling, RTCP bounds, and stall reset. */
class ProtocolSecurityAndFramingTest {

    private val token = "tok-fixed"
    private val media = ByteArray(128) { (it + 1).toByte() }

    @Test
    fun `control framing encode rejects empty and oversized bodies`() {
        assertFailsWith<IllegalArgumentException> { ControlFraming.encode(ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> {
            ControlFraming.encode(ByteArray(ControlFraming.MAX_FRAME_BYTES + 1))
        }
    }

    @Test
    fun `media proxy refuses keep-alive reuse after disallowed method or request body headers`() {
        val exchange = MediaProxyExchange(token) { FakeResource(media) }

        val postResult = serveRaw(exchange, "POST /$token/track HTTP/1.1\r\nContent-Length: 5\r\n\r\nHELLO")
        assertEquals(405, assertIs<ExchangeOutcome.Rejected>(postResult.first.outcome).status)
        assertFalse(postResult.first.reusable, "POST with unread body must not reuse connection")

        val closeResult = serveRaw(exchange, "GET /$token/track HTTP/1.1\r\nConnection: close\r\n\r\n")
        assertIs<ExchangeOutcome.Served>(closeResult.first.outcome)
        assertFalse(closeResult.first.reusable, "Connection: close must end keep-alive")

        val http10Result = serveRaw(exchange, "GET /$token/track HTTP/1.0\r\n\r\n")
        assertIs<ExchangeOutcome.Served>(http10Result.first.outcome)
        assertFalse(http10Result.first.reusable, "HTTP/1.0 without keep-alive must not reuse connection")

        val chunkedResult = serveRaw(exchange, "GET /$token/track HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n")
        assertFalse(chunkedResult.first.reusable, "Transfer-Encoding on GET must not reuse connection")

        val bodyOnGet = serveRaw(exchange, "GET /$token/track HTTP/1.1\r\nContent-Length: 4\r\n\r\n")
        assertFalse(bodyOnGet.first.reusable, "non-zero Content-Length on GET must not reuse connection")
    }

    @Test
    fun `media proxy rejects overlong request line with 431 rather than clean close`() {
        val exchange = MediaProxyExchange(token) { FakeResource(media) }
        val hugePath = "a".repeat(MediaProxy.MAX_LINE_BYTES + 32)
        val result = serveRaw(exchange, "GET /$token/$hugePath HTTP/1.1\r\n\r\n")
        assertEquals(431, assertIs<ExchangeOutcome.Rejected>(result.first.outcome).status)
        assertFalse(result.first.reusable)
    }

    @Test
    fun `media proxy percent decode ignores signed hex escapes`() {
        assertEquals("%-1", MediaProxyExchange.parsePath("/tok/%-1")?.resourceId)
        assertEquals("%+1", MediaProxyExchange.parsePath("/tok/%+1")?.resourceId)
        assertEquals("a b", MediaProxyExchange.parsePath("/tok/a%20b")?.resourceId)
    }

    @Test
    fun `media proxy strips crlf from content type and does not write 200 before open succeeds`() {
        val injected = MediaProxyExchange(token) {
            FakeResource(media, contentType = "audio/ogg\r\nX-Injected: evil")
        }
        val (_, rawBytes) = serveRaw(injected, "GET /$token/track HTTP/1.1\r\n\r\n")
        val head = String(rawBytes, Charsets.ISO_8859_1).substringBefore("\r\n\r\n")
        assertFalse(head.contains("\r\nX-Injected:"), "CRLF must be stripped from Content-Type: $head")

        val failing = MediaProxyExchange(token) {
            object : MediaResource {
                override val length: Long = 10L
                override val contentType: String = "audio/ogg"
                override fun open(offset: Long): InputStream = throw IOException("missing")
            }
        }
        val output = ByteArrayOutputStream()
        assertFailsWith<IOException> {
            failing.serve(
                ByteArrayInputStream("GET /$token/track HTTP/1.1\r\n\r\n".toByteArray(Charsets.ISO_8859_1)),
                output,
            )
        }
        assertEquals(0, output.size(), "must not commit 200 OK headers when resource.open fails")
    }

    @Test
    fun `rtcp bit vector cannot overflow packetId into ALL_PACKETS_LOST`() {
        val body = mutableListOf<Byte>()
        fun int32(v: Long) {
            body += (v ushr 24).toByte()
            body += (v ushr 16).toByte()
            body += (v ushr 8).toByte()
            body += v.toByte()
        }
        int32(20_002L)
        int32(20_001L)
        int32(0x43_41_53_54L) // 'CAST'
        body += 1.toByte() // checkpoint
        body += 1.toByte() // 1 loss field
        body += 0.toByte()
        body += 150.toByte()
        body += 2.toByte() // frameId 2
        body += 0xff.toByte()
        body += 0xfe.toByte() // packetId = 0xfffe
        body += 0xff.toByte() // all 8 follow-on bits set
        val header = byteArrayOf(
            ((0b100 shl 5) or 15).toByte(),
            206.toByte(),
            0,
            (body.size / 4).toByte(),
        )
        val parsed = assertNotNull(Rtcp.parse(header + body.toByteArray(), 20_002L, 20_001L, FrameId(3)))
        assertEquals(listOf(PacketNack(FrameId(2), 0xfffe)), parsed.nacks)
        assertTrue(parsed.nacks.none { it.isWholeFrame }, "follow-on bits must never turn into ALL_PACKETS_LOST")
    }

    @Test
    fun `frame assembler rejects crafted maxPacketId and bounds missingPackets`() {
        val assembler = FrameAssembler()
        val crafted = RtpPacket(
            payloadType = StreamConstants.VIDEO_PAYLOAD_TYPE,
            sequenceNumber = 1,
            marker = false,
            rtpTimestamp = 3000L,
            ssrc = 50_001L,
            isKeyFrame = true,
            frameId8 = 5,
            packetId = 0,
            maxPacketId = 65_534,
            referenceFrameId8 = 5,
            payload = byteArrayOf(1, 2, 3),
        )
        assertNull(assembler.add(crafted))
        assertEquals(FrameId.First, assembler.highest, "rejected packet must not advance highest")
        assertTrue(assembler.missingPackets(FrameId.First).isEmpty())

        val large = crafted.copy(frameId8 = 1, maxPacketId = 2_000, referenceFrameId8 = 1)
        assertNull(assembler.add(large))
        val missing = assembler.missingPackets(FrameId.First)
        assertTrue(missing.size <= Rtcp.MAX_LOSS_FIELDS * 9, "missing NACKs unbounded: ${missing.size}")
    }

    @Test
    fun `receiver session clears stale nacks when stall triggers key frame reset`() {
        val keys = StreamKeys(ByteArray(16) { 3 }, ByteArray(16) { 5 })
        val crypto = Crypto(keys.key, keys.ivMask)
        val stream = NegotiatedStream(
            kind = StreamKind.Video,
            senderSsrc = 50_001L,
            receiverSsrc = 50_002L,
            payloadType = StreamConstants.VIDEO_PAYLOAD_TYPE,
            timebase = StreamConstants.VIDEO_TIMEBASE,
            keys = keys,
        )
        val receiver = ReceiverSession(stream)
        val packetizer = RtpPacketizer(StreamConstants.VIDEO_PAYLOAD_TYPE, 50_001L)
        fun send(id: Long, key: Boolean) {
            val frame = EncryptedFrame(
                frameId = FrameId(id),
                referencedFrameId = if (key) FrameId(id) else FrameId(id - 1),
                rtpTimestamp = id * 3000L,
                isKeyFrame = key,
                payload = crypto.crypt(FrameId(id), byteArrayOf(1, 2, 3, 4)),
            )
            packetizer.packetize(frame).forEach { receiver.onPacket(it) }
        }
        send(0, key = true)
        send(2, key = false) // gap at frame 1
        var resetFeedback: ReceiverFeedback? = null
        repeat(6) {
            val parsed = assertNotNull(Rtcp.parse(receiver.feedback(), 50_002L, 50_001L, FrameId(2)))
            if (parsed.pictureLoss && resetFeedback == null) resetFeedback = parsed
        }
        val pli = assertNotNull(resetFeedback)
        assertTrue(pli.nacks.isEmpty(), "PLI reset round must not emit stale NACKs: ${pli.nacks}")
    }

    @Test
    fun `playback state interpolation ignores non-finite or non-positive speed`() {
        val nanSpeed = PlaybackState(10_000, 60_000, playing = true, buffering = false, speed = Float.NaN)
        assertEquals(10_000L, nanSpeed.interpolated(2_000L))
        val negSpeed = PlaybackState(10_000, 60_000, playing = true, buffering = false, speed = -2f)
        assertEquals(10_000L, negSpeed.interpolated(2_000L))
        val infSpeed = PlaybackState(10_000, 60_000, playing = true, buffering = false, speed = Float.POSITIVE_INFINITY)
        assertEquals(10_000L, infSpeed.interpolated(2_000L))
    }

    private fun serveRaw(exchange: MediaProxyExchange, raw: String): Pair<MediaProxyExchange.Result, ByteArray> {
        val out = ByteArrayOutputStream()
        val result = exchange.serve(ByteArrayInputStream(raw.toByteArray(Charsets.ISO_8859_1)), out)
        return result to out.toByteArray()
    }

    private class FakeResource(
        private val bytes: ByteArray,
        override val contentType: String = "audio/ogg",
    ) : MediaResource {
        override val length: Long get() = bytes.size.toLong()
        override fun open(offset: Long): InputStream =
            ByteArrayInputStream(bytes, offset.toInt(), bytes.size - offset.toInt())
    }
}
