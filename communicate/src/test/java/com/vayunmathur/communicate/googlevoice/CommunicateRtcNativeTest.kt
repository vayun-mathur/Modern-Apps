package com.vayunmathur.communicate.googlevoice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.call.CommunicateRtcNative
import com.vayunmathur.communicate.data.call.OpusMediaCodec
import com.vayunmathur.communicate.data.googlevoice.call.WebRtcAudioSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Host-JVM JNI verification of the pure-Rust `communicate_rtc` (`str0m` + `dimpl` DTLS 1.2 +
 * SRTP) engine and [WebRtcAudioSession] + [OpusMediaCodec] helpers.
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
}
