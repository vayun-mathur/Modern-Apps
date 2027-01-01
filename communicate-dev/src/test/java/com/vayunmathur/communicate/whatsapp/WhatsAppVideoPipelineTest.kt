package com.vayunmathur.communicate.whatsapp

import com.vayunmathur.communicate.data.call.Camera2VideoSource
import com.vayunmathur.communicate.data.call.CommunicateRtcNative
import com.vayunmathur.communicate.data.call.VideoMediaEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure JVM unit tests for the Phase B video pipeline helpers shared by WhatsApp and Signal.
 */
class WhatsAppVideoPipelineTest {

    @Test
    fun parsePackedVideoFrame_decodesHeaderAndRejectsMalformed() {
        val payload = byteArrayOf(0, 0, 0, 1, 0x65, 0x10, 0x20)
        val raw = ByteBuffer.allocate(CommunicateRtcNative.VIDEO_HEADER_LEN + payload.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(CommunicateRtcNative.VIDEO_CODEC_H264.toByte())
            .put(CommunicateRtcNative.VIDEO_FLAG_KEYFRAME.toByte())
            .putShort(270)
            .putLong(180_000L)
            .put(payload)
            .array()

        val parsed = assertNotNull(CommunicateRtcNative.parsePackedVideoFrame(raw))
        assertEquals(CommunicateRtcNative.VIDEO_CODEC_H264, parsed.codec)
        assertTrue(parsed.isKeyframe)
        assertEquals(270, parsed.rotationDeg)
        assertEquals(180_000L, parsed.timestamp90kHz)
        assertContentEquals(payload, parsed.data)

        assertNull(CommunicateRtcNative.parsePackedVideoFrame(ByteArray(0)))
        assertNull(CommunicateRtcNative.parsePackedVideoFrame(ByteArray(11)))
        assertNull(CommunicateRtcNative.parsePackedVideoFrame(ByteArray(16)))
    }

    @Test
    fun videoEncoderHelpers_prependSpsPpsAndClampAdaptiveBitrate() {
        val csd = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0xE0.toByte(), 0x1F)
        val idr = byteArrayOf(0, 0, 0, 1, 0x65, 0xAA.toByte())
        assertContentEquals(
            csd + idr,
            VideoMediaEncoder.prependCodecConfigIfNeeded(idr, csd, isKeyframe = true),
        )
        assertEquals(
            500_000,
            VideoMediaEncoder.selectAdaptiveBitrate(500_000L, 1_000_000, elapsedMs = 1_000L),
        )
        assertNull(VideoMediaEncoder.selectAdaptiveBitrate(-1L, 1_000_000, elapsedMs = 2_000L))
    }

    @Test
    fun camera2CvoRotation_normalizesToCardinalAngles() {
        assertEquals(0, Camera2VideoSource.computeCvoRotation(0, isFrontFacing = true))
        assertEquals(90, Camera2VideoSource.computeCvoRotation(90, isFrontFacing = false))
        assertEquals(180, Camera2VideoSource.computeCvoRotation(180, isFrontFacing = true))
        assertEquals(270, Camera2VideoSource.computeCvoRotation(270, isFrontFacing = true))
    }
}
