package com.vayunmathur.musichoarder.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class OggOpusTaggerTest {
    @Test
    fun remuxWebmToOggOpus_validatesOggMagicCrc32OpusHeadOpusTagsAndLargeCoverArt() {
        // Large 70 KiB cover forces OpusTags packet to span multiple OggS continuation pages (>65,025 bytes)
        val largeCover = ByteArray(70_000) { idx -> (idx * 31 and 0xFF).toByte() }
        largeCover[0] = 0xFF.toByte()
        largeCover[1] = 0xD8.toByte()

        val tags =
            AudioTags(
                title = "Voyager",
                artist = "Daft Punk",
                albumArtist = "Daft Punk",
                album = "Discovery",
                trackNumber = 10,
                trackTotal = 14,
                discNumber = 1,
                discTotal = 1,
                year = "2001",
                genre = "House",
                lyrics = "[00:05.00] Instrumental groove",
                comment = "yt:tEJpLDEOivA",
                coverArt = largeCover,
                coverMimeType = "image/jpeg",
            )

        // Two synthetic 20 ms CELT stereo Opus packets (TOC = 0xFC -> config 31 = 20ms, 1 frame)
        val pkt1 = byteArrayOf(0xFC.toByte(), 0x11, 0x22, 0x33, 0x44)
        val pkt2 = byteArrayOf(0xFC.toByte(), 0x55, 0x66, 0x77, 0x88.toByte())
        val webm = buildMinimalWebmOpus(listOf(pkt1, pkt2))

        val ogg = OggOpusTagger.remuxWebmToOggOpus(webm, tags)

        assertTrue("Output must start with OggS magic", OggOpusTagger.isOgg(ogg))
        assertTrue("Every Ogg page CRC-32 must verify", OggOpusTagger.verifyAllPageCrcs(ogg))
        assertEquals(0x02, ogg[5].toInt() and 0x02) // BOS flag on page 0

        // Corrupting a single payload byte must fail CRC verification
        val corrupted = ogg.copyOf()
        corrupted[corrupted.size - 1] = (corrupted[corrupted.size - 1].toInt() xor 0x01).toByte()
        assertFalse(OggOpusTagger.verifyAllPageCrcs(corrupted))

        val readBack = OggOpusTagger.readOggOpusTags(ogg)
        assertNotNull(readBack)
        assertEquals("Voyager", readBack?.title)
        assertEquals("Daft Punk", readBack?.artist)
        assertEquals("Daft Punk", readBack?.albumArtist)
        assertEquals("Discovery", readBack?.album)
        assertEquals(10, readBack?.trackNumber)
        assertEquals(14, readBack?.trackTotal)
        assertEquals("2001", readBack?.year)
        assertEquals("House", readBack?.genre)
        assertEquals("[00:05.00] Instrumental groove", readBack?.lyrics)
        assertEquals("yt:tEJpLDEOivA", readBack?.comment)
        assertEquals("image/jpeg", readBack?.coverMimeType)
        assertArrayEquals(largeCover, readBack?.coverArt)
    }

    @Test
    fun retagOggOpus_updatesVorbisCommentsAndPreservesValidCrcs() {
        val opusHead = WebmOpusDemuxer.buildDefaultOpusHead()
        val pkt = byteArrayOf(0xFC.toByte(), 0xAA.toByte(), 0xBB.toByte())
        val initial =
            OggOpusTagger.muxOpusPackets(
                opusHead,
                listOf(pkt),
                AudioTags(title = "Old Title", artist = "Old"),
            )
        val updated =
            OggOpusTagger.retagOggOpus(
                initial,
                AudioTags(title = "New Title", artist = "New Artist", year = "2026"),
            )

        assertTrue(OggOpusTagger.verifyAllPageCrcs(updated))
        val parsed = OggOpusTagger.readOggOpusTags(updated)
        assertEquals("New Title", parsed?.title)
        assertEquals("New Artist", parsed?.artist)
        assertEquals("2026", parsed?.year)
    }

    @Test
    fun opusPacketSamples48k_computesStandardFrameDurations() {
        // config 31 (CELT 20 ms = 960 samples), code 0 (1 frame) -> 960
        assertEquals(960, WebmOpusDemuxer.opusPacketSamples48k(byteArrayOf(0xFC.toByte(), 0x00)))
        // config 31 (CELT 20 ms = 960 samples), code 1 (2 frames) -> 1920
        assertEquals(1920, WebmOpusDemuxer.opusPacketSamples48k(byteArrayOf(0xFD.toByte(), 0x00)))
        // config 16 (CELT 2.5 ms = 120 samples), code 0 -> 120
        assertEquals(120, WebmOpusDemuxer.opusPacketSamples48k(byteArrayOf(0x80.toByte(), 0x00)))
    }

    private fun buildMinimalWebmOpus(packets: List<ByteArray>): ByteArray {
        val ebmlHeader = ebmlElement(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()), ByteArray(0))
        val trackNum = ebmlElement(byteArrayOf(0xD7.toByte()), byteArrayOf(0x01))
        val codecId = ebmlElement(byteArrayOf(0x86.toByte()), "A_OPUS".toByteArray(Charsets.US_ASCII))
        val codecPriv = ebmlElement(byteArrayOf(0x63, 0xA2.toByte()), WebmOpusDemuxer.buildDefaultOpusHead())
        val trackEntry = ebmlElement(byteArrayOf(0xAE.toByte()), trackNum + codecId + codecPriv)
        val tracks = ebmlElement(byteArrayOf(0x16, 0x54, 0xAE.toByte(), 0x6B), trackEntry)

        val clusterBody = ByteArrayOutputStream()
        for (pkt in packets) {
            // SimpleBlock payload: track VINT (0x81 = track 1), rel timecode (0x00, 0x00), flags (0x80 keyframe)
            val block = byteArrayOf(0x81.toByte(), 0x00, 0x00, 0x80.toByte()) + pkt
            clusterBody.write(ebmlElement(byteArrayOf(0xA3.toByte()), block))
        }
        val cluster = ebmlElement(byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75), clusterBody.toByteArray())
        val segment = ebmlElement(byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67), tracks + cluster)
        return ebmlHeader + segment
    }

    private fun ebmlElement(
        idBytes: ByteArray,
        payload: ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(idBytes)
        val size = payload.size
        require(size < 16383)
        if (size < 127) {
            out.write(0x80 or size)
        } else {
            out.write(0x40 or ((size ushr 8) and 0x3F))
            out.write(size and 0xFF)
        }
        out.write(payload)
        return out.toByteArray()
    }
}
