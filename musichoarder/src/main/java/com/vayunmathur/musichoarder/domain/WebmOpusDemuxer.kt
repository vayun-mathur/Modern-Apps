package com.vayunmathur.musichoarder.domain

/** Demuxed Opus elementary stream extracted from a WebM / Matroska container (`itag 251`). */
data class DemuxedWebmOpus(
    val opusHead: ByteArray,
    val packets: List<ByteArray>,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DemuxedWebmOpus) return false
        return opusHead.contentEquals(other.opusHead) &&
            packets.size == other.packets.size &&
            packets.indices.all { packets[it].contentEquals(other.packets[it]) }
    }

    override fun hashCode(): Int {
        var h = opusHead.contentHashCode()
        for (p in packets) h = 31 * h + p.contentHashCode()
        return h
    }
}

/**
 * Pure-Kotlin EBML / WebM demuxer extracting raw Opus packets and `OpusHead` (`CodecPrivate`)
 * losslessly from YouTube `itag 251` WebM audio streams.
 */
object WebmOpusDemuxer {
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_TRACKS = 0x1654AE6BL
    private const val ID_TRACK_ENTRY = 0xAEL
    private const val ID_TRACK_NUMBER = 0xD7L
    private const val ID_CODEC_ID = 0x86L
    private const val ID_CODEC_PRIVATE = 0x63A2L
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_SIMPLE_BLOCK = 0xA3L
    private const val ID_BLOCK_GROUP = 0xA0L
    private const val ID_BLOCK = 0xA1L

    /** Returns true if [data] begins with the EBML header magic (`1A 45 DF A3`). */
    fun isWebm(data: ByteArray): Boolean =
        data.size >= 4 &&
            data[0] == 0x1A.toByte() &&
            data[1] == 0x45.toByte() &&
            data[2] == 0xDF.toByte() &&
            data[3] == 0xA3.toByte()

    /** Demuxes an EBML WebM audio file into its `OpusHead` and ordered Opus packets. */
    fun demux(data: ByteArray): DemuxedWebmOpus {
        require(isWebm(data)) { "Input is not an EBML/WebM stream" }
        var opusTrackNumber = -1L
        var opusHead: ByteArray? = null
        val packets = mutableListOf<ByteArray>()

        var pos = 0
        while (pos < data.size) {
            val elem = readElementHeader(data, pos, data.size) ?: break
            val payloadEnd = elem.payloadEnd
            if (elem.id == ID_SEGMENT) {
                parseSegment(data, elem.payloadStart, payloadEnd, packets) { tn, head ->
                    opusTrackNumber = tn
                    opusHead = head
                }
            }
            pos = payloadEnd
        }

        val resolvedHead = opusHead ?: buildDefaultOpusHead()
        require(packets.isNotEmpty() || opusTrackNumber >= 0L) { "No Opus packets found in WebM stream" }
        return DemuxedWebmOpus(opusHead = resolvedHead, packets = packets)
    }

    /**
     * Computes exact 48 kHz PCM sample count encoded by one Opus packet from its RFC 6716 TOC byte.
     */
    fun opusPacketSamples48k(packet: ByteArray): Int {
        if (packet.isEmpty()) return 0
        val toc = packet[0].toInt() and 0xFF
        val config = (toc ushr 3) and 0x1F
        val samplesPerFrame =
            when {
                config <= 11 -> SILK_SAMPLES[config % 4]
                config <= 15 -> HYBRID_SAMPLES[config % 2]
                else -> CELT_SAMPLES[config % 4]
            }
        val frameCount =
            when (toc and 0x03) {
                0 -> 1
                1, 2 -> 2
                else -> if (packet.size >= 2) packet[1].toInt() and 0x3F else 1
            }
        return frameCount * samplesPerFrame
    }

    private fun parseSegment(
        data: ByteArray,
        start: Int,
        end: Int,
        packets: MutableList<ByteArray>,
        onTrackMeta: (Long, ByteArray?) -> Unit,
    ) {
        var opusTrackNum = -1L
        var pos = start
        while (pos < end) {
            val elem = readElementHeader(data, pos, end) ?: break
            when (elem.id) {
                ID_TRACKS -> {
                    val info = parseTracks(data, elem.payloadStart, elem.payloadEnd)
                    if (info != null) {
                        opusTrackNum = info.first
                        onTrackMeta(info.first, info.second)
                    }
                }
                ID_CLUSTER -> parseCluster(data, elem.payloadStart, elem.payloadEnd, opusTrackNum, packets)
            }
            pos = elem.payloadEnd
        }
    }

