package com.vayunmathur.camera.domain

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Dimension derivation for every still container, incl. Motion Photo layouts. */
class StillDimensionsTest {

    private fun jpeg(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        out.write(byteArrayOf(0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08))
        out.write(byteArrayOf((height shr 8).toByte(), height.toByte()))
        out.write(byteArrayOf((width shr 8).toByte(), width.toByte()))
        out.write(byteArrayOf(0x03, 0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01))
        out.write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x08, 0x01, 0x01, 0x00, 0x00))
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return out.toByteArray()
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val size = payload.size + 8
        out.write(
            byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte())
        )
        out.write(type.toByteArray(Charsets.ISO_8859_1))
        out.write(payload)
        return out.toByteArray()
    }

    private fun ispe(width: Int, height: Int): ByteArray {
        val payload = ByteArrayOutputStream()
        payload.write(byteArrayOf(0, 0, 0, 0))
        payload.write(byteArrayOf((width shr 24).toByte(), (width shr 16).toByte(), (width shr 8).toByte(), width.toByte()))
        payload.write(
            byteArrayOf((height shr 24).toByte(), (height shr 16).toByte(), (height shr 8).toByte(), height.toByte())
        )
        return box("ispe", payload.toByteArray())
    }

    /** AVIF whose ipco lists a small (gain-sized) ispe first, primary ispe second. */
    private fun avif(primaryWidth: Int, primaryHeight: Int): ByteArray {
        val ftyp = box("ftyp", "avif".toByteArray() + byteArrayOf(0, 0, 0, 0) + "avif".toByteArray())
        val pitm = box("pitm", byteArrayOf(0, 0, 0, 0, 0, 1))
        val ipco = box("ipco", ispe(24, 18) + ispe(primaryWidth, primaryHeight))
        // ipma v0: one entry, item 1, one association -> ipco box 2 (the primary ispe).
        val ipmaPayload = ByteArrayOutputStream()
        ipmaPayload.write(byteArrayOf(0, 0, 0, 0))
        ipmaPayload.write(byteArrayOf(0, 1, 0, 1, 1, 2))
        val ipma = box("ipma", ipmaPayload.toByteArray())
        val iprp = box("iprp", ipco + ipma)
        val metaPayload = ByteArrayOutputStream()
        metaPayload.write(byteArrayOf(0, 0, 0, 0))
        metaPayload.write(pitm + iprp)
        return ftyp + box("meta", metaPayload.toByteArray())
    }

    @Test fun jpegSofDimensions() {
        assertEquals(StillDimensions(4032, 3024), StillDimensionParser.jpeg(jpeg(4032, 3024)))
        assertNull(StillDimensionParser.jpeg(byteArrayOf(0x01, 0x02)))
        assertNull(StillDimensionParser.jpeg(jpeg(0, 0)))
    }

    @Test fun jpegMotionPhotoKeepsDimensions() {
        val mp4 = byteArrayOf(0, 0, 0, 8, 0x66, 0x74, 0x79, 0x70)
        val motion = MotionPhotoWriter.assemble(jpeg(1920, 1080), mp4)
        assertEquals(StillDimensions(1920, 1080), StillDimensionParser.forBytes(motion))
    }

    @Test fun avifPrimaryIspeWinsOverGainIspe() {
        assertEquals(StillDimensions(64, 48), StillDimensionParser.avif(avif(64, 48)))
    }

    @Test fun avifMotionTrailerKeepsDimensions() {
        val mp4 = byteArrayOf(0, 0, 0, 8, 0x66, 0x74, 0x79, 0x70, 1, 2, 3)
        assertEquals(StillDimensions(64, 48), StillDimensionParser.forBytes(avif(64, 48) + mp4))
    }

    @Test fun tiffDimensionTags() {
        // Little-endian TIFF: IFD0 with ImageWidth=3000 (LONG), ExifIFD -> PixelY=2000.
        val tiff = ByteArrayOutputStream()
        tiff.write("II".toByteArray())
        tiff.write(byteArrayOf(0x2A, 0x00, 0x08, 0x00, 0x00, 0x00))
        // IFD0 at 8: 2 entries + next=0. Entry size 12.
        tiff.write(byteArrayOf(0x02, 0x00))
        // tag 256 (0x0100), type LONG(4), count 1, value 3000
        tiff.write(byteArrayOf(0x00, 0x01, 0x04, 0x00, 0x01, 0x00, 0x00, 0x00))
        tiff.write(byteArrayOf((3000 and 0xFF).toByte(), ((3000 shr 8) and 0xFF).toByte(), 0x00, 0x00))
        // tag 257 (0x0101), type LONG(4), count 1, value 2000
        tiff.write(byteArrayOf(0x01, 0x01, 0x04, 0x00, 0x01, 0x00, 0x00, 0x00))
        tiff.write(byteArrayOf((2000 and 0xFF).toByte(), ((2000 shr 8) and 0xFF).toByte(), 0x00, 0x00))
        tiff.write(byteArrayOf(0x00, 0x00, 0x00, 0x00))
        assertEquals(StillDimensions(3000, 2000), StillDimensionParser.tiff(tiff.toByteArray()))
        assertNull(StillDimensionParser.tiff(byteArrayOf(0x01)))
    }

    @Test fun guardsNeverAcceptZero() {
        assertNull(StillDimensions.firstValid(StillDimensions(0, 0), null))
        assertEquals(
            StillDimensions(10, 20),
            StillDimensions.firstValid(StillDimensions(0, 20), StillDimensions(10, 20)),
        )
        assertEquals(StillDimensions(20, 10), StillDimensions.upright(10, 20, 90))
        assertEquals(StillDimensions(10, 20), StillDimensions.upright(10, 20, 180))
    }
}
