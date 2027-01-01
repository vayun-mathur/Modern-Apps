package com.vayunmathur.musichoarder.domain

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin lossless ISO-BMFF MP4 / M4A `ilst` metadata box writer & reader.
 *
 * Rewrites `moov -> udta -> meta -> ilst` without touching audio samples (zero re-encoding),
 * and accurately shifts every `stco` (32-bit) and `co64` (64-bit) chunk offset pointing past
 * `moov` whenever `moov` precedes `mdat` (fast-start / DASH M4A files).
 */
object Mp4AtomTagger {
    private const val BOX_HEADER_SIZE = 8
    private const val LARGE_BOX_HEADER_SIZE = 16
    private const val TYPE_UTF8 = 1
    private const val TYPE_BINARY = 0
    private const val TYPE_JPEG = 13
    private const val TYPE_PNG = 14
    private const val UINT32_MAX = 0xFFFFFFFFL

    private val CONTAINER_BOXES = setOf("moov", "trak", "mdia", "minf", "stbl", "edts", "dinf")
    private val TAG_TITLE = byteArrayOf(0xA9.toByte(), 'n'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte())
    private val TAG_ARTIST = byteArrayOf(0xA9.toByte(), 'A'.code.toByte(), 'R'.code.toByte(), 'T'.code.toByte())
    private val TAG_ALBUM_ARTIST = "aART".toByteArray(Charsets.ISO_8859_1)
    private val TAG_ALBUM = byteArrayOf(0xA9.toByte(), 'a'.code.toByte(), 'l'.code.toByte(), 'b'.code.toByte())
    private val TAG_TRACK = "trkn".toByteArray(Charsets.ISO_8859_1)
    private val TAG_DISC = "disk".toByteArray(Charsets.ISO_8859_1)
    private val TAG_YEAR = byteArrayOf(0xA9.toByte(), 'd'.code.toByte(), 'a'.code.toByte(), 'y'.code.toByte())
    private val TAG_GENRE = byteArrayOf(0xA9.toByte(), 'g'.code.toByte(), 'e'.code.toByte(), 'n'.code.toByte())
    private val TAG_LYRICS = byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte())
    private val TAG_COMMENT = byteArrayOf(0xA9.toByte(), 'c'.code.toByte(), 'm'.code.toByte(), 't'.code.toByte())
    private val TAG_COVER = "covr".toByteArray(Charsets.ISO_8859_1)
    private val KEY_TITLE = String(TAG_TITLE, Charsets.ISO_8859_1)
    private val KEY_ARTIST = String(TAG_ARTIST, Charsets.ISO_8859_1)
    private val KEY_ALBUM_ARTIST = String(TAG_ALBUM_ARTIST, Charsets.ISO_8859_1)
    private val KEY_ALBUM = String(TAG_ALBUM, Charsets.ISO_8859_1)
    private val KEY_YEAR = String(TAG_YEAR, Charsets.ISO_8859_1)
    private val KEY_GENRE = String(TAG_GENRE, Charsets.ISO_8859_1)
    private val KEY_LYRICS = String(TAG_LYRICS, Charsets.ISO_8859_1)
    private val KEY_COMMENT = String(TAG_COMMENT, Charsets.ISO_8859_1)

    private data class Mp4Box(
        val type: String,
        val start: Int,
        val headerSize: Int,
        val size: Int,
    ) {
        val payloadStart: Int get() = start + headerSize
        val end: Int get() = start + size
    }

    /**
     * Embeds [tags] into [mp4Bytes] losslessly, replacing any existing `moov/udta` box and
     * shifting `stco`/`co64` chunk offsets when `moov` size changes before `mdat`.
     */
    fun tagMp4(
        mp4Bytes: ByteArray,
        tags: AudioTags,
    ): ByteArray {
        val topBoxes = parseChildBoxes(mp4Bytes, 0, mp4Bytes.size)
        val moov =
            topBoxes.firstOrNull { it.type == "moov" }
                ?: throw IllegalArgumentException("MP4 stream has no moov box")

        val udtaBox = buildUdtaBox(tags)
        val rebuiltMoov = rebuildMoov(mp4Bytes, moov, udtaBox)
        val delta = rebuiltMoov.size.toLong() - moov.size.toLong()
        if (delta != 0L) {
            shiftChunkOffsets(rebuiltMoov, 0, rebuiltMoov.size, moov.end.toLong(), delta)
        }

        val out = ByteArrayOutputStream(mp4Bytes.size + delta.toInt().coerceAtLeast(0))
        out.write(mp4Bytes, 0, moov.start)
        out.write(rebuiltMoov)
        if (moov.end < mp4Bytes.size) {
            out.write(mp4Bytes, moov.end, mp4Bytes.size - moov.end)
        }
        return out.toByteArray()
    }

    /** Reads embedded iTunes `ilst` tags back from [mp4Bytes], or returns null if absent. */
    fun readTags(mp4Bytes: ByteArray): AudioTags? {
        val top = parseChildBoxes(mp4Bytes, 0, mp4Bytes.size)
        val moov = top.firstOrNull { it.type == "moov" } ?: return null
        val udta =
            parseChildBoxes(mp4Bytes, moov.payloadStart, moov.end).firstOrNull { it.type == "udta" }
                ?: return null
        val meta =
            parseChildBoxes(mp4Bytes, udta.payloadStart, udta.end).firstOrNull { it.type == "meta" }
                ?: return null
        val metaChildrenStart = meta.payloadStart + 4 // FullBox version+flags
        if (metaChildrenStart > meta.end) return null
        val ilst =
            parseChildBoxes(mp4Bytes, metaChildrenStart, meta.end).firstOrNull { it.type == "ilst" }
                ?: return null
        return parseIlstAtoms(mp4Bytes, ilst.payloadStart, ilst.end)
    }

    /** Reads every `stco` / `co64` chunk offset stored inside [mp4Bytes] (used for verification). */
    fun readChunkOffsets(mp4Bytes: ByteArray): List<Long> {
        val offsets = mutableListOf<Long>()
        collectChunkOffsets(mp4Bytes, 0, mp4Bytes.size, offsets)
        return offsets
    }

    private fun rebuildMoov(
        src: ByteArray,
        moov: Mp4Box,
        udtaBox: ByteArray,
    ): ByteArray {
        val children = parseChildBoxes(src, moov.payloadStart, moov.end)
        val body = ByteArrayOutputStream(moov.size + udtaBox.size)
        for (child in children) {
            if (child.type != "udta") {
                body.write(src, child.start, child.size)
            }
        }
        body.write(udtaBox)
        return wrapBox("moov".toByteArray(Charsets.ISO_8859_1), body.toByteArray())
    }

    private fun buildUdtaBox(tags: AudioTags): ByteArray {
        val ilstContent = ByteArrayOutputStream()
        writeUtf8Atom(ilstContent, TAG_TITLE, tags.title)
        writeUtf8Atom(ilstContent, TAG_ARTIST, tags.artist)
        writeUtf8Atom(ilstContent, TAG_ALBUM_ARTIST, tags.albumArtist)
        writeUtf8Atom(ilstContent, TAG_ALBUM, tags.album)
        if (tags.trackNumber > 0 || tags.trackTotal > 0) {
            val buf = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            buf.putShort(0)
            buf.putShort(tags.trackNumber.coerceIn(0, 0xFFFF).toShort())
            buf.putShort(tags.trackTotal.coerceIn(0, 0xFFFF).toShort())
            buf.putShort(0)
            writeDataAtom(ilstContent, TAG_TRACK, TYPE_BINARY, buf.array())
        }
        if (tags.discNumber > 0 || tags.discTotal > 0) {
            val buf = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
            buf.putShort(0)
            buf.putShort(tags.discNumber.coerceIn(0, 0xFFFF).toShort())
            buf.putShort(tags.discTotal.coerceIn(0, 0xFFFF).toShort())
            writeDataAtom(ilstContent, TAG_DISC, TYPE_BINARY, buf.array())
        }
        writeUtf8Atom(ilstContent, TAG_YEAR, tags.year)
        writeUtf8Atom(ilstContent, TAG_GENRE, tags.genre)
        writeUtf8Atom(ilstContent, TAG_LYRICS, tags.lyrics)
        writeUtf8Atom(ilstContent, TAG_COMMENT, tags.comment)
        tags.coverArt?.takeIf { it.isNotEmpty() }?.let { art ->
            val type = if (isPng(art, tags.coverMimeType)) TYPE_PNG else TYPE_JPEG
            writeDataAtom(ilstContent, TAG_COVER, type, art)
        }

        val ilstBox = wrapBox("ilst".toByteArray(Charsets.ISO_8859_1), ilstContent.toByteArray())
        val hdlrBox = buildMdirHdlrBox()
        val metaPayload = ByteArrayOutputStream(4 + hdlrBox.size + ilstBox.size)
        metaPayload.write(ByteArray(4)) // version + flags = 0
        metaPayload.write(hdlrBox)
        metaPayload.write(ilstBox)
        val metaBox = wrapBox("meta".toByteArray(Charsets.ISO_8859_1), metaPayload.toByteArray())
        return wrapBox("udta".toByteArray(Charsets.ISO_8859_1), metaBox)
    }

    private fun buildMdirHdlrBox(): ByteArray {
        val payload = ByteArrayOutputStream(25)
        payload.write(ByteArray(4)) // version + flags
        payload.write(ByteArray(4)) // pre_defined
        payload.write("mdir".toByteArray(Charsets.ISO_8859_1))
        payload.write("appl".toByteArray(Charsets.ISO_8859_1))
        payload.write(ByteArray(12)) // reserved
        payload.write(0) // empty null-terminated name
        return wrapBox("hdlr".toByteArray(Charsets.ISO_8859_1), payload.toByteArray())
    }

    private fun writeUtf8Atom(
        out: ByteArrayOutputStream,
        tagType: ByteArray,
        value: String,
    ) {
        if (value.isBlank()) return
        writeDataAtom(out, tagType, TYPE_UTF8, value.toByteArray(Charsets.UTF_8))
    }

    private fun writeDataAtom(
        out: ByteArrayOutputStream,
        tagType: ByteArray,
        dataType: Int,
        payload: ByteArray,
    ) {
        val dataBody = ByteArrayOutputStream(8 + payload.size)
        writeIntBe(dataBody, dataType)
        writeIntBe(dataBody, 0) // locale
        dataBody.write(payload)
        val dataBox = wrapBox("data".toByteArray(Charsets.ISO_8859_1), dataBody.toByteArray())
        out.write(wrapBox(tagType, dataBox))
    }

    private fun wrapBox(
        type4: ByteArray,
        payload: ByteArray,
    ): ByteArray {
        val total = BOX_HEADER_SIZE + payload.size
        val out = ByteArray(total)
        putIntBe(out, 0, total)
        System.arraycopy(type4, 0, out, 4, 4)
        System.arraycopy(payload, 0, out, BOX_HEADER_SIZE, payload.size)
        return out
    }

    private fun shiftChunkOffsets(
        data: ByteArray,
        start: Int,
        end: Int,
        threshold: Long,
        delta: Long,
    ) {
        val boxes = parseChildBoxes(data, start, end)
        for (box in boxes) {
            when (box.type) {
                "stco" -> shiftStcoBox(data, box, threshold, delta)
                "co64" -> shiftCo64Box(data, box, threshold, delta)
                in CONTAINER_BOXES -> shiftChunkOffsets(data, box.payloadStart, box.end, threshold, delta)
            }
        }
    }

    private fun shiftStcoBox(
        data: ByteArray,
        box: Mp4Box,
        threshold: Long,
        delta: Long,
    ) {
        val countOffset = box.payloadStart + 4
        if (countOffset + 4 > box.end) return
        val count = readIntBe(data, countOffset)
        var pos = countOffset + 4
        for (i in 0 until count) {
            if (pos + 4 > box.end) break
            val current = readIntBe(data, pos).toLong() and UINT32_MAX
            if (current >= threshold) {
                val updated = current + delta
                require(updated in 0L..UINT32_MAX) { "stco offset overflow: $updated" }
                putIntBe(data, pos, updated.toInt())
            }
            pos += 4
        }
    }

    private fun shiftCo64Box(
        data: ByteArray,
        box: Mp4Box,
        threshold: Long,
        delta: Long,
    ) {
        val countOffset = box.payloadStart + 4
        if (countOffset + 4 > box.end) return
        val count = readIntBe(data, countOffset)
        var pos = countOffset + 4
        for (i in 0 until count) {
            if (pos + 8 > box.end) break
            val current = readLongBe(data, pos)
            if (current >= threshold) {
                putLongBe(data, pos, current + delta)
            }
            pos += 8
        }
    }

    private fun collectChunkOffsets(
        data: ByteArray,
        start: Int,
        end: Int,
        out: MutableList<Long>,
    ) {
        for (box in parseChildBoxes(data, start, end)) {
            when (box.type) {
                "stco" -> {
                    val countPos = box.payloadStart + 4
                    if (countPos + 4 <= box.end) {
                        val count = readIntBe(data, countPos)
                        var pos = countPos + 4
                        repeat(count) {
                            if (pos + 4 <= box.end) {
                                out.add(readIntBe(data, pos).toLong() and UINT32_MAX)
                                pos += 4
                            }
                        }
                    }
                }
                "co64" -> {
                    val countPos = box.payloadStart + 4
                    if (countPos + 4 <= box.end) {
                        val count = readIntBe(data, countPos)
                        var pos = countPos + 4
                        repeat(count) {
                            if (pos + 8 <= box.end) {
                                out.add(readLongBe(data, pos))
                                pos += 8
                            }
                        }
                    }
                }
                in CONTAINER_BOXES -> collectChunkOffsets(data, box.payloadStart, box.end, out)
            }
        }
    }

    private class MutableTagBuilder {
        var title = ""
        var artist = ""
        var albumArtist = ""
        var album = ""
        var trackNum = 0
        var trackTotal = 0
        var discNum = 0
        var discTotal = 0
        var year = ""
        var genre = ""
        var lyrics = ""
        var comment = ""
        var coverArt: ByteArray? = null
        var coverMime = "image/jpeg"

        fun build(): AudioTags =
            AudioTags(
                title = title,
                artist = artist,
                albumArtist = albumArtist,
                album = album,
                trackNumber = trackNum,
                trackTotal = trackTotal,
                discNumber = discNum,
                discTotal = discTotal,
                year = year,
                genre = genre,
                lyrics = lyrics,
                comment = comment,
                coverArt = coverArt,
                coverMimeType = coverMime,
            )
    }

    private fun parseIlstAtoms(
        data: ByteArray,
        start: Int,
        end: Int,
    ): AudioTags {
        val builder = MutableTagBuilder()
        for (atom in parseChildBoxes(data, start, end)) {
            val dataBox =
                parseChildBoxes(data, atom.payloadStart, atom.end).firstOrNull { it.type == "data" }
                    ?: continue
            val valueStart = dataBox.payloadStart + 8
            if (valueStart > dataBox.end) continue
            val dataType = readIntBe(data, dataBox.payloadStart)
            val raw = data.copyOfRange(valueStart, dataBox.end)
            val typeBytes = data.copyOfRange(atom.start + 4, atom.start + 8)
            applyIlstAtom(builder, typeBytes, dataType, raw)
        }
        return builder.build()
    }

    private fun applyIlstAtom(
        builder: MutableTagBuilder,
        typeBytes: ByteArray,
        dataType: Int,
        raw: ByteArray,
    ) {
        if (applyTextAtom(builder, typeBytes, raw)) return
        when {
            typeBytes.contentEquals(TAG_TRACK) && raw.size >= 6 -> {
                builder.trackNum = readUShortBe(raw, 2)
                builder.trackTotal = readUShortBe(raw, 4)
            }
            typeBytes.contentEquals(TAG_DISC) && raw.size >= 6 -> {
                builder.discNum = readUShortBe(raw, 2)
                builder.discTotal = readUShortBe(raw, 4)
            }
            typeBytes.contentEquals(TAG_COVER) -> {
                builder.coverArt = raw
                builder.coverMime = if (dataType == TYPE_PNG) "image/png" else "image/jpeg"
            }
        }
    }

    private fun applyTextAtom(
        builder: MutableTagBuilder,
        typeBytes: ByteArray,
        raw: ByteArray,
    ): Boolean {
        val text = raw.toString(Charsets.UTF_8)
        when (String(typeBytes, Charsets.ISO_8859_1)) {
            KEY_TITLE -> builder.title = text
            KEY_ARTIST -> builder.artist = text
            KEY_ALBUM_ARTIST -> builder.albumArtist = text
            KEY_ALBUM -> builder.album = text
            KEY_YEAR -> builder.year = text
            KEY_GENRE -> builder.genre = text
            KEY_LYRICS -> builder.lyrics = text
            KEY_COMMENT -> builder.comment = text
            else -> return false
        }
        return true
    }

    private fun parseChildBoxes(
        data: ByteArray,
        start: Int,
        end: Int,
    ): List<Mp4Box> {
        val boxes = mutableListOf<Mp4Box>()
        var pos = start
        while (pos + BOX_HEADER_SIZE <= end) {
            val size32 = readIntBe(data, pos).toLong() and UINT32_MAX
            val type = String(data, pos + 4, 4, Charsets.ISO_8859_1)
            val headerSize: Int
            val totalSize: Long
            when (size32) {
                0L -> {
                    headerSize = BOX_HEADER_SIZE
                    totalSize = (end - pos).toLong()
                }
                1L -> {
                    if (pos + LARGE_BOX_HEADER_SIZE > end) break
                    headerSize = LARGE_BOX_HEADER_SIZE
                    totalSize = readLongBe(data, pos + 8)
                }
                else -> {
                    headerSize = BOX_HEADER_SIZE
                    totalSize = size32
                }
            }
            if (totalSize < headerSize || pos + totalSize > end) break
            boxes.add(Mp4Box(type = type, start = pos, headerSize = headerSize, size = totalSize.toInt()))
            pos += totalSize.toInt()
        }
        return boxes
    }

    private fun isPng(
        bytes: ByteArray,
        mime: String,
    ): Boolean {
        val hasPngHeader =
            bytes.size >= 4 &&
                bytes[0] == 0x89.toByte() &&
                bytes[1] == 0x50.toByte() &&
                bytes[2] == 0x4E.toByte() &&
                bytes[3] == 0x47.toByte()
        return mime.contains("png", ignoreCase = true) || hasPngHeader
    }

    private fun writeIntBe(
        out: ByteArrayOutputStream,
        value: Int,
    ) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun readIntBe(
        data: ByteArray,
        offset: Int,
    ): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)

    private fun readUShortBe(
        data: ByteArray,
        offset: Int,
    ): Int = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    private fun putIntBe(
        data: ByteArray,
        offset: Int,
        value: Int,
    ) {
        data[offset] = ((value ushr 24) and 0xFF).toByte()
        data[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        data[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 3] = (value and 0xFF).toByte()
    }

    private fun readLongBe(
        data: ByteArray,
        offset: Int,
    ): Long {
        var v = 0L
        for (i in 0 until 8) {
            v = (v shl 8) or (data[offset + i].toLong() and 0xFFL)
        }
        return v
    }

    private fun putLongBe(
        data: ByteArray,
        offset: Int,
        value: Long,
    ) {
        for (i in 0 until 8) {
            data[offset + i] = ((value ushr ((7 - i) * 8)) and 0xFFL).toByte()
        }
    }
}
