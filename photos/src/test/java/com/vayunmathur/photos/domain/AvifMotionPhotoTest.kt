package com.vayunmathur.photos.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure-JVM tests for [AvifMotionPhoto]: ISOBMFF XMP item + MP4 trailer. */
class AvifMotionPhotoTest {

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        val size = out.size
        out[0] = (size shr 24).toByte(); out[1] = (size shr 16).toByte()
        out[2] = (size shr 8).toByte(); out[3] = size.toByte()
        type.toByteArray(Charsets.US_ASCII).copyInto(out, 4)
        payload.copyInto(out, 8)
        return out
    }

    private fun u16(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun u32(v: Int) =
        byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    /** Minimal AVIF: ftyp + meta(iinf mime XMP id=2, iloc) + mdat(XMP) + MP4 trailer. */
    private fun avifMotion(mp4: ByteArray, xmpOverride: String? = null): ByteArray {
        val xmp = (xmpOverride
            ?: """<x:xmpmeta><rdf:RDF><rdf:Description GCamera:MotionPhoto="1" """ +
            """GCamera:MicroVideo="1" GCamera:MicroVideoOffset="${mp4.size}"/></rdf:RDF></x:xmpmeta>"""
            ).toByteArray(Charsets.UTF_8)
        // Layout sizes first: ftyp(16) + meta header, so XMP extent offset is
        // computed after building meta with a placeholder iloc, then rebuilt.
        fun build(xmpOffset: Int): ByteArray {
            val infe = box(
                "infe",
                byteArrayOf(2, 0, 0, 0) + u16(2) + u16(0) + "mime".toByteArray() + byteArrayOf(0) +
                    "application/rdf+xml".toByteArray() + byteArrayOf(0) + byteArrayOf(0),
            )
            val iinf = box("iinf", u32(0) + u16(1) + infe)
            val ilocPayload = byteArrayOf(1, 0, 0, 0) + byteArrayOf(0x44, 0) + u16(1) +
                u16(2) + u16(0) + u16(0) + u16(1) + u32(xmpOffset) + u32(xmp.size)
            val iloc = box("iloc", ilocPayload)
            val meta = box("meta", u32(0) + iinf + iloc)
            val ftyp = box("ftyp", "avif".toByteArray() + u32(0) + "avifmif1".toByteArray())
            val mdat = box("mdat", xmp)
            return ftyp + meta + mdat + mp4
        }
        val probe = build(0)
        val xmpOffset = probe.size - mp4.size - xmp.size
        return build(xmpOffset)
    }

    private val mp4 = byteArrayOf(0, 0, 0, 24) + "ftypmp42".toByteArray() + "FAKECLIP".toByteArray()

    @Test fun parsesXmpItemAndExtractsTrailer() {
        val bytes = avifMotion(mp4)
        val info = AvifMotionPhoto.parse(bytes)
        assertTrue(info != null, "AVIF motion photo must parse")
        assertEquals(mp4.size.toLong(), info.videoLength)
        assertEquals((bytes.size - mp4.size).toLong(), info.videoStart(bytes.size.toLong()))
        assertTrue(AvifMotionPhoto.extractVideo(bytes)!!.contentEquals(mp4))
        assertTrue(AvifMotionPhoto.isAvif(bytes))
    }

    @Test fun rejectsPlainAvifAndNonMotionXmp() {
        assertNull(AvifMotionPhoto.parse(avifMotion(mp4, "<x:xmpmeta/>")))
        assertNull(AvifMotionPhoto.parse(byteArrayOf(1, 2, 3)))
        assertNull(AvifMotionPhoto.extractVideo(byteArrayOf(1, 2, 3)))
    }

    @Test fun motionVideoStartIsFromEndOfFile() {
        // MicroVideoOffset is the clip length (bytes from EOF), not an
        // absolute start: a 1000-byte file with a 200-byte clip starts at 800.
        assertEquals(800L, MotionPhotoXmp.motionVideoStart(fileSize = 1000L, microVideoOffset = 200L))
        assertNull(MotionPhotoXmp.motionVideoStart(fileSize = 100L, microVideoOffset = 200L))
        assertNull(MotionPhotoXmp.motionVideoStart(fileSize = -1L, microVideoOffset = 200L))
    }
}
