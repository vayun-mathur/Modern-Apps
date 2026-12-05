package com.vayunmathur.photos.domain

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The gallery must never display 0x0 when the file header knows the size. */
class ImageDimensionsTest {

    private fun jpeg(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        out.write(byteArrayOf(0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08))
        out.write(byteArrayOf((height shr 8).toByte(), height.toByte()))
        out.write(byteArrayOf((width shr 8).toByte(), width.toByte()))
        out.write(byteArrayOf(0x03, 0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01))
        out.write(byteArrayOf(0xFF.toByte(), 0xDA.toByte()))
        return out.toByteArray()
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val size = payload.size + 8
        out.write(byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte()))
        out.write(type.toByteArray(Charsets.ISO_8859_1))
        out.write(payload)
        return out.toByteArray()
    }

    private fun ispe(width: Int, height: Int): ByteArray {
        val payload = ByteArrayOutputStream()
        payload.write(byteArrayOf(0, 0, 0, 0))
        payload.write(
            byteArrayOf((width shr 24).toByte(), (width shr 16).toByte(), (width shr 8).toByte(), width.toByte())
        )
        payload.write(
            byteArrayOf((height shr 24).toByte(), (height shr 16).toByte(), (height shr 8).toByte(), height.toByte())
        )
        return box("ispe", payload.toByteArray())
    }

    private fun avif(primaryWidth: Int, primaryHeight: Int): ByteArray {
        val ftyp = box("ftyp", "avif".toByteArray() + byteArrayOf(0, 0, 0, 0) + "avif".toByteArray())
        val pitm = box("pitm", byteArrayOf(0, 0, 0, 0, 0, 1))
        val ipco = box("ipco", ispe(24, 18) + ispe(primaryWidth, primaryHeight))
        val ipmaPayload = ByteArrayOutputStream()
        ipmaPayload.write(byteArrayOf(0, 0, 0, 0))
        ipmaPayload.write(byteArrayOf(0, 1, 0, 1, 1, 2))
        val iprp = box("iprp", ipco + box("ipma", ipmaPayload.toByteArray()))
        val metaPayload = ByteArrayOutputStream()
        metaPayload.write(byteArrayOf(0, 0, 0, 0))
        metaPayload.write(pitm + iprp)
        return ftyp + box("meta", metaPayload.toByteArray())
    }

    @Test fun jpegMotionPhotoDimensionsFromHeader() {
        val mp4 = byteArrayOf(0, 0, 0, 8, 0x66, 0x74, 0x79, 0x70)
        assertEquals(ImageDimensions(1920, 1080), ImageDimensionParser.forBytes(jpeg(1920, 1080) + mp4))
    }

    @Test fun avifPrimaryIspeNotGainIspe() {
        val mp4 = byteArrayOf(0, 0, 0, 8, 0x66, 0x74, 0x79, 0x70)
        assertEquals(ImageDimensions(64, 48), ImageDimensionParser.forBytes(avif(64, 48) + mp4))
    }

    @Test fun unknownStaysUnknown() {
        assertNull(ImageDimensionParser.forBytes(byteArrayOf(1, 2, 3)))
        assertNull(ImageDimensionParser.forBytes(jpeg(0, 0)))
    }
}
