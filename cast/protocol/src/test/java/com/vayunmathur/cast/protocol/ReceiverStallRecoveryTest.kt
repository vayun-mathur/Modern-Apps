package com.vayunmathur.cast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Stall scenarios: a gap that never fills must end in a key-frame request and resync. */
class ReceiverStallRecoveryTest {

    private val keys = StreamKeys(
        key = ByteArray(16) { (it * 7).toByte() },
        ivMask = ByteArray(16) { (it * 11 + 3).toByte() },
    )
    private val crypto = Crypto(keys.key, keys.ivMask)

    private fun stream() = NegotiatedStream(
        kind = StreamKind.Video,
        senderSsrc = 50_001L,
        receiverSsrc = 50_002L,
        payloadType = StreamConstants.VIDEO_PAYLOAD_TYPE,
        timebase = StreamConstants.VIDEO_TIMEBASE,
        keys = keys,
    )

    private fun frame(id: Long, isKeyFrame: Boolean): EncryptedFrame {
        val plaintext = ByteArray(400) { ((it * 31 + id) and 0xff).toByte() }
        return EncryptedFrame(
            frameId = FrameId(id),
            referencedFrameId = if (isKeyFrame) FrameId(id) else FrameId(id - 1),
            rtpTimestamp = id * 3000,
            isKeyFrame = isKeyFrame,
            payload = crypto.crypt(FrameId(id), plaintext),
        )
    }

    @Test
    fun `a permanent gap asks for a key frame and the next key frame resynchronises`() {
        val receiver = ReceiverSession(stream())
        val packetizer = RtpPacketizer(StreamConstants.VIDEO_PAYLOAD_TYPE, 50_001L)
        fun send(id: Long, key: Boolean) =
            packetizer.packetize(frame(id, key)).flatMap { receiver.onPacket(it) }

        assertEquals(listOf(FrameId(0)), send(0, true).map { it.frameId })
        // Frame 1 never arrives; frames behind it queue but cannot be delivered.
        send(2, false)
        send(3, false)
        var pli = false
        repeat(12) {
            val parsed = Rtcp.parse(receiver.feedback(), 50_002L, 50_001L, receiver.checkpoint)
            if (parsed?.pictureLoss == true) pli = true
        }
        assertTrue(pli, "a stalled session must ask for a key frame")
        val released = assertNotNull(send(10, true).firstOrNull())
        assertEquals(FrameId(10), released.frameId)
        assertEquals(FrameId(10), receiver.checkpoint)
    }

    @Test
    fun `heartbeat loss is distinguishable from a live peer`() {
        val watchdog = HeartbeatWatchdog(SessionTimeouts.HEARTBEAT_TIMEOUT_MS)
        watchdog.arm(0L)
        watchdog.note(10_000L)
        assertTrue(watchdog.isAlive(20_000L))
        // No further notes: the peer is declared gone at the bound.
        assertTrue(!watchdog.isAlive(10_000L + SessionTimeouts.HEARTBEAT_TIMEOUT_MS))
    }
}
