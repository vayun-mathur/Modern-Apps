package com.vayunmathur.library.network

import java.io.ByteArrayOutputStream
import java.io.IOException

/** One decoded or to-be-encoded HTTP/2 header field. */
internal data class HpackHeader(
    val name: String,
    val value: String,
) {
    /** RFC 7541 section 4.1 entry size in octets (UTF-8 name + value + 32 overhead). */
    val hpackSize: Int =
        (utf8ByteLength(name).toLong() + utf8ByteLength(value).toLong() + ENTRY_OVERHEAD)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()

    companion object {
        const val ENTRY_OVERHEAD = 32
        private const val UTF8_TWO_BYTE_MIN = 0x80
        private const val UTF8_THREE_BYTE_MIN = 0x800
        private const val UTF8_THREE_BYTE_LEN = 3
        private const val UTF8_FOUR_BYTE_LEN = 4

        private fun utf8ByteLength(text: String): Int {
            var bytes = 0
            var i = 0
            val len = text.length
            while (i < len) {
                val ch = text[i]
                when {
                    ch.code < UTF8_TWO_BYTE_MIN -> bytes += 1
                    ch.code < UTF8_THREE_BYTE_MIN -> bytes += 2
                    Character.isHighSurrogate(ch) && i + 1 < len && Character.isLowSurrogate(text[i + 1]) -> {
                        bytes += UTF8_FOUR_BYTE_LEN
                        i++
                    }
                    Character.isSurrogate(ch) -> bytes += 1
                    else -> bytes += UTF8_THREE_BYTE_LEN
                }
                i++
            }
            return bytes
        }
    }
}

/** RFC 7541 Appendix A static table (1-indexed: entries 1..61). */
internal object HpackStaticTable {
    val entries: Array<HpackHeader> =
        arrayOf(
            HpackHeader(":authority", ""),
            HpackHeader(":method", "GET"),
            HpackHeader(":method", "POST"),
            HpackHeader(":path", "/"),
            HpackHeader(":path", "/index.html"),
            HpackHeader(":scheme", "http"),
            HpackHeader(":scheme", "https"),
            HpackHeader(":status", "200"),
            HpackHeader(":status", "204"),
            HpackHeader(":status", "206"),
            HpackHeader(":status", "304"),
            HpackHeader(":status", "400"),
            HpackHeader(":status", "404"),
            HpackHeader(":status", "500"),
            HpackHeader("accept-charset", ""),
            HpackHeader("accept-encoding", "gzip, deflate"),
            HpackHeader("accept-language", ""),
            HpackHeader("accept-ranges", ""),
            HpackHeader("accept", ""),
            HpackHeader("access-control-allow-origin", ""),
            HpackHeader("age", ""),
            HpackHeader("allow", ""),
            HpackHeader("authorization", ""),
            HpackHeader("cache-control", ""),
            HpackHeader("content-disposition", ""),
            HpackHeader("content-encoding", ""),
            HpackHeader("content-language", ""),
            HpackHeader("content-length", ""),
            HpackHeader("content-location", ""),
            HpackHeader("content-range", ""),
            HpackHeader("content-type", ""),
            HpackHeader("cookie", ""),
            HpackHeader("date", ""),
            HpackHeader("etag", ""),
            HpackHeader("expect", ""),
            HpackHeader("expires", ""),
            HpackHeader("from", ""),
            HpackHeader("host", ""),
            HpackHeader("if-match", ""),
            HpackHeader("if-modified-since", ""),
            HpackHeader("if-none-match", ""),
            HpackHeader("if-range", ""),
            HpackHeader("if-unmodified-since", ""),
            HpackHeader("last-modified", ""),
            HpackHeader("link", ""),
            HpackHeader("location", ""),
            HpackHeader("max-forwards", ""),
            HpackHeader("proxy-authenticate", ""),
            HpackHeader("proxy-authorization", ""),
            HpackHeader("range", ""),
            HpackHeader("referer", ""),
            HpackHeader("refresh", ""),
            HpackHeader("retry-after", ""),
            HpackHeader("server", ""),
            HpackHeader("set-cookie", ""),
            HpackHeader("strict-transport-security", ""),
            HpackHeader("transfer-encoding", ""),
            HpackHeader("user-agent", ""),
            HpackHeader("vary", ""),
            HpackHeader("via", ""),
            HpackHeader("www-authenticate", ""),
        )

