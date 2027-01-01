package com.vayunmathur.musichoarder.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.ByteArrayOutputStream

class Mp4AtomTaggerTest {
    private val fakeJpeg =
        byteArrayOf(
            0xFF.toByte(),
            0xD8.toByte(),
            0xFF.toByte(),
            0xE0.toByte(),
            0x01,
            0x02,
            0x03,
            0xFF.toByte(),
            0xD9.toByte(),
        )
    private val sampleTags =
        AudioTags(
            title = "Digital Love",
            artist = "Daft Punk",
            albumArtist = "Daft Punk",
            album = "Discovery",
            trackNumber = 3,
            trackTotal = 12,
            discNumber = 1,
            discTotal = 2,
            year = "2026",
            genre = "Electronic",
            lyrics = "Last night I had a dream about you",
            comment = "yt:4whD6uAryMs",
            coverArt = fakeJpeg,
            coverMimeType = "image/jpeg",
        )

    @Test
    fun tagMp4_moovBeforeMdat_shiftsStcoAndCo64AndRoundTripsAllAtoms() {
        val mdatPayload = "AUDIO_CHUNK_0___AUDIO_CHUNK_1___".toByteArray(Charsets.US_ASCII)
        val original = buildMinimalMp4(moovBeforeMdat = true, mdatPayload = mdatPayload, useCo64 = false)
        val originalOffsets = Mp4AtomTagger.readChunkOffsets(original)
        assertEquals(2, originalOffsets.size)
        // Verify original offsets point at exact sentinels in mdat
        assertEquals("AUDIO_CHUNK_0___", String(original, originalOffsets[0].toInt(), 16, Charsets.US_ASCII))
        assertEquals("AUDIO_CHUNK_1___", String(original, originalOffsets[1].toInt(), 16, Charsets.US_ASCII))

        val tagged = Mp4AtomTagger.tagMp4(original, sampleTags)
        val delta = (tagged.size - original.size).toLong()
        assert(delta > 0L)

        val shiftedOffsets = Mp4AtomTagger.readChunkOffsets(tagged)
        assertEquals(originalOffsets.map { it + delta }, shiftedOffsets)
        // Verify shifted offsets STILL point at the exact audio sample bytes inside mdat!
        assertEquals("AUDIO_CHUNK_0___", String(tagged, shiftedOffsets[0].toInt(), 16, Charsets.US_ASCII))
        assertEquals("AUDIO_CHUNK_1___", String(tagged, shiftedOffsets[1].toInt(), 16, Charsets.US_ASCII))

        val readBack = Mp4AtomTagger.readTags(tagged)
        assertNotNull(readBack)
        assertEquals("Digital Love", readBack?.title)
        assertEquals("Daft Punk", readBack?.artist)
        assertEquals("Daft Punk", readBack?.albumArtist)
        assertEquals("Discovery", readBack?.album)
        assertEquals(3, readBack?.trackNumber)
        assertEquals(12, readBack?.trackTotal)
        assertEquals(1, readBack?.discNumber)
        assertEquals(2, readBack?.discTotal)
        assertEquals("2026", readBack?.year)
        assertEquals("Electronic", readBack?.genre)
        assertEquals("Last night I had a dream about you", readBack?.lyrics)
        assertEquals("yt:4whD6uAryMs", readBack?.comment)
        assertArrayEquals(fakeJpeg, readBack?.coverArt)
    }

    @Test
    fun tagMp4_moovBeforeMdat_shiftsCo64OffsetsAccurately() {
        val mdatPayload = "CO64_SAMPLE_AAAA_CO64_SAMPLE_BBB".toByteArray(Charsets.US_ASCII)
        val original = buildMinimalMp4(moovBeforeMdat = true, mdatPayload = mdatPayload, useCo64 = true)
        val originalOffsets = Mp4AtomTagger.readChunkOffsets(original)
        val tagged = Mp4AtomTagger.tagMp4(original, sampleTags)
        val delta = (tagged.size - original.size).toLong()
        val shiftedOffsets = Mp4AtomTagger.readChunkOffsets(tagged)
        assertEquals(originalOffsets.map { it + delta }, shiftedOffsets)
        assertEquals("CO64_SAMPLE_AAAA", String(tagged, shiftedOffsets[0].toInt(), 16, Charsets.US_ASCII))
    }

