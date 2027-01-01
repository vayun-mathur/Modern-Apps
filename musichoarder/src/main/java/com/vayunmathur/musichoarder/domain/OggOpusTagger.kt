package com.vayunmathur.musichoarder.domain

import java.io.ByteArrayOutputStream
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Pure-Kotlin RFC 7845 Ogg Opus muxer, WebM->Ogg Opus remuxer, `OpusTags` VorbisComment
 * (including `METADATA_BLOCK_PICTURE` cover art) writer/reader, and RFC 3533 Ogg CRC-32 engine.
 */
object OggOpusTagger {
    private const val OGG_HEADER_MIN = 27
    private const val MAX_SEGMENTS_PER_PAGE = 255
    private const val MAX_SEGMENT_VALUE = 255
    private const val FLAG_CONTINUATION = 0x01
    private const val FLAG_BOS = 0x02
    private const val FLAG_EOS = 0x04
    private const val DEFAULT_SERIAL = 0x4D414F50 // "MAOP"
    private const val VENDOR_STRING = "MA MusicHoarder"
    private const val PACKETS_PER_AUDIO_PAGE = 50
    private const val FLAC_PICTURE_FRONT_COVER = 3

    private val CRC_TABLE: IntArray =
        IntArray(256) { i ->
            var r = i shl 24
            repeat(8) {
                r = if ((r and 0x80000000.toInt()) != 0) (r shl 1) xor 0x04C11DB7 else (r shl 1)
            }
            r
        }

    /** Returns true if [data] starts with the `"OggS"` capture pattern. */
    fun isOgg(data: ByteArray): Boolean =
        data.size >= 4 &&
            data[0] == 'O'.code.toByte() &&
            data[1] == 'g'.code.toByte() &&
            data[2] == 'g'.code.toByte() &&
            data[3] == 'S'.code.toByte()

    /** Remuxes a WebM Opus stream (`itag 251`) losslessly into a tagged RFC 7845 `.opus` file. */
    fun remuxWebmToOggOpus(
        webmBytes: ByteArray,
        tags: AudioTags,
        serialNumber: Int = DEFAULT_SERIAL,
    ): ByteArray {
        val demuxed = WebmOpusDemuxer.demux(webmBytes)
        return muxOpusPackets(demuxed.opusHead, demuxed.packets, tags, serialNumber)
    }

    /** Muxes an `OpusHead` + raw Opus audio packets + [tags] into a valid Ogg Opus byte array. */
    fun muxOpusPackets(
        opusHead: ByteArray,
        packets: List<ByteArray>,
        tags: AudioTags,
        serialNumber: Int = DEFAULT_SERIAL,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        var seq = 0
        // Page 0: BOS with OpusHead
        writePacketPages(out, opusHead, serialNumber, seq, granuleEnd = 0L, isBos = true, isEos = false)
        seq++

        // Page 1+: OpusTags (may span multiple pages when embedding hi-res cover art)
        val tagsPacket = buildOpusTagsPacket(tags)
        seq +=
            writePacketPages(
                out = out,
                packet = tagsPacket,
                serialNumber = serialNumber,
                startSeq = seq,
                granuleEnd = 0L,
                isBos = false,
                isEos = packets.isEmpty(),
            )

        // Audio pages
        var granule = 0L
        var idx = 0
        while (idx < packets.size) {
            val batchEnd = minOf(idx + PACKETS_PER_AUDIO_PAGE, packets.size)
            val batch = packets.subList(idx, batchEnd)
            for (p in batch) {
                granule += WebmOpusDemuxer.opusPacketSamples48k(p).toLong()
            }
            val isLast = batchEnd == packets.size
            seq += writeMultiPacketPage(out, batch, serialNumber, seq, granule, isEos = isLast)
            idx = batchEnd
        }
        return out.toByteArray()
    }

    /** Replaces the `OpusTags` comment header inside an existing Ogg Opus file losslessly. */
    fun retagOggOpus(
        oggBytes: ByteArray,
        tags: AudioTags,
        serialNumber: Int = DEFAULT_SERIAL,
    ): ByteArray {
        val parsed = extractOggPackets(oggBytes)
        require(parsed.isNotEmpty()) { "No Ogg packets found" }
        val opusHead = parsed[0]
        val audioPackets = if (parsed.size > 2) parsed.subList(2, parsed.size) else emptyList()
        return muxOpusPackets(opusHead, audioPackets, tags, serialNumber)
    }