    /** Exact `(name, value)` -> 1-based static index. */
    val exactIndex: Map<HpackHeader, Int> =
        buildMap(entries.size) {
            this@HpackStaticTable.entries.forEachIndexed { idx, header ->
                if (header.value.isNotEmpty()) putIfAbsent(header, idx + 1)
            }
        }

    /** Header `name` -> first 1-based static index. */
    val nameIndex: Map<String, Int> =
        buildMap(entries.size) {
            this@HpackStaticTable.entries.forEachIndexed { idx, header ->
                putIfAbsent(header.name, idx + 1)
            }
        }
}

/**
 * RFC 7541 FIFO dynamic table: newest entry at logical index 0 (HPACK index 62).
 */
internal class HpackDynamicTable(
    initialMaxSize: Int = DEFAULT_TABLE_SIZE,
) {
    private val ring = ArrayDeque<HpackHeader>()
    var maxSize: Int = maxOf(0, initialMaxSize)
        private set
    var currentSize: Int = 0
        private set

    val count: Int get() = ring.size

    fun get(dynamicIndex: Int): HpackHeader? = if (dynamicIndex in 0 until ring.size) ring[dynamicIndex] else null

    fun setMaxSize(newMax: Int) {
        maxSize = maxOf(0, newMax)
        evictToFit(0)
    }

    fun insert(header: HpackHeader) {
        val entrySize = header.hpackSize
        if (entrySize > maxSize) {
            clear()
            return
        }
        evictToFit(entrySize)
        ring.addFirst(header)
        currentSize += entrySize
    }

    fun findExact(
        name: String,
        value: String,
    ): Int {
        for (i in 0 until ring.size) {
            val h = ring[i]
            if (h.name == name && h.value == value) return HpackStaticTable.entries.size + 1 + i
        }
        return -1
    }

    fun findName(name: String): Int {
        for (i in 0 until ring.size) {
            if (ring[i].name == name) return HpackStaticTable.entries.size + 1 + i
        }
        return -1
    }

    private fun evictToFit(needed: Int) {
        while (ring.isNotEmpty() && currentSize.toLong() + needed.toLong() > maxSize.toLong()) {
            val removed = ring.removeLast()
            currentSize -= removed.hpackSize
        }
    }

    private fun clear() {
        ring.clear()
        currentSize = 0
    }

    companion object {
        const val DEFAULT_TABLE_SIZE = 4096
    }
}

