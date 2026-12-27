package com.vayunmathur.podcasts.domain

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChaptersAndMp4ParserTest {
    @Test
    fun parsesPodcast2JsonChaptersAndNormalizesOrder() {
        val json =
            """
            {
              "version": "1.2.0",
              "chapters": [
                { "startTime": 120.5, "title": "Main Topic", "url": "https://example.com/topic" },
                { "startTime": 0, "title": "Intro" }
              ]
            }
            """.trimIndent()
        val chapters = ChaptersParser.parseJsonChapters(json)
        assertEquals(2, chapters.size)
        assertEquals("Intro", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals(120_500L, chapters[0].endMs)
        assertEquals("Main Topic", chapters[1].title)
        assertEquals(120_500L, chapters[1].startMs)
        assertEquals("https://example.com/topic", chapters[1].url)
    }

    @Test
    fun parsesTimecodesAndSurvivesCorruptChapterJson() {
        assertEquals(3_723_500L, ChaptersParser.parseTimecodeMs("1:02:03.5"))
        assertEquals(95_000L, ChaptersParser.parseTimecodeMs("01:35"))
        assertEquals(42_000L, ChaptersParser.parseTimecodeMs("42"))
        assertNull(ChaptersParser.parseTimecodeMs("bad"))
        assertTrue(ChaptersParser.decodeChapters("{not-json").isEmpty())
        val encoded = ChaptersParser.encodeChapters(listOf(ChapterMark("Part 1", 0L, 60_000L)))
        assertEquals(listOf(ChapterMark("Part 1", 0L, 60_000L)), ChaptersParser.decodeChapters(encoded))
    }

    @Test
    fun parsesNeroChplAtomFromM4bContainer() {
        val chplPayload =
            ByteArrayOutputStream()
                .apply {
                    write(byteArrayOf(1, 0, 0, 0)) // version 1 + flags
                    write(byteArrayOf(0, 0, 0, 0)) // reserved
                    write(2) // chapter count
                    // Chapter 1 at 0 ms: "Prologue"
                    write(ByteBuffer.allocate(8).putLong(0L).array())
                    val c1 = "Prologue".toByteArray(Charsets.UTF_8)
                    write(c1.size)
                    write(c1)
                    // Chapter 2 at 60_000 ms (600_000_000 in 100ns units): "Chapter One"
                    write(ByteBuffer.allocate(8).putLong(600_000_000L).array())
                    val c2 = "Chapter One".toByteArray(Charsets.UTF_8)
                    write(c2.size)
                    write(c2)
                }.toByteArray()

        val chpl = box("chpl", chplPayload)
        val udta = box("udta", chpl)
        val moov = box("moov", udta)
        val ftyp = box("ftyp", "M4B ".toByteArray(Charsets.ISO_8859_1))
        val fileBytes = ftyp + moov

        val parsed = Mp4ChapterParser.parse(fileBytes)
        assertEquals(2, parsed.size)
        assertEquals("Prologue", parsed[0].title)
        assertEquals(0L, parsed[0].startMs)
        assertEquals(60_000L, parsed[0].endMs)
        assertEquals("Chapter One", parsed[1].title)
        assertEquals(60_000L, parsed[1].startMs)
    }

    @Test
    fun parsesQuickTimeTextChapterTrack() {
        val sample1 = textSample("Opening")
        val sample2 = textSample("Conclusion")
        // Build mdat after ftyp (12 bytes) -> mdat header (8 bytes) -> samples start at offset 20
        val ftyp = box("ftyp", "M4B ".toByteArray(Charsets.ISO_8859_1))
        val mdat = box("mdat", sample1 + sample2)
        val sample1Offset = ftyp.size + 8
        val sample2Offset = sample1Offset + sample1.size

        val hdlrPayload = ByteArray(12).also { "text".toByteArray(Charsets.ISO_8859_1).copyInto(it, 8) }
        val mdhdPayload = ByteBuffer.allocate(24).putInt(12, 1000).array()
        val sttsPayload =
            ByteBuffer
                .allocate(8 + 16)
                .putInt(4, 2)
                .putInt(8, 1)
                .putInt(12, 30_000)
                .putInt(16, 1)
                .putInt(20, 45_000)
                .array()
        val stszPayload =
            ByteBuffer
                .allocate(12 + 8)
                .putInt(4, 0)
                .putInt(8, 2)
                .putInt(12, sample1.size)
                .putInt(16, sample2.size)
                .array()
        val stcoPayload =
            ByteBuffer
                .allocate(8 + 8)
                .putInt(4, 2)
                .putInt(8, sample1Offset)
                .putInt(12, sample2Offset)
                .array()

        val stbl = box("stbl", box("stts", sttsPayload) + box("stsz", stszPayload) + box("stco", stcoPayload))
        val minf = box("minf", stbl)
        val mdia = box("mdia", box("mdhd", mdhdPayload) + box("hdlr", hdlrPayload) + minf)
        val moov = box("moov", box("trak", mdia))

        val parsed = Mp4ChapterParser.parse(ftyp + mdat + moov)
        assertEquals(2, parsed.size)
        assertEquals("Opening", parsed[0].title)
        assertEquals(0L, parsed[0].startMs)
        assertEquals(30_000L, parsed[0].endMs)
        assertEquals("Conclusion", parsed[1].title)
        assertEquals(30_000L, parsed[1].startMs)
        assertEquals(75_000L, parsed[1].endMs)
    }

    private fun box(
        type: String,
        payload: ByteArray,
    ): ByteArray {
        val out = ByteBuffer.allocate(8 + payload.size)
        out.putInt(8 + payload.size)
        out.put(type.toByteArray(Charsets.ISO_8859_1))
        out.put(payload)
        return out.array()
    }

    private fun textSample(text: String): ByteArray {
        val utf8 = text.toByteArray(Charsets.UTF_8)
        return ByteBuffer
            .allocate(2 + utf8.size)
            .putShort(utf8.size.toShort())
            .put(utf8)
            .array()
    }
}
