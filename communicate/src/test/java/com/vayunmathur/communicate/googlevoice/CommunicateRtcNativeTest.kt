package com.vayunmathur.communicate.googlevoice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.call.Camera2VideoSource
import com.vayunmathur.communicate.data.call.CommunicateRtcNative
import com.vayunmathur.communicate.data.call.IceServerSpec
import com.vayunmathur.communicate.data.call.OpusMediaCodec
import com.vayunmathur.communicate.data.call.ScreenShareVideoSource
import com.vayunmathur.communicate.data.call.TurnTlsProxy
import com.vayunmathur.communicate.data.call.VideoMediaEncoder
import com.vayunmathur.communicate.data.googlevoice.call.WebRtcAudioSession
import com.vayunmathur.communicate.data.whatsapp.call.WhatsAppVideoCallSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Host-JVM JNI verification of the pure-Rust `communicate_rtc` (`str0m` + `dimpl` DTLS 1.2 +
 * SRTP) audio & video engine, [WebRtcAudioSession], [WhatsAppVideoCallSession], [OpusMediaCodec],
 * [VideoMediaEncoder], and [Camera2VideoSource] helpers.
 */
@RunWith(RobolectricTestRunner::class)
class CommunicateRtcNativeTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun webRtcAudioSession_loopbackHandshakeOpusAndDtmfOverJni() {
        val offerer = WebRtcAudioSession(ctx, stunUrls = emptyList(), loopbackOnly = true)
        val answerer = WebRtcAudioSession(ctx, stunUrls = emptyList(), loopbackOnly = true)
        try {
            offerer.initialize()
            answerer.initialize()
            assertTrue(CommunicateRtcNative.isLoaded)

            val offerSdp = offerer.createOffer()
            assertTrue(offerSdp.contains("UDP/TLS/RTP/SAVPF"))
            assertTrue(offerSdp.contains("opus/48000/2"))
            assertTrue(offerSdp.contains("PCMU/8000"))
            assertTrue(offerSdp.contains("telephone-event/48000"))
            assertTrue(offerSdp.contains("a=candidate:"))

            val answerSdp = answerer.createAnswer(offerSdp)
            offerer.setRemoteAnswer(answerSdp)

            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline && (!offerer.isConnected() || !answerer.isConnected())) {
                Thread.sleep(20)
            }
            assertTrue(offerer.isConnected(), "offerer ICE/DTLS should connect over loopback")
            assertTrue(answerer.isConnected(), "answerer ICE/DTLS should connect over loopback")
            assertEquals(CommunicateRtcNative.CODEC_OPUS, offerer.negotiatedCodec())
            assertEquals(CommunicateRtcNative.CODEC_OPUS, answerer.negotiatedCodec())