/** RFC 7541 HPACK header-block decoder. One instance per HTTP/2 connection reader. */
internal class HpackDecoder(
    maxTableSizeLimit: Int = HpackDynamicTable.DEFAULT_TABLE_SIZE,
    maxHeaderListSize: Int = DEFAULT_MAX_HEADER_LIST_SIZE,
) {
    private var maxTableSizeLimit: Int = maxOf(0, maxTableSizeLimit)
    private val maxHeaderListSize: Int = maxOf(0, maxHeaderListSize)
    private val dynamicTable = HpackDynamicTable(this.maxTableSizeLimit)

    fun updateMaxTableSizeLimit(newLimit: Int) {
        val safeLimit = maxOf(0, newLimit)
        maxTableSizeLimit = safeLimit
        if (dynamicTable.maxSize > safeLimit) {
            dynamicTable.setMaxSize(safeLimit)
        }
    }

    /** Decodes a complete HPACK header block fragment into ordered headers. */
    fun decode(block: ByteArray): List<HpackHeader> {
        val cursor = Cursor(block)
        val out = mutableListOf<HpackHeader>()
        var allowSizeUpdate = true
        var decodedListSize = 0L

        while (cursor.hasRemaining()) {
            val lead = cursor.peekByte()
            when {
                (lead and BIT_INDEXED) != 0 -> {
                    allowSizeUpdate = false
                    val header = decodeIndexed(cursor)
                    decodedListSize = accountHeaderSize(decodedListSize, header)
                    out += header
                }
                (lead and MASK_LITERAL_INCR) == BIT_LITERAL_INCR -> {
                    allowSizeUpdate = false
                    val header = decodeLiteral(cursor, PREFIX_6, incremental = true)
                    decodedListSize = accountHeaderSize(decodedListSize, header)
                    out += header
                }
                (lead and MASK_SIZE_UPDATE) == BIT_SIZE_UPDATE -> {
                    if (!allowSizeUpdate) hpackError("HPACK dynamic table size update after header field")
                    val newSize = decodeInt(cursor, PREFIX_5)
                    if (newSize > maxTableSizeLimit) {
                        hpackError("HPACK dynamic table size $newSize exceeds limit $maxTableSizeLimit")
                    }
                    dynamicTable.setMaxSize(newSize)
                }
                (lead and MASK_LITERAL_NEVER) == BIT_LITERAL_NEVER || (lead and MASK_LITERAL_NEVER) == 0 -> {
                    allowSizeUpdate = false
                    val header = decodeLiteral(cursor, PREFIX_4, incremental = false)
                    decodedListSize = accountHeaderSize(decodedListSize, header)
                    out += header
                }
                else -> hpackError("Unknown HPACK representation byte 0x${lead.toString(HEX_RADIX)}")
            }
        }
        return out
    }

    private fun accountHeaderSize(
        currentSize: Long,
        header: HpackHeader,
    ): Long {
        val next = currentSize + header.hpackSize
        if (next > maxHeaderListSize.toLong()) {
            hpackError("HPACK decoded header list size $next exceeds limit $maxHeaderListSize")
        }
        return next
    }

    private fun decodeIndexed(cursor: Cursor): HpackHeader {
        val index = decodeInt(cursor, PREFIX_7)
        return lookup(index)
    }

    private fun decodeLiteral(
        cursor: Cursor,
        prefixBits: Int,
        incremental: Boolean,
    ): HpackHeader {
        val nameIndex = decodeInt(cursor, prefixBits)
        val name = if (nameIndex == 0) decodeString(cursor) else lookup(nameIndex).name
        val value = decodeString(cursor)
        val header = HpackHeader(name, value)
        if (incremental) dynamicTable.insert(header)
        return header
    }

    private fun lookup(index: Int): HpackHeader {
        if (index <= 0) hpackError("Invalid HPACK header index $index")
        val staticCount = HpackStaticTable.entries.size
        if (index <= staticCount) return HpackStaticTable.entries[index - 1]
        return dynamicTable.get(index - staticCount - 1)
            ?: hpackError("HPACK dynamic table index out of range: $index")
    }

    private fun decodeInt(
        cursor: Cursor,
        prefixBits: Int,
    ): Int {
        val maxPrefix = (1 shl prefixBits) - 1
        val first = cursor.readByte() and maxPrefix
        if (first < maxPrefix) return first
        var value = maxPrefix.toLong()
        var shift = 0
        while (true) {
            val next = cursor.readByte()
            value += ((next and CONTINUATION_VALUE_MASK).toLong()) shl shift
            if (value > Int.MAX_VALUE) hpackError("HPACK integer overflow")
            if ((next and CONTINUATION_FLAG) == 0) return value.toInt()
            shift += CONTINUATION_SHIFT
            if (shift > MAX_INT_SHIFT) hpackError("HPACK integer too many continuation bytes")
        }
    }

    private fun decodeString(cursor: Cursor): String {
        val huffman = (cursor.peekByte() and HUFFMAN_FLAG) != 0
        val length = decodeInt(cursor, PREFIX_7)
        if (length < 0 || cursor.remaining() < length) {
            hpackError("Truncated HPACK string (need $length, have ${cursor.remaining()})")
        }
        val start = cursor.pos
        cursor.pos += length
        val bytes =
            if (huffman) {
                HpackHuffman.decode(cursor.data, start, length)
            } else {
                cursor.data.copyOfRange(start, start + length)
            }
        return bytes.toString(Charsets.UTF_8)
    }

    private class Cursor(
        val data: ByteArray,
    ) {
        var pos: Int = 0

        fun hasRemaining(): Boolean = pos < data.size

        fun remaining(): Int = data.size - pos

        fun peekByte(): Int {
            if (pos >= data.size) hpackError("Unexpected EOF in HPACK header block")
            return data[pos].toInt() and BYTE_MASK
        }

        fun readByte(): Int {
            if (pos >= data.size) hpackError("Unexpected EOF in HPACK header block")
            return data[pos++].toInt() and BYTE_MASK
        }
    }

    companion object {
        const val DEFAULT_MAX_HEADER_LIST_SIZE = 256 * 1024
        private const val BYTE_MASK = 0xFF
        private const val BIT_INDEXED = 0x80
        private const val MASK_LITERAL_INCR = 0xC0
        private const val BIT_LITERAL_INCR = 0x40
        private const val MASK_SIZE_UPDATE = 0xE0
        private const val BIT_SIZE_UPDATE = 0x20
        private const val MASK_LITERAL_NEVER = 0xF0
        private const val BIT_LITERAL_NEVER = 0x10
        private const val HUFFMAN_FLAG = 0x80
        private const val CONTINUATION_FLAG = 0x80
        private const val CONTINUATION_VALUE_MASK = 0x7F
        private const val CONTINUATION_SHIFT = 7
        private const val MAX_INT_SHIFT = 28
        private const val PREFIX_4 = 4
        private const val PREFIX_5 = 5
        private const val PREFIX_6 = 6
        private const val PREFIX_7 = 7
        private const val HEX_RADIX = 16

        private fun hpackError(message: String): Nothing = throw IOException(message)
    }
}

