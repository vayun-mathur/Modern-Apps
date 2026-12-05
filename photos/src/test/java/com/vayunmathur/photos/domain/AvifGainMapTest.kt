package com.vayunmathur.photos.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AvifGainMapTest {

    private fun box(type: String, payload: ByteArray): ByteArray {
        val size = payload.size + 8
        return byteArrayOf(
            (size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte(),
        ) + type.toByteArray(Charsets.ISO_8859_1) + payload
    }

    private fun infe(id: Int, type: String): ByteArray {
        val payload = byteArrayOf(0, 0, 0, 2, (id shr 8).toByte(), id.toByte(), 0, 0) +
            type.toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0)
        return box("infe", payload)
    }

    private fun fraction(value: Float): ByteArray {
        val den = 1_000_000
        val num = (value * den).toInt()
        return byteArrayOf(
            (num shr 24).toByte(), (num shr 16).toByte(), (num shr 8).toByte(), num.toByte(),
            (den shr 24).toByte(), (den shr 16).toByte(), (den shr 8).toByte(), den.toByte(),
        )
    }

    /** Minimal AVIF carrying a tmap gain map, laid out like the camera mux writes. */
    private fun ultraHdrAvif(hdrCapacityMax: Float = 2f): ByteArray {
        val tmapMetadata = fraction(0f) + fraction(2f) + fraction(1f) + fraction(0f) +
            fraction(0f) + fraction(0f) + fraction(hdrCapacityMax) + byteArrayOf(1)
        fun build(tmapOffset: Int): ByteArray {
            val pitm = box("pitm", byteArrayOf(0, 0, 0, 0, 0, 1))
            val iinfPayload = byteArrayOf(0, 0, 0, 0, 0, 3) +
                infe(1, "av01") + infe(2, "av01") + infe(3, "tmap")
            val iinf = box("iinf", iinfPayload)
            val dimgPayload = byteArrayOf(0, 3, 0, 2, 0, 2, 0, 1)
            val iref = box("iref", byteArrayOf(0, 0, 0, 0) + box("dimg", dimgPayload))
            val ilocPayload = byteArrayOf(1, 0, 0, 0, 0x44, 0, 0, 1, 0, 3, 0, 0, 0, 0, 0, 1) +
                byteArrayOf(
                    (tmapOffset shr 24).toByte(), (tmapOffset shr 16).toByte(),
                    (tmapOffset shr 8).toByte(), tmapOffset.toByte(),
                    0, 0, 0, tmapMetadata.size.toByte(),
                )
            val iloc = box("iloc", ilocPayload)
            val meta = box("meta", byteArrayOf(0, 0, 0, 0) + pitm + iinf + iref + iloc)
            val ftyp = box("ftyp", "avif".toByteArray() + byteArrayOf(0, 0, 0, 0) + "avifmif1".toByteArray())
            return ftyp + meta + box("mdat", tmapMetadata)
        }
        // Two passes: measure the mdat payload offset, then rebuild with it.
        val probe = build(0)
        val metaEnd = probe.size - (tmapMetadata.size + 8)
        return build(metaEnd + 8)
    }

    @Test
    fun detectsTmapGainMapAndCapacity() {
        val detection = AvifGainMapParser.detect(ultraHdrAvif(hdrCapacityMax = 3f))
        assertNotNull(detection)
        assertEquals(1, detection.primaryItemId)
        assertEquals(2, detection.gainItemId)
        assertEquals(3, detection.tmapItemId)
        assertEquals(3f, detection.hdrCapacityMax!!, 1e-5f)
    }

    @Test
    fun plainAvifAndNonAvifAreNotUltraHdr() {
        assertNull(AvifGainMapParser.detect(byteArrayOf(1, 2, 3)))
        val ftypOnly = box("ftyp", "avif".toByteArray() + ByteArray(8))
        assertNull(AvifGainMapParser.detect(ftypOnly))
    }

    @Test
    fun headerPrefixStillDetectsWithoutCapacity() {
        val full = ultraHdrAvif()
        val prefix = full.copyOfRange(0, full.size - 65) // drop mdat payload
        val detection = AvifGainMapParser.detect(prefix)
        assertNotNull(detection)
        assertNull(detection.hdrCapacityMax)
    }

    @Test
    fun playbackDecidesHdrOnlyWithGainMapAndHdrDisplay() {
        val detection = AvifGainMapParser.detect(ultraHdrAvif())
        assertEquals(
            GainMapPlaybackMode.HDR,
            GainMapPlayback.decide("image/avif", detection, platformGainMapAttached = false, hdrDisplayCapable = true),
        )
        assertEquals(
            GainMapPlaybackMode.SDR,
            GainMapPlayback.decide("image/avif", detection, platformGainMapAttached = false, hdrDisplayCapable = false),
        )
        assertEquals(
            GainMapPlaybackMode.SDR,
            GainMapPlayback.decide("image/avif", null, platformGainMapAttached = false, hdrDisplayCapable = true),
        )
        // JPEG_R keeps its existing platform-gainmap route.
        assertEquals(
            GainMapPlaybackMode.HDR,
            GainMapPlayback.decide("image/jpeg", null, platformGainMapAttached = true, hdrDisplayCapable = true),
        )
    }

    @Test
    fun applyGainMapBoostsLinearLight() {
        val out = GainMapPlayback.applyGainMap(
            floatArrayOf(0.25f, 0.5f), byteArrayOf(0, -1), hdrCapacityMax = 2f,
        )
        assertEquals(0.25f, out[0], 1e-6f)
        assertEquals(2.0f, out[1], 1e-3f) // 0.5 * 2^2
        assertTrue(out[1] > 1f, "HDR values exceed SDR white")
    }
}