    private fun parseTracks(
        data: ByteArray,
        start: Int,
        end: Int,
    ): Pair<Long, ByteArray?>? {
        var pos = start
        while (pos < end) {
            val elem = readElementHeader(data, pos, end) ?: break
            if (elem.id == ID_TRACK_ENTRY) {
                val track = parseTrackEntry(data, elem.payloadStart, elem.payloadEnd)
                if (track != null) return track
            }
            pos = elem.payloadEnd
        }
        return null
    }

    private fun parseTrackEntry(
        data: ByteArray,
        start: Int,
        end: Int,
    ): Pair<Long, ByteArray?>? {
        var trackNum = -1L
        var isOpus = false
        var codecPrivate: ByteArray? = null
        var pos = start
        while (pos < end) {
            val elem = readElementHeader(data, pos, end) ?: break
            when (elem.id) {
                ID_TRACK_NUMBER ->
                    trackNum = readUnsignedIntBe(data, elem.payloadStart, elem.payloadEnd - elem.payloadStart)
                ID_CODEC_ID -> {
                    val codec = String(data, elem.payloadStart, elem.payloadEnd - elem.payloadStart, Charsets.US_ASCII)
                    isOpus = codec.trim() == "A_OPUS"
                }
                ID_CODEC_PRIVATE -> codecPrivate = data.copyOfRange(elem.payloadStart, elem.payloadEnd)
            }
            pos = elem.payloadEnd
        }
        return if (isOpus && trackNum >= 0L) trackNum to codecPrivate else null
    }

    private fun parseCluster(
        data: ByteArray,
        start: Int,
        end: Int,
        opusTrackNum: Long,
        packets: MutableList<ByteArray>,
    ) {
        var pos = start
        while (pos < end) {
            val elem = readElementHeader(data, pos, end) ?: break
            when (elem.id) {
                ID_SIMPLE_BLOCK -> extractBlockPackets(data, elem.payloadStart, elem.payloadEnd, opusTrackNum, packets)
                ID_BLOCK_GROUP -> parseBlockGroup(data, elem.payloadStart, elem.payloadEnd, opusTrackNum, packets)
            }
            pos = elem.payloadEnd
        }
    }

    private fun parseBlockGroup(
        data: ByteArray,
        start: Int,
        end: Int,
        opusTrackNum: Long,
        packets: MutableList<ByteArray>,
    ) {
        var pos = start
        while (pos < end) {
            val elem = readElementHeader(data, pos, end) ?: break
            if (elem.id == ID_BLOCK) {
                extractBlockPackets(data, elem.payloadStart, elem.payloadEnd, opusTrackNum, packets)
            }
            pos = elem.payloadEnd
        }
    }

    private fun extractBlockPackets(
        data: ByteArray,
        start: Int,
        end: Int,
        opusTrackNum: Long,
        packets: MutableList<ByteArray>,
    ) {
        val tn = readVint(data, start, end, maskLeadingBit = true) ?: return
        if (opusTrackNum >= 0L && tn.value != opusTrackNum) return
        val headerEnd = tn.nextPos + 3 // 2-byte timecode + 1-byte flags
        if (headerEnd > end) return
        val flags = data[tn.nextPos + 2].toInt() and 0xFF
        val lacing = (flags ushr 1) and 0x03
        when (lacing) {
            0 -> if (headerEnd < end) packets.add(data.copyOfRange(headerEnd, end))
            1 -> extractXiphLaced(data, headerEnd, end, packets)
            2 -> extractFixedLaced(data, headerEnd, end, packets)
            3 -> extractEbmlLaced(data, headerEnd, end, packets)
        }
    }

    private fun extractXiphLaced(
        data: ByteArray,
        start: Int,
        end: Int,
        packets: MutableList<ByteArray>,
    ) {
        if (start >= end) return
        val frameCount = (data[start].toInt() and 0xFF) + 1
        var pos = start + 1
        val sizes = IntArray(frameCount)
        var consumed = 0
        for (i in 0 until frameCount - 1) {
            var size = 0
            while (pos < end) {
                val b = data[pos++].toInt() and 0xFF
                size += b
                if (b != 255) break
            }
            sizes[i] = size
            consumed += size
        }
        sizes[frameCount - 1] = (end - pos - consumed).coerceAtLeast(0)
        sliceFrames(data, pos, end, sizes, packets)
    }

    private fun extractFixedLaced(
        data: ByteArray,
        start: Int,
        end: Int,
        packets: MutableList<ByteArray>,
    ) {
        if (start >= end) return
        val frameCount = (data[start].toInt() and 0xFF) + 1
        val payloadStart = start + 1
        val frameSize = (end - payloadStart) / frameCount
        if (frameSize <= 0) return
        val sizes = IntArray(frameCount) { frameSize }
        sliceFrames(data, payloadStart, end, sizes, packets)
    }