/**
 * RFC 7541 HPACK header-block encoder. One instance per HTTP/2 connection writer (must be
 * accessed under the connection's write lock).
 */
internal class HpackEncoder(
    initialMaxTableSize: Int = HpackDynamicTable.DEFAULT_TABLE_SIZE,
) {
    private val clampedInitial = maxOf(0, initialMaxTableSize)
    private val dynamicTable = HpackDynamicTable(clampedInitial)
    private var maxTableSizeSetting: Int = clampedInitial
    private var emitSizeUpdate: Boolean = false
    private var smallestSizeUpdate: Int = Int.MAX_VALUE

    /** Applies a peer `SETTINGS_HEADER_TABLE_SIZE` change for the next encoded block. */
    fun updateMaxTableSize(peerMax: Int) {
        val effective = peerMax.coerceIn(0, MAX_ENCODER_TABLE_SIZE)
        if (effective == maxTableSizeSetting) return
        if (effective < smallestSizeUpdate) smallestSizeUpdate = effective
        maxTableSizeSetting = effective
        emitSizeUpdate = true
        dynamicTable.setMaxSize(effective)
    }

    /** Encodes [headers] into one HPACK header block. */
    fun encode(headers: List<HpackHeader>): ByteArray {
        val out = ByteArrayOutputStream(INITIAL_BUFFER_BYTES)
        if (emitSizeUpdate) {
            if (smallestSizeUpdate < maxTableSizeSetting) {
                writeInt(out, smallestSizeUpdate, PREFIX_5, BIT_SIZE_UPDATE)
            }
            writeInt(out, maxTableSizeSetting, PREFIX_5, BIT_SIZE_UPDATE)
            emitSizeUpdate = false
            smallestSizeUpdate = Int.MAX_VALUE
        }

        for (header in headers) {
            encodeHeader(out, header)
        }
        return out.toByteArray()
    }

    private fun encodeHeader(
        out: ByteArrayOutputStream,
        header: HpackHeader,
    ) {
        val sensitive = header.name in NEVER_INDEX_HEADERS
        if (!sensitive) {
            val staticExact = HpackStaticTable.exactIndex[header]
            if (staticExact != null) {
                writeInt(out, staticExact, PREFIX_7, BIT_INDEXED)
                return
            }
            val dynExact = dynamicTable.findExact(header.name, header.value)
            if (dynExact > 0) {
                writeInt(out, dynExact, PREFIX_7, BIT_INDEXED)
                return
            }
        }

        val nameIdx =
            HpackStaticTable.nameIndex[header.name]
                ?: dynamicTable.findName(header.name).takeIf { it > 0 }
                ?: 0

        val indexIntoDynamic = !sensitive && shouldIndex(header)
        if (indexIntoDynamic) {
            writeInt(out, nameIdx, PREFIX_6, BIT_LITERAL_INCR)
        } else {
            val leadMask = if (sensitive) BIT_LITERAL_NEVER else 0
            writeInt(out, nameIdx, PREFIX_4, leadMask)
        }
        if (nameIdx == 0) writeString(out, header.name)
        writeString(out, header.value)
        if (indexIntoDynamic) dynamicTable.insert(header)
    }

    private fun shouldIndex(header: HpackHeader): Boolean {
        if (header.name == ":path" || header.name == "content-length") return false
        return header.hpackSize <= dynamicTable.maxSize
    }

    private fun writeInt(
        out: ByteArrayOutputStream,
        value: Int,
        prefixBits: Int,
        leadMask: Int,
    ) {
        val maxPrefix = (1 shl prefixBits) - 1
        if (value < maxPrefix) {
            out.write(leadMask or value)
            return
        }
        out.write(leadMask or maxPrefix)
        var rem = value - maxPrefix
        while (rem >= CONTINUATION_FLAG) {
            out.write((rem and CONTINUATION_VALUE_MASK) or CONTINUATION_FLAG)
            rem = rem ushr CONTINUATION_SHIFT
        }
        out.write(rem)
    }

    private fun writeString(
        out: ByteArrayOutputStream,
        text: String,
    ) {
        val raw = text.toByteArray(Charsets.UTF_8)
        val huffLen = HpackHuffman.encodedLength(raw)
        if (huffLen < raw.size) {
            val huff = HpackHuffman.encode(raw)
            writeInt(out, huff.size, PREFIX_7, HUFFMAN_FLAG)
            out.write(huff)
        } else {
            writeInt(out, raw.size, PREFIX_7, 0)
            out.write(raw)
        }
    }

    companion object {
        private const val INITIAL_BUFFER_BYTES = 256
        private const val MAX_ENCODER_TABLE_SIZE = 4096
        private const val BIT_INDEXED = 0x80
        private const val BIT_LITERAL_INCR = 0x40
        private const val BIT_SIZE_UPDATE = 0x20
        private const val BIT_LITERAL_NEVER = 0x10
        private const val HUFFMAN_FLAG = 0x80
        private const val CONTINUATION_FLAG = 0x80
        private const val CONTINUATION_VALUE_MASK = 0x7F
        private const val CONTINUATION_SHIFT = 7
        private const val PREFIX_4 = 4
        private const val PREFIX_5 = 5
        private const val PREFIX_6 = 6
        private const val PREFIX_7 = 7

        /** Sensitive headers encoded with RFC 7541 never-indexed representation. */
        private val NEVER_INDEX_HEADERS = HttpUrlEngine.CREDENTIAL_HEADERS
    }
}