    /** Builds a raw RFC 7845 `OpusTags` VorbisComment packet (with base64 `METADATA_BLOCK_PICTURE`). */
    @OptIn(ExperimentalEncodingApi::class)
    fun buildOpusTagsPacket(tags: AudioTags): ByteArray {
        val comments = collectVorbisComments(tags)
        val out = ByteArrayOutputStream()
        out.write("OpusTags".toByteArray(Charsets.US_ASCII))
        val vendorBytes = VENDOR_STRING.toByteArray(Charsets.UTF_8)
        writeIntLe(out, vendorBytes.size)
        out.write(vendorBytes)
        writeIntLe(out, comments.size)
        for (comment in comments) {
            val bytes = comment.toByteArray(Charsets.UTF_8)
            writeIntLe(out, bytes.size)
            out.write(bytes)
        }
        return out.toByteArray()
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun collectVorbisComments(tags: AudioTags): List<String> =
        buildList {
            val textEntries =
                listOf(
                    "TITLE" to tags.title,
                    "ARTIST" to tags.artist,
                    "ALBUMARTIST" to tags.albumArtist,
                    "ALBUM" to tags.album,
                    "DATE" to tags.year,
                    "GENRE" to tags.genre,
                    "LYRICS" to tags.lyrics,
                    "COMMENT" to tags.comment,
                )
            for ((k, v) in textEntries) {
                if (v.isNotBlank()) add("$k=$v")
            }
            val numEntries =
                listOf(
                    "TRACKNUMBER" to tags.trackNumber,
                    "TRACKTOTAL" to tags.trackTotal,
                    "DISCNUMBER" to tags.discNumber,
                    "DISCTOTAL" to tags.discTotal,
                )
            for ((k, v) in numEntries) {
                if (v > 0) add("$k=$v")
            }
            tags.coverArt?.takeIf { it.isNotEmpty() }?.let { art ->
                val block = buildFlacPictureBlock(art, tags.coverMimeType)
                add("METADATA_BLOCK_PICTURE=${Base64.encode(block)}")
            }
        }

    /** Verifies `"OggS"` magic and RFC 3533 CRC-32 checksum on every page in [oggBytes]. */
    fun verifyAllPageCrcs(oggBytes: ByteArray): Boolean {
        var offset = 0
        var pageCount = 0
        while (offset + OGG_HEADER_MIN <= oggBytes.size) {
            if (!matchesOggCapture(oggBytes, offset)) return false
            val segCount = oggBytes[offset + 26].toInt() and 0xFF
            val tableStart = offset + OGG_HEADER_MIN
            if (tableStart + segCount > oggBytes.size) return false
            var bodyLen = 0
            for (i in 0 until segCount) bodyLen += oggBytes[tableStart + i].toInt() and 0xFF
            val pageLen = OGG_HEADER_MIN + segCount + bodyLen
            if (offset + pageLen > oggBytes.size) return false
            val storedCrc = readIntLe(oggBytes, offset + 22)
            val copy = oggBytes.copyOfRange(offset, offset + pageLen)
            copy[22] = 0
            copy[23] = 0
            copy[24] = 0
            copy[25] = 0
            if (computeOggCrc(copy) != storedCrc) return false
            offset += pageLen
            pageCount++
        }
        return pageCount > 0 && offset == oggBytes.size
    }

    /** Parses `OpusTags` VorbisComments back out of an Ogg Opus byte array. */
    @OptIn(ExperimentalEncodingApi::class)
    fun readOggOpusTags(oggBytes: ByteArray): AudioTags? {
        val packets = extractOggPackets(oggBytes)
        if (packets.size < 2) return null
        val map = parseVorbisCommentMap(packets[1]) ?: return null
        val picture =
            map["METADATA_BLOCK_PICTURE"]?.let { b64 ->
                runCatching { parseFlacPictureBlock(Base64.decode(b64)) }.getOrNull()
            }
        return AudioTags(
            title = map["TITLE"].orEmpty(),
            artist = map["ARTIST"].orEmpty(),
            albumArtist = map["ALBUMARTIST"].orEmpty(),
            album = map["ALBUM"].orEmpty(),
            trackNumber = map["TRACKNUMBER"]?.toIntOrNull() ?: 0,
            trackTotal = map["TRACKTOTAL"]?.toIntOrNull() ?: 0,
            discNumber = map["DISCNUMBER"]?.toIntOrNull() ?: 0,
            discTotal = map["DISCTOTAL"]?.toIntOrNull() ?: 0,
            year = map["DATE"].orEmpty(),
            genre = map["GENRE"].orEmpty(),
            lyrics = map["LYRICS"].orEmpty(),
            comment = map["COMMENT"].orEmpty(),
            coverArt = picture?.first,
            coverMimeType = picture?.second ?: "image/jpeg",
        )
    }

    private fun parseVorbisCommentMap(tagsPacket: ByteArray): Map<String, String>? {
        if (tagsPacket.size < 16 || String(tagsPacket, 0, 8, Charsets.US_ASCII) != "OpusTags") return null
        var pos = 8
        val vendorLen = readIntLe(tagsPacket, pos)
        pos += 4 + vendorLen
        if (pos + 4 > tagsPacket.size) return null
        val count = readIntLe(tagsPacket, pos)
        pos += 4
        val map = LinkedHashMap<String, String>()
        repeat(count) {
            if (pos + 4 <= tagsPacket.size) {
                val len = readIntLe(tagsPacket, pos)
                pos += 4
                if (len in 0..(tagsPacket.size - pos)) {
                    val entry = String(tagsPacket, pos, len, Charsets.UTF_8)
                    pos += len
                    val eq = entry.indexOf('=')
                    if (eq > 0) map[entry.substring(0, eq).uppercase()] = entry.substring(eq + 1)
                }
            }
        }
        return map
    }

    /** Computes standard Ogg CRC-32 (`0x04C11DB7`, MSB-first, zero init, zero final XOR). */
    fun computeOggCrc(pageBytes: ByteArray): Int {
        var crc = 0
        for (b in pageBytes) {
            val idx = ((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF
            crc = (crc shl 8) xor CRC_TABLE[idx]
        }
        return crc
    }

    private fun buildFlacPictureBlock(
        imageBytes: ByteArray,
        mimeType: String,
    ): ByteArray {
        val mime = mimeType.ifBlank { "image/jpeg" }.toByteArray(Charsets.US_ASCII)
        val out = ByteArrayOutputStream(32 + mime.size + imageBytes.size)
        writeIntBe(out, FLAC_PICTURE_FRONT_COVER)
        writeIntBe(out, mime.size)
        out.write(mime)
        writeIntBe(out, 0) // description length
        writeIntBe(out, 0) // width
        writeIntBe(out, 0) // height
        writeIntBe(out, 0) // depth
        writeIntBe(out, 0) // indexed colors
        writeIntBe(out, imageBytes.size)
        out.write(imageBytes)
        return out.toByteArray()
    }

    private fun parseFlacPictureBlock(block: ByteArray): Pair<ByteArray, String>? {
        if (block.size < 32) return null
        val mimeLen = readIntBe(block, 4)
        var pos = 8
        if (mimeLen < 0 || pos + mimeLen > block.size) return null
        val mime = String(block, pos, mimeLen, Charsets.US_ASCII)
        pos += mimeLen
        if (pos + 4 > block.size) return null
        val descLen = readIntBe(block, pos)
        pos += 4 + descLen + 16 // skip description + w/h/d/c
        if (pos + 4 > block.size) return null
        val dataLen = readIntBe(block, pos)
        pos += 4
        if (dataLen < 0 || pos + dataLen > block.size) return null
        return block.copyOfRange(pos, pos + dataLen) to mime
    }

    private fun writePacketPages(
        out: ByteArrayOutputStream,
        packet: ByteArray,
        serialNumber: Int,
        startSeq: Int,
        granuleEnd: Long,
        isBos: Boolean,
        isEos: Boolean,
    ): Int {
        val segments = segmentLacingFor(packet.size)
        var segIdx = 0
        var byteOffset = 0
        var pagesWritten = 0
        while (segIdx < segments.size) {
            val endSeg = minOf(segIdx + MAX_SEGMENTS_PER_PAGE, segments.size)
            val pageSegs = segments.copyOfRange(segIdx, endSeg)
            var payloadLen = 0
            for (s in pageSegs) payloadLen += (s.toInt() and 0xFF)
            val isFirstPage = pagesWritten == 0
            val isLastPage = endSeg == segments.size
            var flags = 0
            if (!isFirstPage) flags = flags or FLAG_CONTINUATION
            if (isBos && isFirstPage) flags = flags or FLAG_BOS
            if (isEos && isLastPage) flags = flags or FLAG_EOS
            val granule = if (isLastPage) granuleEnd else -1L
            val page =
                buildOggPage(
                    flags = flags,
                    granulePosition = granule,
                    serialNumber = serialNumber,
                    sequenceNumber = startSeq + pagesWritten,
                    segments = pageSegs,
                    payload = packet,
                    payloadOffset = byteOffset,
                    payloadLength = payloadLen,
                )
            out.write(page)
            byteOffset += payloadLen
            segIdx = endSeg
            pagesWritten++
        }
        return pagesWritten
    }

    private fun writeMultiPacketPage(
        out: ByteArrayOutputStream,
        packets: List<ByteArray>,
        serialNumber: Int,
        startSeq: Int,
        granuleEnd: Long,
        isEos: Boolean,
    ): Int {
        val segsOut = ByteArrayOutputStream()
        val payloadOut = ByteArrayOutputStream()
        for (p in packets) {
            segsOut.write(segmentLacingFor(p.size))
            payloadOut.write(p)
        }
        val allSegs = segsOut.toByteArray()
        val allPayload = payloadOut.toByteArray()
        if (allSegs.size <= MAX_SEGMENTS_PER_PAGE) {
            val flags = if (isEos) FLAG_EOS else 0
            out.write(
                buildOggPage(
                    flags = flags,
                    granulePosition = granuleEnd,
                    serialNumber = serialNumber,
                    sequenceNumber = startSeq,
                    segments = allSegs,
                    payload = allPayload,
                    payloadOffset = 0,
                    payloadLength = allPayload.size,
                ),
            )
            return 1
        }
        var pages = 0
        for (i in packets.indices) {
            pages +=
                writePacketPages(
                    out = out,
                    packet = packets[i],
                    serialNumber = serialNumber,
                    startSeq = startSeq + pages,
                    granuleEnd = granuleEnd,
                    isBos = false,
                    isEos = isEos && i == packets.lastIndex,
                )
        }
        return pages
    }

    private fun segmentLacingFor(packetSize: Int): ByteArray {
        val full = packetSize / MAX_SEGMENT_VALUE
        val rem = packetSize % MAX_SEGMENT_VALUE
        val out = ByteArray(full + 1)
        for (i in 0 until full) out[i] = MAX_SEGMENT_VALUE.toByte()
        out[full] = rem.toByte()
        return out
    }

    private fun buildOggPage(
        flags: Int,
        granulePosition: Long,
        serialNumber: Int,
        sequenceNumber: Int,
        segments: ByteArray,
        payload: ByteArray,
        payloadOffset: Int,
        payloadLength: Int,
    ): ByteArray {
        val total = OGG_HEADER_MIN + segments.size + payloadLength
        val page = ByteArray(total)
        page[0] = 'O'.code.toByte()
        page[1] = 'g'.code.toByte()
        page[2] = 'g'.code.toByte()
        page[3] = 'S'.code.toByte()
        page[4] = 0 // version
        page[5] = flags.toByte()
        putLongLe(page, 6, granulePosition)
        putIntLe(page, 14, serialNumber)
        putIntLe(page, 18, sequenceNumber)
        // CRC placeholder at 22..25 is already 0
        page[26] = segments.size.toByte()
        System.arraycopy(segments, 0, page, OGG_HEADER_MIN, segments.size)
        System.arraycopy(payload, payloadOffset, page, OGG_HEADER_MIN + segments.size, payloadLength)
        putIntLe(page, 22, computeOggCrc(page))
        return page
    }

    private fun extractOggPackets(oggBytes: ByteArray): List<ByteArray> {
        val packets = mutableListOf<ByteArray>()
        val current = ByteArrayOutputStream()
        var offset = 0
        while (offset + OGG_HEADER_MIN <= oggBytes.size) {
            if (!matchesOggCapture(oggBytes, offset)) break
            val segCount = oggBytes[offset + 26].toInt() and 0xFF
            val tableStart = offset + OGG_HEADER_MIN
            if (tableStart + segCount > oggBytes.size) break
            var cursor = tableStart + segCount
            for (i in 0 until segCount) {
                val seg = oggBytes[tableStart + i].toInt() and 0xFF
                if (cursor + seg > oggBytes.size) return packets
                if (seg > 0) {
                    current.write(oggBytes, cursor, seg)
                    cursor += seg
                }
                if (seg < MAX_SEGMENT_VALUE) {
                    packets.add(current.toByteArray())
                    current.reset()
                }
            }
            offset = cursor
        }
        return packets
    }

    private fun matchesOggCapture(
        data: ByteArray,
        offset: Int,
    ): Boolean =
        data[offset] == 'O'.code.toByte() &&
            data[offset + 1] == 'g'.code.toByte() &&
            data[offset + 2] == 'g'.code.toByte() &&
            data[offset + 3] == 'S'.code.toByte()

    private fun writeIntLe(
        out: ByteArrayOutputStream,
        value: Int,
    ) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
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

    private fun readIntLe(
        data: ByteArray,
        offset: Int,
    ): Int =
        (data[offset].toInt() and 0xFF) or
            ((data[offset + 1].toInt() and 0xFF) shl 8) or
            ((data[offset + 2].toInt() and 0xFF) shl 16) or
            ((data[offset + 3].toInt() and 0xFF) shl 24)

    private fun readIntBe(
        data: ByteArray,
        offset: Int,
    ): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)

    private fun putIntLe(
        data: ByteArray,
        offset: Int,
        value: Int,
    ) {
        data[offset] = (value and 0xFF).toByte()
        data[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        data[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun putLongLe(
        data: ByteArray,
        offset: Int,
        value: Long,
    ) {
        for (i in 0 until 8) {
            data[offset + i] = ((value ushr (i * 8)) and 0xFFL).toByte()
        }
    }
}