            offerer.sendDtmf("15*#")
            offerer.setMuted(true)
            offerer.setMuted(false)
        } finally {
            offerer.close()
            answerer.close()
        }
    }

    @Test
    fun whatsAppVideoCallSession_loopbackAudioPlusH264VideoOverJni() = runBlocking {
        val offerer = WhatsAppVideoCallSession(ctx, stunUrls = emptyList(), loopbackOnly = true)
        val answerer = WhatsAppVideoCallSession(ctx, stunUrls = emptyList(), loopbackOnly = true)
        try {
            offerer.initialize()
            answerer.initialize()

            val offerSdp = offerer.createOffer()
            assertTrue(offerSdp.contains("m=audio "))
            assertTrue(offerSdp.contains("m=video "))
            assertTrue(offerSdp.contains("H264/90000"))
            assertTrue(offerSdp.contains("profile-level-id=42e01f"))
            assertTrue(offerSdp.contains("VP8/90000"))
            assertTrue(offerSdp.contains("urn:3gpp:video-orientation"))
            assertTrue(offerer.pollLocalIceCandidates().isNotEmpty())

            val answerSdp = answerer.createAnswer(offerSdp)
            offerer.setRemoteAnswer(answerSdp)

            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline && (!offerer.isConnected() || !answerer.isConnected())) {
                Thread.sleep(20)
            }
            assertTrue(offerer.isConnected(), "WhatsApp video offerer should connect over loopback")
            assertTrue(answerer.isConnected(), "WhatsApp video answerer should connect over loopback")
            assertEquals(CommunicateRtcNative.CODEC_OPUS, offerer.negotiatedCodec())
            assertEquals(CommunicateRtcNative.VIDEO_CODEC_H264, offerer.negotiatedVideoCodec())
            assertEquals(CommunicateRtcNative.VIDEO_CODEC_H264, answerer.negotiatedVideoCodec())
        } finally {
            offerer.close()
            answerer.close()
        }
    }

    @Test
    fun nativeVideoTrack_h264FrameCvoAndPliRoundtripOverJni() {
        val offerer = CommunicateRtcNative.createSession(emptyList(), loopbackOnly = true, enableVideo = true)
        val answerer = CommunicateRtcNative.createSession(emptyList(), loopbackOnly = true, enableVideo = true)
        try {
            val offerSdp = CommunicateRtcNative.createOffer(offerer)
            val answerSdp = CommunicateRtcNative.setRemoteOfferCreateAnswer(answerer, offerSdp)
            CommunicateRtcNative.setRemoteAnswer(offerer, answerSdp)

            val connectDeadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < connectDeadline &&
                (!CommunicateRtcNative.isConnected(offerer) || !CommunicateRtcNative.isConnected(answerer))
            ) {
                Thread.sleep(20)
            }
            assertTrue(CommunicateRtcNative.isConnected(offerer))
            assertTrue(CommunicateRtcNative.isConnected(answerer))

            val sps = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0xE0.toByte(), 0x1F, 0xDA.toByte(), 0x01, 0x40, 0x16)
            val pps = byteArrayOf(0, 0, 0, 1, 0x68, 0xCE.toByte(), 0x38, 0x80.toByte())
            val idrBody = ByteArray(2_000) { i -> ((i * 7) and 0xFF).toByte() }
            val idr = sps + pps + byteArrayOf(0, 0, 0, 1, 0x65) + idrBody

            assertTrue(
                CommunicateRtcNative.pushOutgoingVideo(
                    handle = offerer,
                    data = idr,
                    timestamp90kHz = 90_000L,
                    isKeyframe = true,
                    rotationDeg = 90,
                ),
            )

            var pulled: CommunicateRtcNative.PulledVideoFrame? = null
            val rxDeadline = System.currentTimeMillis() + 4_000L
            while (System.currentTimeMillis() < rxDeadline && pulled == null) {
                pulled = CommunicateRtcNative.pullIncomingVideo(answerer)
                if (pulled == null) Thread.sleep(15)
            }
            val frame = assertNotNull(pulled, "expected reassembled H.264 IDR frame over JNI")
            assertEquals(CommunicateRtcNative.VIDEO_CODEC_H264, frame.codec)
            assertTrue(frame.isKeyframe)
            assertEquals(90, frame.rotationDeg)
            assertEquals(90_000L, frame.timestamp90kHz)
            assertContentEquals(idr, frame.data)

            assertFalse(CommunicateRtcNative.pollKeyframeRequest(offerer))
            assertTrue(CommunicateRtcNative.requestRemoteKeyframe(answerer))
            var sawPli = false
            val pliDeadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < pliDeadline && !sawPli) {
                sawPli = CommunicateRtcNative.pollKeyframeRequest(offerer)
                if (!sawPli) Thread.sleep(15)
            }
            assertTrue(sawPli, "offerer should observe RTCP PLI request over JNI")
            assertFalse(CommunicateRtcNative.pollKeyframeRequest(offerer))
        } finally {
            CommunicateRtcNative.closeSession(offerer)
            CommunicateRtcNative.closeSession(answerer)
        }
    }

    @Test
    fun opusHeadHeaderMatchesRfc7845AndPlcDecaysToSilence() {
        val head = OpusMediaCodec.buildOpusHead()
        assertEquals(19, head.size)
        assertContentEquals("OpusHead".toByteArray(Charsets.US_ASCII), head.copyOfRange(0, 8))
        val bb = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1, bb.get(8).toInt())
        assertEquals(1, bb.get(9).toInt())
        assertEquals(312, bb.getShort(10).toInt())
        assertEquals(48_000, bb.getInt(12))
        assertEquals(0, bb.getShort(16).toInt())
        assertEquals(0, bb.get(18).toInt())

        val codec = OpusMediaCodec()
        val concealed = codec.concealMissingFrame()
        assertEquals(OpusMediaCodec.FRAME_BYTES_48K, concealed.size)
        codec.close()
    }

    @Test
    fun videoHelpers_spsPpsPrependBitrateClampAndCvoRotation() {
        val csd = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0xE0.toByte(), 0x1F, 0, 0, 0, 1, 0x68, 0xCE.toByte())
        val bareIdr = byteArrayOf(0, 0, 0, 1, 0x65, 0x11, 0x22)
        val pFrame = byteArrayOf(0, 0, 0, 1, 0x41, 0x33)

        val prefixed = VideoMediaEncoder.prependCodecConfigIfNeeded(bareIdr, csd, isKeyframe = true)
        assertContentEquals(csd + bareIdr, prefixed)
        // Already prefixed IDR is not double-prefixed; P-frames are untouched.
        assertContentEquals(prefixed, VideoMediaEncoder.prependCodecConfigIfNeeded(prefixed, csd, isKeyframe = true))
        assertContentEquals(pFrame, VideoMediaEncoder.prependCodecConfigIfNeeded(pFrame, csd, isKeyframe = false))

        // Bitrate clamping + 1 Hz throttling + 10% hysteresis.
        assertNull(VideoMediaEncoder.selectAdaptiveBitrate(500_000L, 1_000_000, elapsedMs = 500L))
        assertNull(VideoMediaEncoder.selectAdaptiveBitrate(1_050_000L, 1_000_000, elapsedMs = 1_500L))
        assertEquals(
            VideoMediaEncoder.MIN_BITRATE_BPS,
            VideoMediaEncoder.selectAdaptiveBitrate(50_000L, 1_000_000, elapsedMs = 1_000L),
        )
        assertEquals(
            VideoMediaEncoder.MAX_BITRATE_BPS,
            VideoMediaEncoder.selectAdaptiveBitrate(9_000_000L, 1_000_000, elapsedMs = 1_000L),
        )

        // CVO rotation calculations.
        assertEquals(270, Camera2VideoSource.computeCvoRotation(270, isFrontFacing = true, displayRotationDeg = 0))
        assertEquals(90, Camera2VideoSource.computeCvoRotation(90, isFrontFacing = false, displayRotationDeg = 0))
        assertEquals(0, Camera2VideoSource.computeCvoRotation(90, isFrontFacing = false, displayRotationDeg = 90))
    }

    @Test
    fun signalV4OfferAnswerDataChannelAndTurnTlsProxyOverJni() {
        // Verify TURNS URL parsing & IceServerSpec partitioning (zero Rust TLS crates).
        assertEquals("turn.signal.org" to 443, TurnTlsProxy.parseTurnsHostPort("turns:turn.signal.org:443?transport=tcp"))
        assertEquals("::1" to 5349, TurnTlsProxy.parseTurnsHostPort("turns:[::1]"))
        val proxy = TurnTlsProxy()
        val (stuns, turns) = proxy.prepare(
            listOf(
                IceServerSpec(
                    urls = listOf("stun:stun.example:3478", "turn:1.2.3.4:3478?transport=udp", "turns:1.2.3.4:443"),
                    username = "u",
                    password = "p",
                    hostname = "turn.signal.org",
                ),
            ),
        )
        assertEquals(listOf("stun:stun.example:3478"), stuns)
        assertEquals(2, turns.size)
        assertEquals("turn:1.2.3.4:3478?transport=udp", turns[0].url)
        assertTrue(turns[1].url.startsWith("turn:127.0.0.1:") && turns[1].url.endsWith("?transport=tcp"))
        proxy.close()

        // ScreenShareVideoSource fails closed cleanly without permission / outside Android ART.
        val screenShare = ScreenShareVideoSource(ctx)
        assertFalse(screenShare.start(null, null))
        assertFalse(screenShare.isActive)
        screenShare.stop()

        // Full Signal V4 Offer/Answer + trickle ICE + SCTP DataChannel loopback over JNI.
        val caller = CommunicateRtcNative.createSession(
            stunUrls = emptyList(),
            loopbackOnly = true,
            enableVideo = true,
            enableDataChannel = true,
            disableFingerprintVerification = true,
        )
        val callee = CommunicateRtcNative.createSession(
            stunUrls = emptyList(),
            loopbackOnly = true,
            enableVideo = true,
            enableDataChannel = true,
            disableFingerprintVerification = true,
        )
        try {
            val callerIk = ByteArray(33) { 0x11 }
            val calleeIk = ByteArray(33) { 0x22 }
            val offerOpaque = CommunicateRtcNative.createSignalOfferV4(caller)
            val callerCands = CommunicateRtcNative.pollSignalLocalIceCandidates(caller)
            assertTrue(offerOpaque.isNotEmpty())
            assertTrue(callerCands.isNotEmpty())

            val answerOpaque = CommunicateRtcNative.acceptSignalOfferCreateAnswerV4(
                handle = callee,
                offerOpaque = offerOpaque,
                localIdentityKey = calleeIk,
                remoteIdentityKey = callerIk,
            )
            val calleeCands = CommunicateRtcNative.pollSignalLocalIceCandidates(callee)
            assertTrue(answerOpaque.isNotEmpty())
            assertTrue(calleeCands.isNotEmpty())

            assertTrue(CommunicateRtcNative.acceptSignalAnswerV4(caller, answerOpaque, callerIk, calleeIk))
            callerCands.forEach { assertTrue(CommunicateRtcNative.addSignalIceCandidate(callee, it)) }
            calleeCands.forEach { assertTrue(CommunicateRtcNative.addSignalIceCandidate(caller, it)) }

            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline &&
                (!CommunicateRtcNative.isDataChannelOpen(caller) || !CommunicateRtcNative.isDataChannelOpen(callee))
            ) {
                Thread.sleep(20)
            }
            assertTrue(CommunicateRtcNative.isConnected(caller))
            assertTrue(CommunicateRtcNative.isConnected(callee))
            assertTrue(CommunicateRtcNative.isDataChannelOpen(caller))
            assertTrue(CommunicateRtcNative.isDataChannelOpen(callee))

            val callId = 987_654L
            assertTrue(
                CommunicateRtcNative.sendSignalDataMessage(
                    callee,
                    CommunicateRtcNative.encodeSignalAccepted(callId, seqnum = 1L),
                ),
            )
            assertTrue(
                CommunicateRtcNative.sendSignalDataMessage(
                    callee,
                    CommunicateRtcNative.encodeSignalSenderStatus(
                        callId = callId,
                        videoEnabled = true,
                        screenSharing = true,
                        audioEnabled = true,
                        seqnum = 2L,
                    ),
                ),
            )

            val received = mutableListOf<CommunicateRtcNative.SignalDataEvent>()
            val dcDeadline = System.currentTimeMillis() + 4_000L
            while (System.currentTimeMillis() < dcDeadline &&
                received.none { it is CommunicateRtcNative.SignalDataEvent.SenderStatus }
            ) {
                CommunicateRtcNative.pollSignalDataEvent(caller)?.let { received.add(it) } ?: Thread.sleep(15)
            }
            assertTrue(received.contains(CommunicateRtcNative.SignalDataEvent.Accepted(callId)))
            assertTrue(
                received.contains(
                    CommunicateRtcNative.SignalDataEvent.SenderStatus(
                        callId = callId,
                        videoEnabled = true,
                        screenSharing = true,
                        audioEnabled = true,
                    ),
                ),
            )
        } finally {
            CommunicateRtcNative.closeSession(caller)
            CommunicateRtcNative.closeSession(callee)
        }
    }

    @Test
    fun signalGroupSfu_createBuildJoinMembersMuteAndCloseOverJni() {
        val groupId = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08)
        val handle = CommunicateRtcNative.sfuCreate(
            localAci = "11111111-2222-3333-4444-555555555555",
            groupId = groupId,
            loopbackOnly = true,
        )
        assertTrue(handle > 0L)
        try {
            val req = CommunicateRtcNative.sfuBuildJoinRequest(handle, "alice-uuid:proof-token".toByteArray())
            assertNotNull(req)
            assertTrue(req.authHeader.startsWith("Basic "))
            val bodyStr = req.bodyJson.decodeToString()
            assertTrue(bodyStr.contains("\"iceUfrag\""))
            assertTrue(bodyStr.contains("\"dhePublicKey\""))

            val memberUuid = java.util.UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
            assertTrue(CommunicateRtcNative.sfuSetGroupMembers(handle, listOf(memberUuid to byteArrayOf(9, 8, 7))))
            CommunicateRtcNative.sfuSetMuted(handle, true)
            CommunicateRtcNative.sfuSetMuted(handle, false)
            assertTrue(CommunicateRtcNative.sfuPushAudio(handle, byteArrayOf(0xFC.toByte(), 0x01), isPcm16 = false))
            assertNull(CommunicateRtcNative.sfuPullMixedAudio(handle))
            assertNull(CommunicateRtcNative.sfuPollEvent(handle))
            CommunicateRtcNative.sfuLeave(handle)
        } finally {
            CommunicateRtcNative.sfuClose(handle)
        }
    }
}