    private fun extractEbmlLaced(
        data: ByteArray,
        start: Int,
        end: Int,
        packets: MutableList<ByteArray>,
    ) {
        if (start >= end) return
        val frameCount = (data[start].toInt() and 0xFF) + 1
        var pos = start + 1
        val sizes = IntArray(frameCount)
        val first = readVint(data, pos, end, maskLeadingBit = true) ?: return
        sizes[0] = first.value.toInt()
        pos = first.nextPos
        var prev = first.value
        var consumed = sizes[0]
        for (i in 1 until frameCount - 1) {
            val deltaVint = readVint(data, pos, end, maskLeadingBit = true) ?: return
            val bias = (1L shl (7 * deltaVint.byteLength - 1)) - 1L
            val current = prev + (deltaVint.value - bias)
            sizes[i] = current.toInt().coerceAtLeast(0)
            prev = current
            consumed += sizes[i]
            pos = deltaVint.nextPos
        }
        sizes[frameCount - 1] = (end - pos - consumed).coerceAtLeast(0)
        sliceFrames(data, pos, end, sizes, packets)
    }

    private fun sliceFrames(
        data: ByteArray,
        start: Int,
        end: Int,
        sizes: IntArray,
        packets: MutableList<ByteArray>,
    ) {
        var pos = start
        for (sz in sizes) {
            if (sz <= 0 || pos + sz > end) break
            packets.add(data.copyOfRange(pos, pos + sz))
            pos += sz
        }
    }

    private data class EbmlElement(
        val id: Long,
        val payloadStart: Int,
        val payloadEnd: Int,
    )

    private data class VintResult(
        val value: Long,
        val nextPos: Int,
        val byteLength: Int,
        val isUnknownSize: Boolean,
    )

    private fun readElementHeader(
        data: ByteArray,
        pos: Int,
        limit: Int,
    ): EbmlElement? {
        val id = readVint(data, pos, limit, maskLeadingBit = false) ?: return null
        val sz = readVint(data, id.nextPos, limit, maskLeadingBit = true) ?: return null
        val payloadStart = sz.nextPos
        val payloadEnd =
            if (sz.isUnknownSize || payloadStart + sz.value > limit.toLong()) {
                limit
            } else {
                (payloadStart + sz.value).toInt()
            }
        return EbmlElement(id = id.value, payloadStart = payloadStart, payloadEnd = payloadEnd)
    }

    private fun readVint(
        data: ByteArray,
        pos: Int,
        limit: Int,
        maskLeadingBit: Boolean,
    ): VintResult? {
        if (pos >= limit) return null
        val first = data[pos].toInt() and 0xFF
        if (first == 0) return null
        var len = 1
        var mask = 0x80
        while (len <= 8 && (first and mask) == 0) {
            mask = mask ushr 1
            len++
        }
        if (len > 8 || pos + len > limit) return null
        var value = (if (maskLeadingBit) (first and (mask - 1)) else first).toLong()
        for (i in 1 until len) {
            value = (value shl 8) or (data[pos + i].toLong() and 0xFFL)
        }
        val allOnes = (1L shl (7 * len)) - 1L
        return VintResult(
            value = value,
            nextPos = pos + len,
            byteLength = len,
            isUnknownSize = maskLeadingBit && value == allOnes,
        )
    }

    private fun readUnsignedIntBe(
        data: ByteArray,
        start: Int,
        length: Int,
    ): Long {
        var v = 0L
        for (i in 0 until length.coerceAtMost(8)) {
            v = (v shl 8) or (data[start + i].toLong() and 0xFFL)
        }
        return v
    }

    /** Builds a standard 19-byte RFC 7845 `OpusHead` packet (stereo, 48 kHz, 312 pre-skip). */
    fun buildDefaultOpusHead(
        channels: Int = 2,
        preSkip: Int = 312,
        inputSampleRate: Int = 48_000,
    ): ByteArray {
        val out = ByteArray(19)
        "OpusHead".toByteArray(Charsets.US_ASCII).copyInto(out, 0)
        out[8] = 1 // version
        out[9] = channels.toByte()
        out[10] = (preSkip and 0xFF).toByte()
        out[11] = ((preSkip ushr 8) and 0xFF).toByte()
        out[12] = (inputSampleRate and 0xFF).toByte()
        out[13] = ((inputSampleRate ushr 8) and 0xFF).toByte()
        out[14] = ((inputSampleRate ushr 16) and 0xFF).toByte()
        out[15] = ((inputSampleRate ushr 24) and 0xFF).toByte()
        out[16] = 0 // output gain lo
        out[17] = 0 // output gain hi
        out[18] = 0 // mapping family 0
        return out
    }

    private val SILK_SAMPLES = intArrayOf(480, 960, 1920, 2880)
    private val HYBRID_SAMPLES = intArrayOf(480, 960)
    private val CELT_SAMPLES = intArrayOf(120, 240, 480, 960)
}
