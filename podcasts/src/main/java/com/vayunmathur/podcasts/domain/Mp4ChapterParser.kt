package com.vayunmathur.podcasts.domain

/**
 * Pure, non-throwing ISO-BMFF / MP4 / M4B chapter parser.
 *
 * Reads embedded chapters without loading the whole audiobook into memory via [ByteSource]:
 * 1. Nero `chpl` box inside `moov -> udta -> chpl` (100-nanosecond timestamps + Pascal strings).
 * 2. QuickTime text chapter track (`moov -> trak` with `hdlr` type `text`/`sbtl`, `mdhd`
 *    timescale, `stts` durations, `stsz` sample sizes, `stco`/`co64` chunk offsets).
 */
object Mp4ChapterParser {
    /** Random-access byte source over a file or in-memory byte array. */
    fun interface ByteSource {
        /** Reads up to [length] bytes at [offset] into [dest] starting at index 0; returns bytes read. */
        fun readAt(
            offset: Long,
            dest: ByteArray,
            length: Int,
        ): Int
    }

    /** Convenience overload for in-memory [bytes] (used in unit tests). */
    fun parse(bytes: ByteArray): List<ChapterMark> =
        parse(bytes.size.toLong()) { offset, dest, length ->
            if (offset < 0L || offset >= bytes.size) {
                0
            } else {
                val n = minOf(length, (bytes.size - offset).toInt())
                System.arraycopy(bytes, offset.toInt(), dest, 0, n)
                n
            }
        }

    /** Parses embedded MP4/M4B chapters from [source] of [totalSize] bytes. Never throws. */
    fun parse(
        totalSize: Long,
        source: ByteSource,
    ): List<ChapterMark> {
        if (totalSize < MIN_BOX_HEADER) return emptyList()
        val moov = findBox(source, 0L, totalSize, "moov") ?: return emptyList()
        val nero = parseNeroChapters(source, moov)
        if (nero.isNotEmpty()) return ChaptersParser.normalizeChapters(nero)
        val qt = parseQuickTimeChapterTrack(source, moov, totalSize)
        return ChaptersParser.normalizeChapters(qt)
    }

    private data class Box(
        val type: String,
        val payloadStart: Long,
        val end: Long,
    ) {
        val payloadSize: Long get() = (end - payloadStart).coerceAtLeast(0L)
    }

    private fun parseNeroChapters(
        source: ByteSource,
        moov: Box,
    ): List<ChapterMark> {
        val udta = findBox(source, moov.payloadStart, moov.end, "udta") ?: return emptyList()
        val chpl = findBox(source, udta.payloadStart, udta.end, "chpl") ?: return emptyList()
        if (chpl.payloadSize !in 9L..MAX_META_BOX_BYTES) return emptyList()
        val data = readExact(source, chpl.payloadStart, chpl.payloadSize.toInt()) ?: return emptyList()
        val (count, startCursor) = readNeroHeader(data) ?: return emptyList()
        return readNeroEntries(data, count, startCursor)
    }

    private fun readNeroHeader(data: ByteArray): Pair<Int, Int>? {
        val version = data[0].toInt() and 0xFF
        val countOffset = if (version == 1) 8 else 4
        val startCursor = if (version == 1) countOffset + 1 else countOffset + 4
        if (data.size < startCursor) return null
        val count =
            if (version == 1) {
                data[countOffset].toInt() and 0xFF
            } else {
                readUInt32(data, countOffset).toInt().coerceAtMost(MAX_CHAPTERS)
            }
        return minOf(count, MAX_CHAPTERS) to startCursor
    }

    private fun readNeroEntries(
        data: ByteArray,
        count: Int,
        startCursor: Int,
    ): List<ChapterMark> {
        var cursor = startCursor
        val result = ArrayList<ChapterMark>(count)
        for (i in 0 until count) {
            if (cursor + 9 > data.size) break
            val start100Ns = readUInt64(data, cursor)
            val nameLen = data[cursor + 8].toInt() and 0xFF
            cursor += 9
            if (cursor + nameLen > data.size) break
            val title = String(data, cursor, nameLen, Charsets.UTF_8).trim()
            cursor += nameLen
            result +=
                ChapterMark(
                    title = title.ifEmpty { "Chapter ${i + 1}" },
                    startMs = (start100Ns / 10_000L).coerceAtLeast(0L),
                )
        }
        return result
    }

