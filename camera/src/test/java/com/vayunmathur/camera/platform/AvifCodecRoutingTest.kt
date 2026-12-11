package com.vayunmathur.camera.platform

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure ranking tests for [AvifCodecRouting] (hardware image/avif > hardware
 * video/av01 > OS software image/avif > OS software video/av01) plus OBU
 * framing and bitrate helpers in [AvifHardwareEncoder].
 */
class AvifCodecRoutingTest {

    private fun caps(
        name: String,
        mime: String,
        isHardware: Boolean,
        maxW: Int = 3840,
        maxH: Int = 2176,
        maxArea: Long = maxW.toLong() * maxH.toLong(),
    ) = AvifEncoderCapabilities(
        codecName = name,
        mimeType = mime,
        isHardware = isHardware,
        minWidth = 64,
        maxWidth = maxW,
        minHeight = 64,
        maxHeight = maxH,
        maxArea = maxArea,
        widthAlignment = 8,
        heightAlignment = 8,
        maxBitrate = 100_000_000,
        supportsCq = false,
        canSwapWidthHeight = true,
    )

    @Test
    fun ranksHardwareImageThenHardwareVideoThenSoftwareImageThenSoftwareVideo() {
        val swVideo = caps("c2.android.av1.encoder", AV1_VIDEO_MIME, isHardware = false, maxW = 1920, maxH = 1080)
        val swImage = caps("c2.android.avif.encoder", AVIF_IMAGE_MIME, isHardware = false, maxW = 4096, maxH = 4096)
        val hwVideo = caps("c2.google.av1.encoder", AV1_VIDEO_MIME, isHardware = true, maxW = 3840, maxH = 2176)
        val hwImage = caps("c2.vendor.avif.encoder", AVIF_IMAGE_MIME, isHardware = true, maxW = 8192, maxH = 8192)
        val unrelated = caps("c2.google.hevc.encoder", "video/hevc", isHardware = true)

        val ranked = AvifCodecRouting.ranked(listOf(unrelated, swVideo, swImage, hwVideo, hwImage))
        assertEquals(listOf(hwImage, hwVideo, swImage, swVideo), ranked)
        assertEquals(hwImage, AvifCodecRouting.selectBest(ranked))
        assertEquals(hwVideo, AvifCodecRouting.selectVideoAv1(ranked))
        assertTrue(AvifCodecRouting.hasHardwareEncoder(ranked))
    }

    @Test
    fun hardwareVideoAv1SelectedOnPixel9ClassDevices() {
        val swVideo = caps("c2.android.av1.encoder", AV1_VIDEO_MIME, isHardware = false, maxW = 1920, maxH = 1080)
        val hwVideo = caps("c2.google.av1.encoder", AV1_VIDEO_MIME, isHardware = true, maxW = 3840, maxH = 2176)
        assertEquals(hwVideo, AvifCodecRouting.selectBest(listOf(swVideo, hwVideo)))
        assertTrue(AvifCodecRouting.hasHardwareEncoder(listOf(swVideo, hwVideo)))
    }

    @Test
    fun softwareVideoAv1UsedWhenNoHardwareEncoderExists() {
        val swVideo = caps("c2.android.av1.encoder", AV1_VIDEO_MIME, isHardware = false, maxW = 1920, maxH = 1080)
        assertEquals(swVideo, AvifCodecRouting.selectBest(listOf(swVideo)))
        assertFalse(AvifCodecRouting.hasHardwareEncoder(listOf(swVideo)))
    }

    @Test
    fun tieBreaksWithinSameTierByLargerMaxArea() {
        val smaller = caps("c2.vendor.av1.small", AV1_VIDEO_MIME, isHardware = true, maxW = 1920, maxH = 1080)
        val larger = caps("c2.vendor.av1.large", AV1_VIDEO_MIME, isHardware = true, maxW = 3840, maxH = 2176)
        assertEquals(larger, AvifCodecRouting.selectBest(listOf(smaller, larger)))
    }

    @Test
    fun noSupportedEncodersReturnsNull() {
        assertNull(AvifCodecRouting.selectBest(emptyList()))
        assertNull(AvifCodecRouting.selectVideoAv1(emptyList()))
        assertFalse(AvifCodecRouting.hasHardwareEncoder(emptyList()))
    }

    @Test
    fun extractsSequenceHeaderFromRawObuAndAv1cCsd0() {
        // OBU_SEQUENCE_HEADER (0x0A), size=3, payload=[1,2,3]
        val seqObu = byteArrayOf(0x0A, 0x03, 0x01, 0x02, 0x03)
        // OBU_FRAME (0x32), size=2, payload=[0xAA, 0xBB]
        val frameObu = byteArrayOf(0x32, 0x02, 0xAA.toByte(), 0xBB.toByte())
        // OBU_TEMPORAL_DELIMITER (0x12, 0x00)
        val tdObu = byteArrayOf(0x12, 0x00)

        assertTrue(AvifHardwareEncoder.startsWithSequenceHeaderObu(seqObu))
        assertFalse(AvifHardwareEncoder.startsWithSequenceHeaderObu(frameObu))

        // From raw OBU stream (with TD prefix):
        assertContentEquals(seqObu, AvifHardwareEncoder.extractSequenceHeaderObu(tdObu + seqObu + frameObu))

        // From av1C box payload (0x81 header + 3 bytes + configOBUs):
        val av1c = byteArrayOf(0x81.toByte(), 0x08, 0x0C, 0x00) + seqObu
        val extracted = AvifHardwareEncoder.extractSequenceHeaderObu(av1c)
        assertNotNull(extracted)
        assertContentEquals(seqObu, extracted)

        // Prepending to a frame lacking sequence header:
        assertContentEquals(seqObu + frameObu, AvifHardwareEncoder.ensureSequenceHeaderObu(frameObu, seqObu))

        // Inserting after a leading temporal delimiter:
        assertContentEquals(
            tdObu + seqObu + frameObu,
            AvifHardwareEncoder.ensureSequenceHeaderObu(tdObu + frameObu, seqObu),
        )

        // Frame already carrying sequence header is returned untouched:
        val alreadyComplete = seqObu + frameObu
        assertContentEquals(alreadyComplete, AvifHardwareEncoder.ensureSequenceHeaderObu(alreadyComplete, seqObu))
    }

    @Test
    fun vbrBitrateFollowsFloorScalingAndCodecCeiling() {
        assertEquals(25_000_000, AvifHardwareEncoder.targetVbrBitrate(640, 480, 100_000_000))
        // 1536 * 2040 * 24 = 75,202,560
        assertEquals(75_202_560, AvifHardwareEncoder.targetVbrBitrate(1536, 2040, 100_000_000))
        // Clamped by codec maxBitrate
        assertEquals(40_000_000, AvifHardwareEncoder.targetVbrBitrate(1536, 2040, 40_000_000))
    }
}
