package com.vayunmathur.library.wearlink

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class WearLinkProtocolTest {

    @Test
    fun `frame round trips and stream decoder reads consecutive frames`() {
        val frames = listOf(
            WearLinkFrame(FrameType.MESSAGE, 42, "/x/y", "hello".encodeToByteArray()),
            WearLinkFrame(FrameType.DATA, 43, "/d", ByteArray(100) { it.toByte() }),
            WearLinkFrame(FrameType.PING, 44),
        )
        val out = ByteArrayOutputStream()
        frames.forEach { FrameCodec.encode(it, out) }
        val input = ByteArrayInputStream(out.toByteArray())
        frames.forEach { expected ->
            assertEquals(expected, FrameCodec.decode(input))
        }
        assertNull(FrameCodec.decode(input))
    }

    @Test
    fun `frame codec handles max message size while rejecting oversize and unknown types`() {
        val maxMsg = WearLinkFrame(
            FrameType.MESSAGE,
            1,
            "/communicate/thread-page",
            ByteArray(WearLinkProtocol.MAX_MESSAGE_BYTES) { (it % 251).toByte() },
        )
        val encoded = FrameCodec.encodeToBytes(maxMsg)
        assertEquals(maxMsg, FrameCodec.decode(ByteArrayInputStream(encoded)))
        assertEquals(16 * 1024, WearLinkProtocol.DATA_CHUNK_BYTES)

        val big = WearLinkFrame(
            FrameType.MESSAGE, 1, "/x", ByteArray(WearLinkProtocol.MAX_FRAME_PAYLOAD),
        )
        assertFailsWith<IllegalArgumentException> { FrameCodec.encodeToBytes(big) }
        // Corrupt length header.
        val bad = byteArrayOf(0, 0, 0, 2, 99, 0)
        assertFailsWith<java.io.IOException> { FrameCodec.decode(ByteArrayInputStream(bad)) }
    }

    @Test
    fun `handshake accepts same signer and app, rejects other signer or app`() {
        val cert = WearLinkHandshake.certHashHex("cert-der".encodeToByteArray())
        val nonce = ByteArray(WearLinkHandshake.NONCE_BYTES) { it.toByte() }
        val hello = HelloMessage(
            WearLinkProtocol.PROTOCOL_VERSION, "calendar_wear_companion",
            "com.vayunmathur.calendar", "watch-1", nonce,
            WearLinkHandshake.token(cert, nonce, "calendar_wear_companion"),
        )
        assertTrue(
            HandshakeVerifier.verify(hello, "calendar_wear_companion", cert, nonce)
                is HandshakeVerifier.Result.Accepted,
        )
        val otherCert = WearLinkHandshake.certHashHex("other".encodeToByteArray())
        assertTrue(
            HandshakeVerifier.verify(hello, "calendar_wear_companion", otherCert, nonce)
                is HandshakeVerifier.Result.Rejected,
        )
        assertTrue(
            HandshakeVerifier.verify(hello, "contacts_wear_companion", cert, nonce)
                is HandshakeVerifier.Result.Rejected,
        )
        // Replay into a new session (different nonce) fails.
        val newNonce = ByteArray(WearLinkHandshake.NONCE_BYTES) { (it + 9).toByte() }
        assertTrue(
            HandshakeVerifier.verify(hello, "calendar_wear_companion", cert, newNonce)
                is HandshakeVerifier.Result.Rejected,
        )
        // Hello binary round-trip.
        assertEquals(hello, HelloMessage.decode(hello.encode()))
    }

    @Test
    fun `handshake carries role and rejects mismatched roles`() {
        val cert = WearLinkHandshake.certHashHex("cert-der".encodeToByteArray())
        val nonce = ByteArray(WearLinkHandshake.NONCE_BYTES) { it.toByte() }
        fun hello(role: WearLinkRole?) = HelloMessage(
            WearLinkProtocol.PROTOCOL_VERSION, "watch_conduit",
            "com.vayunmathur.watch", "phone-1", nonce,
            WearLinkHandshake.token(cert, nonce, "watch_conduit", role), role,
        )
        // Phone hello accepted where a phone is required, rejected as a watch.
        assertTrue(
            HandshakeVerifier.verify(
                hello(WearLinkRole.PHONE), "watch_conduit", cert, nonce, WearLinkRole.PHONE,
            ) is HandshakeVerifier.Result.Accepted,
        )
        assertTrue(
            HandshakeVerifier.verify(
                hello(WearLinkRole.WATCH), "watch_conduit", cert, nonce, WearLinkRole.PHONE,
            ) is HandshakeVerifier.Result.Rejected,
        )
        // A pre-role hello carries no role and is rejected where one is required.
        assertTrue(
            HandshakeVerifier.verify(
                hello(null), "watch_conduit", cert, nonce, WearLinkRole.PHONE,
            ) is HandshakeVerifier.Result.Rejected,
        )
        // Role survives the binary round-trip.
        assertEquals(hello(WearLinkRole.WATCH), HelloMessage.decode(hello(WearLinkRole.WATCH).encode()))
    }

    @Test
    fun `handshake rejects empty or wrong-length nonces and binds role and stage into token`() {
        val cert = WearLinkHandshake.certHashHex("cert-der".encodeToByteArray())
        val initNonce = ByteArray(WearLinkHandshake.NONCE_BYTES) { (it + 1).toByte() }
        val ackNonce = ByteArray(WearLinkHandshake.NONCE_BYTES) { (it + 33).toByte() }
        val combined = initNonce + ackNonce

        // Empty or wrong-sized nonces fail both decode() and verify().
        for (badNonce in listOf(ByteArray(0), ByteArray(WearLinkHandshake.NONCE_BYTES - 1), ByteArray(32))) {
            val badHello = HelloMessage(
                WearLinkProtocol.PROTOCOL_VERSION,
                "watch_conduit",
                "com.vayunmathur.watch",
                "bad-1",
                badNonce,
                WearLinkHandshake.token(cert, badNonce, "watch_conduit", WearLinkRole.PHONE),
                WearLinkRole.PHONE,
            )
            assertNull(HelloMessage.decode(badHello.encode()))
            assertTrue(
                HandshakeVerifier.verify(
                    badHello, "watch_conduit", cert, badNonce, WearLinkRole.PHONE,
                ) is HandshakeVerifier.Result.Rejected,
            )
        }

        // Token is domain-separated by stage and sender role.
        val initToken = WearLinkHandshake.token(
            cert, initNonce, "watch_conduit", WearLinkRole.PHONE, HandshakeStage.INIT_HELLO,
        )
        val ackToken = WearLinkHandshake.token(
            cert, combined, "watch_conduit", WearLinkRole.WATCH, HandshakeStage.ACCEPT_ACK,
        )
        val confirmToken = WearLinkHandshake.token(
            cert, combined, "watch_conduit", WearLinkRole.PHONE, HandshakeStage.INIT_CONFIRM,
        )
        assertFalse(ackToken == confirmToken)
        assertFalse(
            WearLinkHandshake.token(cert, initNonce, "watch_conduit", WearLinkRole.PHONE) ==
                WearLinkHandshake.token(cert, initNonce, "watch_conduit", WearLinkRole.WATCH),
        )

        // Reflecting ACCEPT_ACK token into INIT_CONFIRM (or using wrong role) fails verification.
        val reflectedConfirm = HelloMessage(
            WearLinkProtocol.PROTOCOL_VERSION,
            "watch_conduit",
            "com.vayunmathur.watch",
            "phone-1",
            ackNonce,
            ackToken,
            WearLinkRole.PHONE,
        )
        assertTrue(
            HandshakeVerifier.verify(
                reflectedConfirm,
                "watch_conduit",
                cert,
                combined,
                WearLinkRole.PHONE,
                HandshakeStage.INIT_CONFIRM,
            ) is HandshakeVerifier.Result.Rejected,
        )

        val validConfirm = reflectedConfirm.copy(token = confirmToken)
        assertTrue(
            HandshakeVerifier.verify(
                validConfirm,
                "watch_conduit",
                cert,
                combined,
                WearLinkRole.PHONE,
                HandshakeStage.INIT_CONFIRM,
            ) is HandshakeVerifier.Result.Accepted,
        )

        // INIT_HELLO token cannot verify as ACCEPT_ACK even if combined nonce were truncated.
        val hello = HelloMessage(
            WearLinkProtocol.PROTOCOL_VERSION,
            "watch_conduit",
            "com.vayunmathur.watch",
            "phone-1",
            initNonce,
            initToken,
            WearLinkRole.PHONE,
        )
        assertTrue(
            HandshakeVerifier.verify(
                hello,
                "watch_conduit",
                cert,
                initNonce,
                WearLinkRole.PHONE,
                HandshakeStage.ACCEPT_ACK,
            ) is HandshakeVerifier.Result.Rejected,
        )

        // SeenNonces rejects replays and evicts oldest past capacity.
        val seenNonces = SeenNonces(capacity = 2)
        assertTrue(seenNonces.markIfNew(initNonce))
        assertFalse(seenNonces.markIfNew(initNonce))
        assertTrue(seenNonces.markIfNew(ackNonce))
        val thirdNonce = ByteArray(WearLinkHandshake.NONCE_BYTES) { (it + 99).toByte() }
        assertTrue(seenNonces.markIfNew(thirdNonce))
        assertTrue(seenNonces.markIfNew(initNonce))
    }

    @Test
    fun `data items chunk, reassemble out of order, reject stale and corrupt`() {
        val payload = ByteArray(40_000) { (it % 251).toByte() }
        val frames = DataItemCodec.chunk("/calendar/snapshot", 7L, payload)
        assertTrue(frames.size > 1)
        val reassembler = DataReassembler()
        var completed: ByteArray? = null
        // Reverse order: still completes only at the last missing chunk.
        for (frame in frames.reversed()) {
            val done = reassembler.onFrame(frame)
            if (done != null) completed = done
        }
        assertNotNull(completed)
        assertTrue(payload.contentEquals(completed))
        // Stale generation is ignored.
        val stale = DataItemCodec.chunk("/calendar/snapshot", 6L, "old".encodeToByteArray())
        assertNull(reassembler.onFrame(stale.first()))
        // Corrupted chunk (flip a byte) never completes.
        val badFrames = DataItemCodec.chunk("/other", 1L, payload)
        val corrupted = badFrames.first().let {
            val chunk = DataChunk.decodeBody(it.body)!!
            val bytes = chunk.bytes.copyOf().also { b -> b[0] = (b[0] + 1).toByte() }
            it.copy(body = chunk.copy(bytes = bytes).encodeBody())
        }
        val r2 = DataReassembler()
        var badCompleted: ByteArray? = null
        for (frame in listOf(corrupted) + badFrames.drop(1)) {
            r2.onFrame(frame)?.let { badCompleted = it }
        }
        assertNull(badCompleted)
    }

    @Test
    fun `data reassembler ignores stale generation that would displace newer pending`() {
        val newer = ByteArray(40_000) { (it % 251).toByte() }
        val stale = ByteArray(40_000) { ((it + 7) % 251).toByte() }
        val newerFrames = DataItemCodec.chunk("/calendar/snapshot", 8L, newer)
        val staleFrames = DataItemCodec.chunk("/calendar/snapshot", 7L, stale)
        val reassembler = DataReassembler()
        // Newer generation starts first; the stale generation must change nothing.
        assertNull(reassembler.onFrame(newerFrames[0]))
        for (frame in staleFrames) assertNull(reassembler.onFrame(frame))
        var completed: ByteArray? = null
        for (frame in newerFrames.drop(1)) reassembler.onFrame(frame)?.let { completed = it }
        assertNotNull(completed)
        assertTrue(newer.contentEquals(completed))
        // Replaying the already-applied generation must not deliver it a second time.
        val replay = DataItemCodec.chunk("/calendar/snapshot", 8L, newer)
        for (frame in replay) assertNull(reassembler.onFrame(frame))
    }

    @Test
    fun `data reassembler bounds chunk count, buffered bytes, and pending paths`() {
        val reassembler = DataReassembler(maxPendingPaths = 2)
        val sha = Sha256.hex(ByteArray(10))

        // Excessive chunk count is rejected without allocating pending state.
        val excessiveCount = WearLinkFrame(
            FrameType.DATA,
            1L,
            "/bad/count",
            DataChunk(1L, 0, DataReassembler.MAX_CHUNKS + 1, 10L, sha, ByteArray(5)).encodeBody(),
        )
        assertNull(reassembler.onFrame(excessiveCount))
        assertEquals(0, reassembler.pendingCount())

        // Cumulative buffered bytes exceeding totalSize drops the pending entry.
        val c0 = WearLinkFrame(
            FrameType.DATA,
            1L,
            "/bad/overflow",
            DataChunk(1L, 0, 2, 10L, sha, ByteArray(8)).encodeBody(),
        )
        val c1 = WearLinkFrame(
            FrameType.DATA,
            1L,
            "/bad/overflow",
            DataChunk(1L, 1, 2, 10L, sha, ByteArray(8)).encodeBody(),
        )
        assertNull(reassembler.onFrame(c0))
        assertEquals(1, reassembler.pendingCount())
        assertNull(reassembler.onFrame(c1))
        assertEquals(0, reassembler.pendingCount())

        // Mismatched totalSize in a subsequent chunk drops the pending entry.
        val m0 = WearLinkFrame(
            FrameType.DATA,
            2L,
            "/bad/mismatch",
            DataChunk(2L, 0, 2, 20L, sha, ByteArray(5)).encodeBody(),
        )
        val m1 = WearLinkFrame(
            FrameType.DATA,
            2L,
            "/bad/mismatch",
            DataChunk(2L, 1, 2, 30L, sha, ByteArray(5)).encodeBody(),
        )
        assertNull(reassembler.onFrame(m0))
        assertEquals(1, reassembler.pendingCount())
        assertNull(reassembler.onFrame(m1))
        assertEquals(0, reassembler.pendingCount())

        // Pending map is bounded to maxPendingPaths.
        for (i in 0 until 5) {
            val frame = WearLinkFrame(
                FrameType.DATA,
                1L,
                "/path/$i",
                DataChunk(1L, 0, 2, 20L, sha, ByteArray(5)).encodeBody(),
            )
            assertNull(reassembler.onFrame(frame))
        }
        assertEquals(2, reassembler.pendingCount())
    }

    @Test
    fun `stream header and receiver reject negative sizes and bad resume offsets`() {
        val negTotal = StreamHeader(-1L, Sha256.hex(ByteArray(0))).encodeBody()
        assertNull(StreamHeader.decodeBody(negTotal))

        val negStart = StreamHeader(10L, Sha256.hex(ByteArray(10)), startOffset = -5L).encodeBody()
        assertNull(StreamHeader.decodeBody(negStart))

        assertFailsWith<IllegalArgumentException> {
            StreamReceiver(StreamHeader(-1L, Sha256.hex(ByteArray(0))))
        }
        assertFailsWith<IllegalArgumentException> {
            StreamReceiver(StreamHeader(10L, Sha256.hex(ByteArray(10))), initialOffset = 11L)
        }
    }

    @Test
    fun `stream receiver verifies hash and sender resumes from ack offset`() {
        val data = ByteArray(50_000) { (it % 241).toByte() }
        val header = StreamHeader(data.size.toLong(), Sha256.hex(data))
        val sender = StreamSender(header, data.size.toLong())
        val receiver = StreamReceiver(header)
        val collected = ByteArrayOutputStream()
        while (true) {
            val offset = sender.nextOffset
            val chunk = sender.nextChunk { off, len ->
                data.copyOfRange(off.toInt(), off.toInt() + len)
            } ?: break
            assertTrue(receiver.onChunk(offset, chunk))
            collected.write(chunk)
        }
        assertTrue(sender.complete)
        assertTrue(receiver.verifyComplete())
        assertTrue(data.contentEquals(collected.toByteArray()))

        // Resume: receiver kept first 20_000 bytes, sender seeks.
        val prefix = data.copyOfRange(0, 20_000)
        val resumedReceiver = StreamReceiver(header, 20_000, java.io.ByteArrayInputStream(prefix))
        assertEquals(20_000L, resumedReceiver.ackOffset)
        val resumedSender = StreamSender(header, data.size.toLong())
        resumedSender.seekTo(resumedReceiver.ackOffset)
        while (true) {
            val offset = resumedSender.nextOffset
            val chunk = resumedSender.nextChunk { off, len ->
                data.copyOfRange(off.toInt(), off.toInt() + len)
            } ?: break
            assertTrue(resumedReceiver.onChunk(offset, chunk))
        }
        assertTrue(resumedReceiver.verifyComplete())

        // Tamper fails verification.
        val badReceiver = StreamReceiver(header)
        val badChunk = data.copyOfRange(0, 100).also { it[0] = (it[0] + 1).toByte() }
        assertTrue(badReceiver.onChunk(0, badChunk))
        assertFalse(badReceiver.verifyComplete())
        // Out-of-order chunk aborts.
        val ooo = StreamReceiver(header)
        assertFalse(ooo.onChunk(100, data.copyOfRange(100, 200)))
        assertTrue(ooo.failed)
    }

    @Test
    fun `stream sender rejects empty or oversized reads and receiver enforces prefixStream and overflow bounds`() {
        val header = StreamHeader(100L, Sha256.hex(ByteArray(100)))
        val sender = StreamSender(header, 100L)
        assertFailsWith<java.io.IOException> {
            sender.nextChunk { _, _ -> ByteArray(0) }
        }
        assertFailsWith<java.io.IOException> {
            sender.nextChunk { _, len -> ByteArray(len + 1) }
        }

        // Resuming with non-zero offset without prefixStream must fail fast.
        assertFailsWith<IllegalArgumentException> {
            StreamReceiver(header, initialOffset = 10L, prefixStream = null)
        }
        // Prefix stream longer than initialOffset must fail fast without reading unboundedly.
        assertFailsWith<IllegalArgumentException> {
            StreamReceiver(header, initialOffset = 10L, prefixStream = ByteArrayInputStream(ByteArray(20)))
        }
        // Overflow-safe check when totalSize is Long.MAX_VALUE.
        val hugeHeader = StreamHeader(Long.MAX_VALUE, Sha256.hex(ByteArray(0)))
        val hugeReceiver = StreamReceiver(hugeHeader)
        assertTrue(hugeReceiver.onChunk(0L, ByteArray(10)))
    }

    @Test
    fun `backoff doubles caps resets and trackers are bounded`() {
        val backoff = WearLinkBackoff(1_000, 30_000)
        assertEquals(1_000L, backoff.nextDelayMillis())
        assertEquals(2_000L, backoff.nextDelayMillis())
        assertEquals(4_000L, backoff.nextDelayMillis())
        repeat(10) { backoff.nextDelayMillis() }
        assertEquals(30_000L, backoff.nextDelayMillis())
        backoff.reset()
        assertEquals(1_000L, backoff.nextDelayMillis())

        val tracker = RequestTracker<String>()
        tracker.register(1, "a")
        assertEquals("a", tracker.complete(1))
        assertNull(tracker.complete(1))

        val seen = SeenMessageIds(capacity = 2)
        assertTrue(seen.markIfNew(1))
        assertFalse(seen.markIfNew(1))
        assertTrue(seen.markIfNew(2))
        assertTrue(seen.markIfNew(3)) // evicts 1
        assertTrue(seen.markIfNew(1))
    }

    @Test
    fun `in-memory pipe transports a framed message end to end`() {
        val serverToClient = PipedOutputStream()
        val clientInput = PipedInputStream(serverToClient)
        val frame = WearLinkFrame(FrameType.MESSAGE, 9, "/contacts/handoff", "x".encodeToByteArray())
        FrameCodec.encode(frame, serverToClient)
        assertEquals(frame, FrameCodec.decode(clientInput))
    }
}