    private fun parseQuickTimeChapterTrack(
        source: ByteSource,
        moov: Box,
        totalSize: Long,
    ): List<ChapterMark> {
        for (trak in listBoxes(source, moov.payloadStart, moov.end, "trak")) {
            val chapters = extractSingleTrackChapters(source, trak, totalSize)
            if (chapters.isNotEmpty()) return chapters
        }
        return emptyList()
    }

    private fun extractSingleTrackChapters(
        source: ByteSource,
        trak: Box,
        totalSize: Long,
    ): List<ChapterMark> {
        val mdia = findBox(source, trak.payloadStart, trak.end, "mdia") ?: return emptyList()
        val hdlr = findBox(source, mdia.payloadStart, mdia.end, "hdlr") ?: return emptyList()
        val handlerType = readHandlerType(source, hdlr)
        val timescale =
            if (handlerType == "text" || handlerType == "sbtl") {
                readMdhdTimescale(source, mdia)
            } else {
                null
            } ?: return emptyList()
        val stbl =
            findBox(source, mdia.payloadStart, mdia.end, "minf")?.let { minf ->
                findBox(source, minf.payloadStart, minf.end, "stbl")
            } ?: return emptyList()
        return extractTextTrackChapters(source, stbl, timescale, totalSize)
    }

    private fun extractTextTrackChapters(
        source: ByteSource,
        stbl: Box,
        timescale: Long,
        totalSize: Long,
    ): List<ChapterMark> {
        val durations = readSttsDurations(source, stbl)
        val sizes = readStszSizes(source, stbl)
        val offsets = readChunkOffsets(source, stbl)
        val count = minOf(durations.size, sizes.size, offsets.size, MAX_CHAPTERS)
        if (count == 0 || timescale <= 0L) return emptyList()
        val chapters = ArrayList<ChapterMark>(count)
        var currentTicks = 0L
        for (i in 0 until count) {
            val sampleSize = sizes[i]
            val offset = offsets[i]
            val title =
                if (sampleSize in 2..MAX_CHAPTER_TEXT_BYTES && offset >= 0L && offset + sampleSize <= totalSize) {
                    readTextSample(source, offset, sampleSize)
                } else {
                    null
                }
            val startMs = (currentTicks * 1_000L) / timescale
            val durMs = (durations[i] * 1_000L) / timescale
            chapters +=
                ChapterMark(
                    title = title?.takeIf { it.isNotBlank() } ?: "Chapter ${i + 1}",
                    startMs = startMs,
                    endMs = startMs + durMs,
                )
            currentTicks += durations[i]
        }
        return chapters
    }

    private fun readTextSample(
        source: ByteSource,
        offset: Long,
        sampleSize: Int,
    ): String? {
        val raw = readExact(source, offset, sampleSize) ?: return null
        val textLen = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
        if (textLen <= 0 || 2 + textLen > raw.size) return null
        return String(raw, 2, textLen, Charsets.UTF_8).trim()
    }

    private fun readHandlerType(
        source: ByteSource,
        hdlr: Box,
    ): String? {
        if (hdlr.payloadSize < 12L) return null
        val buf = readExact(source, hdlr.payloadStart, 12) ?: return null
        return String(buf, 8, 4, Charsets.ISO_8859_1)
    }

    private fun readMdhdTimescale(
        source: ByteSource,
        mdia: Box,
    ): Long? {
        val mdhd = findBox(source, mdia.payloadStart, mdia.end, "mdhd") ?: return null
        if (mdhd.payloadSize < 24L) return null
        val buf = readExact(source, mdhd.payloadStart, 24) ?: return null
        val version = buf[0].toInt() and 0xFF
        val timescale = if (version == 1) readUInt32(buf, 20) else readUInt32(buf, 12)
        return timescale.takeIf { it > 0L }
    }

    private fun readSttsDurations(
        source: ByteSource,
        stbl: Box,
    ): List<Long> {
        val stts = findBox(source, stbl.payloadStart, stbl.end, "stts") ?: return emptyList()
        if (stts.payloadSize < 8L || stts.payloadSize > MAX_META_BOX_BYTES) return emptyList()
        val buf = readExact(source, stts.payloadStart, stts.payloadSize.toInt()) ?: return emptyList()
        val entryCount = readUInt32(buf, 4).toInt().coerceAtMost(MAX_CHAPTERS)
        val out = ArrayList<Long>()
        var cursor = 8
        for (i in 0 until entryCount) {
            if (cursor + 8 > buf.size || out.size >= MAX_CHAPTERS) break
            val sampleCount = readUInt32(buf, cursor).toInt().coerceAtMost(MAX_CHAPTERS - out.size)
            val delta = readUInt32(buf, cursor + 4)
            repeat(sampleCount) { out += delta }
            cursor += 8
        }
        return out
    }