    @Test
    fun tagMp4_mdatBeforeMoov_preservesStcoOffsetsAndRoundTripsTags() {
        val mdatPayload = "TRAILING_MOOV_00TRAILING_MOOV_01".toByteArray(Charsets.US_ASCII)
        val original = buildMinimalMp4(moovBeforeMdat = false, mdatPayload = mdatPayload, useCo64 = false)
        val originalOffsets = Mp4AtomTagger.readChunkOffsets(original)

        val tagged = Mp4AtomTagger.tagMp4(original, sampleTags)
        val afterOffsets = Mp4AtomTagger.readChunkOffsets(tagged)
        assertEquals(originalOffsets, afterOffsets)
        assertEquals("TRAILING_MOOV_00", String(tagged, afterOffsets[0].toInt(), 16, Charsets.US_ASCII))
        assertEquals("TRAILING_MOOV_01", String(tagged, afterOffsets[1].toInt(), 16, Charsets.US_ASCII))

        val readBack = Mp4AtomTagger.readTags(tagged)
        assertEquals(sampleTags, readBack)
    }

    @Test
    fun tagMp4_retaggingReplacesUdtaAndShrinksOffsetsCleanly() {
        val mdatPayload = "RETAG_AUDIO_0000RETAG_AUDIO_1111".toByteArray(Charsets.US_ASCII)
        val original = buildMinimalMp4(moovBeforeMdat = true, mdatPayload = mdatPayload, useCo64 = false)
        val bigArt = ByteArray(4096) { 0x5A }
        val firstTagged = Mp4AtomTagger.tagMp4(original, sampleTags.copy(coverArt = bigArt))
        val smallTagged = Mp4AtomTagger.tagMp4(firstTagged, sampleTags.copy(title = "Short", coverArt = null))

        assert(smallTagged.size < firstTagged.size)
        val finalOffsets = Mp4AtomTagger.readChunkOffsets(smallTagged)
        assertEquals("RETAG_AUDIO_0000", String(smallTagged, finalOffsets[0].toInt(), 16, Charsets.US_ASCII))
        assertEquals("RETAG_AUDIO_1111", String(smallTagged, finalOffsets[1].toInt(), 16, Charsets.US_ASCII))
        assertEquals("Short", Mp4AtomTagger.readTags(smallTagged)?.title)
    }

    private fun buildMinimalMp4(
        moovBeforeMdat: Boolean,
        mdatPayload: ByteArray,
        useCo64: Boolean,
    ): ByteArray {
        val ftyp = box("ftyp", "M4A \u0000\u0000\u0000\u0000M4A isom".toByteArray(Charsets.ISO_8859_1))
        val mdat = box("mdat", mdatPayload)
        // Compute mdat payload offset based on layout
        val dummyMoov = buildMoovWithOffsets(listOf(0L, 16L), useCo64)
        val mdatDataStart =
            if (moovBeforeMdat) {
                (ftyp.size + dummyMoov.size + 8).toLong()
            } else {
                (ftyp.size + 8).toLong()
            }
        val moov = buildMoovWithOffsets(listOf(mdatDataStart, mdatDataStart + 16L), useCo64)

        val out = ByteArrayOutputStream()
        out.write(ftyp)
        if (moovBeforeMdat) {
            out.write(moov)
            out.write(mdat)
        } else {
            out.write(mdat)
            out.write(moov)
        }
        return out.toByteArray()
    }

    private fun buildMoovWithOffsets(
        offsets: List<Long>,
        useCo64: Boolean,
    ): ByteArray {
        val chunkBox =
            if (useCo64) {
                val body = ByteArrayOutputStream()
                body.write(ByteArray(4)) // version + flags
                writeIntBe(body, offsets.size)
                for (o in offsets) writeLongBe(body, o)
                box("co64", body.toByteArray())
            } else {
                val body = ByteArrayOutputStream()
                body.write(ByteArray(4)) // version + flags
                writeIntBe(body, offsets.size)
                for (o in offsets) writeIntBe(body, o.toInt())
                box("stco", body.toByteArray())
            }
        val stbl = box("stbl", chunkBox)
        val minf = box("minf", stbl)
        val mdia = box("mdia", minf)
        val trak = box("trak", mdia)
        val mvhd = box("mvhd", ByteArray(16))
        return box("moov", mvhd + trak)
    }

    private fun box(
        type: String,
        payload: ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream(8 + payload.size)
        writeIntBe(out, 8 + payload.size)
        out.write(type.toByteArray(Charsets.ISO_8859_1))
        out.write(payload)
        return out.toByteArray()
    }

    private fun writeIntBe(
        out: ByteArrayOutputStream,
        v: Int,
    ) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeLongBe(
        out: ByteArrayOutputStream,
        v: Long,
    ) {
        for (i in 7 downTo 0) out.write(((v ushr (i * 8)) and 0xFFL).toInt())
    }
}
