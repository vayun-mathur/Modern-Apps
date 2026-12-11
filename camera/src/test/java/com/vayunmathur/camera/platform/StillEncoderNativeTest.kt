package com.vayunmathur.camera.platform

import com.vayunmathur.camera.domain.MotionPhotoWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Host-side AVIF container mux round-trips through the real JNI bridge (host .so). */
class StillEncoderNativeTest {

    /**
     * Minimal valid AV1 Sequence Header OBU (Main Profile 0, level 4.0, 8-bit,
     * 4:2:0, BT.709/sRGB full-range, 64x48) followed by a dummy frame OBU.
     */
    private fun syntheticAv1Obu(): ByteArray {
        val bits = mutableListOf<Int>()
        fun push(value: Int, count: Int) {
            for (i in (count - 1) downTo 0) bits += (value shr i) and 1
        }
        push(0, 3) // seq_profile = 0 (Main)
        push(1, 1) // still_picture
        push(1, 1) // reduced_still_picture_header
        push(8, 5) // seq_level_idx_0 = 8 (4.0)
        push(5, 4) // width_bits = 6
        push(5, 4) // height_bits = 6
        push(63, 6) // 64
        push(47, 6) // 48
        push(0, 3) // sb, filter_intra, intra_edge
        push(0, 1) // superres
        push(1, 1) // cdef
        push(0, 1) // restoration
        push(0, 1) // high_bitdepth = 0
        push(0, 1) // monochrome = 0
        push(1, 1) // color_description_present = 1
        push(1, 8) // BT.709 primaries
        push(13, 8) // sRGB transfer
        push(1, 8) // BT.709 matrix
        push(1, 1) // full range
        push(0, 2) // chroma_sample_position = 0
        push(0, 2) // separate_uv_delta_q, film_grain
        push(1, 1) // trailing bit
        while (bits.size % 8 != 0) bits += 0
        val payload = ByteArray(bits.size / 8) { i ->
            var acc = 0
            for (b in 0 until 8) acc = (acc shl 1) or bits[i * 8 + b]
            acc.toByte()
        }
        return byteArrayOf(0x0A, payload.size.toByte()) +
            payload +
            byteArrayOf(0x32, 0x04, 0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte())
    }

    private fun sampleTiff(): ByteArray =
        "II*\u0000\u0008\u0000\u0000\u0000GPSMARK".toByteArray(Charsets.ISO_8859_1)

    @Test
    fun muxAvifStillBuildsSingleTileWithExifGainMapAndMotionPhoto() {
        if (!StitchNative.isAvailable) return // host lib not built in this environment
        val obu = syntheticAv1Obu()
        val tiff = sampleTiff()
        val mp4 = byteArrayOf(0, 0, 0, 24) + "ftypmp42FAKECLIP".toByteArray(Charsets.US_ASCII)
        val xmp = MotionPhotoWriter.buildAvifMotionPhotoXmp(mp4.size)

        val encoded = StitchNative.muxAvifStill(
            tiles = arrayOf(obu),
            gridCols = 1,
            gridRows = 1,
            tileWidth = 64,
            tileHeight = 48,
            outputWidth = 64,
            outputHeight = 48,
            fullRange = true,
            exif = tiff,
            gainBitstream = obu,
            gainWidth = 32,
            gainHeight = 24,
            gainMin = 0f,
            gainMax = 2f,
            gainGamma = 1f,
            offsetSdr = 0.015625f,
            offsetHdr = 0.015625f,
            hdrCapacityMin = 0f,
            hdrCapacityMax = 2f,
            motionXmp = xmp,
            motionMp4 = mp4,
        )
        assertNotNull(encoded)
        assertTrue(encoded.size > 12)
        assertEquals("ftypavif", String(encoded, 4, 8, Charsets.US_ASCII))
        val text = String(encoded, Charsets.ISO_8859_1)
        assertTrue("Exif" in text, "AVIF must carry an Exif item")
        assertTrue("GPSMARK" in text, "AVIF Exif item must carry the TIFF payload")
        assertTrue("tmap" in text, "AVIF must carry a tmap gain-map item")
        assertTrue("application/rdf+xml" in text, "AVIF must carry a Motion Photo XMP item")
        assertTrue(encoded.takeLast(mp4.size).toByteArray().contentEquals(mp4))
    }