    private fun readStszSizes(
        source: ByteSource,
        stbl: Box,
    ): List<Int> {
        val stsz = findBox(source, stbl.payloadStart, stbl.end, "stsz") ?: return emptyList()
        if (stsz.payloadSize < 12L || stsz.payloadSize > MAX_META_BOX_BYTES) return emptyList()
        val buf = readExact(source, stsz.payloadStart, stsz.payloadSize.toInt()) ?: return emptyList()
        val uniformSize = readUInt32(buf, 4).toInt()
        val sampleCount = readUInt32(buf, 8).toInt().coerceAtMost(MAX_CHAPTERS)
        if (uniformSize > 0) return List(sampleCount) { uniformSize }
        val out = ArrayList<Int>(sampleCount)
        var cursor = 12
        for (i in 0 until sampleCount) {
            if (cursor + 4 > buf.size) break
            out += readUInt32(buf, cursor).toInt()
            cursor += 4
        }
        return out
    }

    private fun readChunkOffsets(
        source: ByteSource,
        stbl: Box,
    ): List<Long> {
        findBox(source, stbl.payloadStart, stbl.end, "stco")?.let { stco ->
            return readStcoOffsets(source, stco, is64Bit = false)
        }
        findBox(source, stbl.payloadStart, stbl.end, "co64")?.let { co64 ->
            return readStcoOffsets(source, co64, is64Bit = true)
        }
        return emptyList()
    }

    private fun readStcoOffsets(
        source: ByteSource,
        box: Box,
        is64Bit: Boolean,
    ): List<Long> {
        if (box.payloadSize < 8L || box.payloadSize > MAX_META_BOX_BYTES) return emptyList()
        val buf = readExact(source, box.payloadStart, box.payloadSize.toInt()) ?: return emptyList()
        val count = readUInt32(buf, 4).toInt().coerceAtMost(MAX_CHAPTERS)
        val step = if (is64Bit) 8 else 4
        val out = ArrayList<Long>(count)
        var cursor = 8
        for (i in 0 until count) {
            if (cursor + step > buf.size) break
            out += if (is64Bit) readUInt64(buf, cursor) else readUInt32(buf, cursor)
            cursor += step
        }
        return out
    }

    private fun findBox(
        source: ByteSource,
        start: Long,
        end: Long,
        targetType: String,
    ): Box? = listBoxes(source, start, end, targetType).firstOrNull()

    private fun listBoxes(
        source: ByteSource,
        start: Long,
        end: Long,
        filterType: String,
    ): List<Box> {
        val matches = ArrayList<Box>()
        val header = ByteArray(16)
        var pos = start
        while (pos + MIN_BOX_HEADER <= end) {
            if (source.readAt(pos, header, 8) < 8) break
            var size = readUInt32(header, 0)
            val type = String(header, 4, 4, Charsets.ISO_8859_1)
            var headerLen = 8L
            if (size == 1L) {
                if (pos + 16L > end || source.readAt(pos + 8L, header, 8) < 8) break
                size = readUInt64(header, 0)
                headerLen = 16L
            } else if (size == 0L) {
                size = end - pos
            }
            if (size < headerLen) break
            val boxEnd = (pos + size).coerceAtMost(end)
            if (type == filterType) {
                matches += Box(type, pos + headerLen, boxEnd)
            }
            pos = boxEnd
        }
        return matches
    }

    private fun readExact(
        source: ByteSource,
        offset: Long,
        length: Int,
    ): ByteArray? {
        if (length <= 0) return null
        val buf = ByteArray(length)
        return if (source.readAt(offset, buf, length) == length) buf else null
    }

    private fun readUInt32(
        buf: ByteArray,
        offset: Int,
    ): Long =
        ((buf[offset].toLong() and 0xFF) shl 24) or
            ((buf[offset + 1].toLong() and 0xFF) shl 16) or
            ((buf[offset + 2].toLong() and 0xFF) shl 8) or
            (buf[offset + 3].toLong() and 0xFF)

    private fun readUInt64(
        buf: ByteArray,
        offset: Int,
    ): Long = (readUInt32(buf, offset) shl 32) or readUInt32(buf, offset + 4)

    private const val MIN_BOX_HEADER = 8L
    private const val MAX_META_BOX_BYTES = 2L * 1024L * 1024L
    private const val MAX_CHAPTERS = 1024
    private const val MAX_CHAPTER_TEXT_BYTES = 4096
}