    @Test
    fun muxAvifStillBuilds2x2GridAndSupportsPostMuxHelpers() {
        if (!StitchNative.isAvailable) return
        val obu = syntheticAv1Obu()
        val bare = StitchNative.muxAvifStill(
            tiles = arrayOf(obu, obu, obu, obu),
            gridCols = 2,
            gridRows = 2,
            tileWidth = 1536,
            tileHeight = 2040,
            outputWidth = 3060,
            outputHeight = 4080,
            fullRange = true,
            exif = null,
            gainBitstream = null,
            gainWidth = 0,
            gainHeight = 0,
            gainMin = 0f,
            gainMax = 0f,
            gainGamma = 0f,
            offsetSdr = 0f,
            offsetHdr = 0f,
            hdrCapacityMin = 0f,
            hdrCapacityMax = 0f,
            motionXmp = null,
            motionMp4 = null,
        )
        assertNotNull(bare)
        assertEquals("ftypavif", String(bare, 4, 8, Charsets.US_ASCII))
        assertTrue("grid" in String(bare, Charsets.ISO_8859_1))

        val tiff = sampleTiff()
        val withExif = StitchNative.muxAvifExif(bare, tiff)
        assertNotNull(withExif)
        assertTrue("GPSMARK" in String(withExif, Charsets.ISO_8859_1))
        assertNull(StitchNative.muxAvifExif(bare, byteArrayOf(1, 2, 3)))
        assertNull(StitchNative.muxAvifExif(withExif, tiff))

        val mp4 = byteArrayOf(0, 0, 0, 24) + "ftypmp42FAKECLIP".toByteArray(Charsets.US_ASCII)
        val xmp = MotionPhotoWriter.buildAvifMotionPhotoXmp(mp4.size)
        val withMotion = StitchNative.muxAvifMotionPhoto(withExif, xmp, mp4)
        assertNotNull(withMotion)
        assertTrue(withMotion.takeLast(mp4.size).toByteArray().contentEquals(mp4))
        assertNull(
            StitchNative.muxAvifMotionPhoto(
                bare,
                MotionPhotoWriter.buildAvifMotionPhotoXmp(999),
                mp4,
            ),
        )
    }

    @Test
    fun muxAvifStillRejectsInvalidInputs() {
        if (!StitchNative.isAvailable) return
        val obu = syntheticAv1Obu()
        // Empty tile array
        assertNull(
            StitchNative.muxAvifStill(
                emptyArray(), 1, 1, 64, 48, 64, 48, true,
                null, null, 0, 0, 0f, 0f, 0f, 0f, 0f, 0f, 0f, null, null,
            ),
        )
        // Tile count mismatch (1 tile for 2x2 grid)
        assertNull(
            StitchNative.muxAvifStill(
                arrayOf(obu), 2, 2, 64, 48, 128, 96, true,
                null, null, 0, 0, 0f, 0f, 0f, 0f, 0f, 0f, 0f, null, null,
            ),
        )
        // Invalid EXIF payload
        assertNull(
            StitchNative.muxAvifStill(
                arrayOf(obu), 1, 1, 64, 48, 64, 48, true,
                byteArrayOf(1, 2, 3), null, 0, 0, 0f, 0f, 0f, 0f, 0f, 0f, 0f, null, null,
            ),
        )
        // Garbage non-OBU tile bytes
        assertNull(
            StitchNative.muxAvifStill(
                arrayOf(byteArrayOf(0xFF.toByte(), 0x00)), 1, 1, 64, 48, 64, 48, true,
                null, null, 0, 0, 0f, 0f, 0f, 0f, 0f, 0f, 0f, null, null,
            ),
        )
    }
}
