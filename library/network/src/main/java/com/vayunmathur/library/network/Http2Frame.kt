package com.vayunmathur.library.network

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException

/** One raw RFC 9113 HTTP/2 frame read off the wire. */
internal class Http2RawFrame(
    val type: Int,
    val flags: Int,
    val streamId: Int,
    val payload: ByteArray,
)

/** Slice of a frame payload after stripping optional RFC 9113 padding / priority prefix. */
internal class FrameSlice(
    val data: ByteArray,
    val offset: Int,
    val length: Int,
)

/** RFC 9113 HTTP/2 frame constants, wire reader/writer, and control-frame builders. */
internal object Http2Frame {
    val CLIENT_PREFACE: ByteArray = "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".toByteArray(Charsets.US_ASCII)

    const val HEADER_BYTES = 9
    const val DEFAULT_MAX_FRAME_SIZE = 16_384
    const val MAX_ALLOWED_FRAME_SIZE = 16_777_215
    const val DEFAULT_INITIAL_WINDOW_SIZE = 65_535
    const val PING_PAYLOAD_BYTES = 8
    const val WINDOW_UPDATE_BYTES = 4
    const val RST_STREAM_BYTES = 4
    const val GOAWAY_MIN_BYTES = 8
    const val SETTING_ENTRY_BYTES = 6
    const val PRIORITY_BYTES = 5

    // Frame types (RFC 9113 section 6)
    const val TYPE_DATA = 0x0
    const val TYPE_HEADERS = 0x1
    const val TYPE_PRIORITY = 0x2
    const val TYPE_RST_STREAM = 0x3
    const val TYPE_SETTINGS = 0x4
    const val TYPE_PUSH_PROMISE = 0x5
    const val TYPE_PING = 0x6
    const val TYPE_GOAWAY = 0x7
    const val TYPE_WINDOW_UPDATE = 0x8
    const val TYPE_CONTINUATION = 0x9

    // Frame flags
    const val FLAG_END_STREAM = 0x1
    const val FLAG_ACK = 0x1
    const val FLAG_END_HEADERS = 0x4
    const val FLAG_PADDED = 0x8
    const val FLAG_PRIORITY = 0x20

    // Settings identifiers (RFC 9113 section 6.5.2)
    const val SETTINGS_HEADER_TABLE_SIZE = 0x1
    const val SETTINGS_ENABLE_PUSH = 0x2
    const val SETTINGS_MAX_CONCURRENT_STREAMS = 0x3
    const val SETTINGS_INITIAL_WINDOW_SIZE = 0x4
    const val SETTINGS_MAX_FRAME_SIZE = 0x5
    const val SETTINGS_MAX_HEADER_LIST_SIZE = 0x6

    // Error codes (RFC 9113 section 7)
    const val ERROR_NO_ERROR = 0x0
    const val ERROR_PROTOCOL_ERROR = 0x1
    const val ERROR_FLOW_CONTROL_ERROR = 0x3
    const val ERROR_CANCEL = 0x8

    private const val BYTE_MASK = 0xFF
    private const val STREAM_ID_MASK = 0x7FFFFFFF
    private const val SHIFT_8 = 8
    private const val SHIFT_16 = 16
    private const val SHIFT_24 = 24
    private const val IDX_LEN_HI = 0
    private const val IDX_LEN_MID = 1
    private const val IDX_LEN_LO = 2
    private const val IDX_TYPE = 3
    private const val IDX_FLAGS = 4
    private const val IDX_STREAM = 5
    private const val BYTE_OFF_3 = 3
    private const val UINT16_BYTES = 2

    /**
     * Reads one HTTP/2 frame from [input]. Returns null ONLY when a [SocketTimeoutException]
     * happens before the first byte of the frame header (used for clean idle-connection reaping).
     * Throws [EOFException] on clean EOF and [IOException] on malformed/oversized frames.
     */
    fun readFrameOrTimeout(
        input: InputStream,
        maxFrameSize: Int,
    ): Http2RawFrame? {
        val header = ByteArray(HEADER_BYTES)
        val first =
            try {
                input.read()
            } catch (_: SocketTimeoutException) {
                return null
            }
        if (first < 0) throw EOFException("HTTP/2 connection closed")
        header[0] = first.toByte()
        readExact(input, header, 1, HEADER_BYTES - 1)

        val length =
            ((header[IDX_LEN_HI].toInt() and BYTE_MASK) shl SHIFT_16) or
                ((header[IDX_LEN_MID].toInt() and BYTE_MASK) shl SHIFT_8) or
                (header[IDX_LEN_LO].toInt() and BYTE_MASK)
        if (maxFrameSize < 0 || length > maxFrameSize) {
            throw IOException("HTTP/2 frame length $length exceeds maxFrameSize $maxFrameSize")
        }
        val type = header[IDX_TYPE].toInt() and BYTE_MASK
        val flags = header[IDX_FLAGS].toInt() and BYTE_MASK
        val streamId = readInt31(header, IDX_STREAM)
        val payload = readPayload(input, length)
        return Http2RawFrame(type, flags, streamId, payload)
    }

    /** Writes a single HTTP/2 frame (9-byte header + slice of [payload]) and flushes if requested. */
    fun writeFrame(
        output: OutputStream,
        type: Int,
        flags: Int,
        streamId: Int,
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size,
        flush: Boolean = true,
    ) {
        if (
            offset < 0 ||
            length < 0 ||
            length > MAX_ALLOWED_FRAME_SIZE ||
            offset > payload.size ||
            length > payload.size - offset
        ) {
            throw IOException(
                "Invalid HTTP/2 frame write slice (offset=$offset, length=$length, size=${payload.size})",
            )
        }
        val header = ByteArray(HEADER_BYTES)
        header[IDX_LEN_HI] = ((length ushr SHIFT_16) and BYTE_MASK).toByte()
        header[IDX_LEN_MID] = ((length ushr SHIFT_8) and BYTE_MASK).toByte()
        header[IDX_LEN_LO] = (length and BYTE_MASK).toByte()
        header[IDX_TYPE] = (type and BYTE_MASK).toByte()
        header[IDX_FLAGS] = (flags and BYTE_MASK).toByte()
        writeInt32(header, IDX_STREAM, streamId and STREAM_ID_MASK)
        output.write(header)
        if (length > 0) output.write(payload, offset, length)
        if (flush) output.flush()
    }

    /** Encodes a SETTINGS frame payload from `(id, value)` pairs. */
    fun buildSettingsPayload(entries: List<Pair<Int, Int>>): ByteArray {
        val out = ByteArray(entries.size * SETTING_ENTRY_BYTES)
        entries.forEachIndexed { idx, (id, value) ->
            val off = idx * SETTING_ENTRY_BYTES
            out[off] = ((id ushr SHIFT_8) and BYTE_MASK).toByte()
            out[off + 1] = (id and BYTE_MASK).toByte()
            writeInt32(out, off + 2, value)
        }
        return out
    }

    fun buildInt32Payload(value: Int): ByteArray {
        val out = ByteArray(WINDOW_UPDATE_BYTES)
        writeInt32(out, 0, value)
        return out
    }

    fun buildGoAwayPayload(
        lastStreamId: Int,
        errorCode: Int,
    ): ByteArray {
        val out = ByteArray(GOAWAY_MIN_BYTES)
        writeInt32(out, 0, lastStreamId and STREAM_ID_MASK)
        writeInt32(out, WINDOW_UPDATE_BYTES, errorCode)
        return out
    }

    /** Strips optional `PADDED` and `PRIORITY` fields from a DATA or HEADERS payload. */
    fun stripPaddingAndPriority(
        payload: ByteArray,
        flags: Int,
        allowPriority: Boolean,
    ): FrameSlice {
        var offset = 0
        var padLength = 0
        if ((flags and FLAG_PADDED) != 0) {
            if (payload.isEmpty()) throw IOException("Truncated padded HTTP/2 frame")
            padLength = payload[0].toInt() and BYTE_MASK
            offset += 1
        }
        if (allowPriority && (flags and FLAG_PRIORITY) != 0) {
            offset += PRIORITY_BYTES
        }
        val length = payload.size - offset - padLength
        if (length < 0) {
            throw IOException("Invalid HTTP/2 frame padding/priority length")
        }
        return FrameSlice(payload, offset, length)
    }

    fun readInt31(
        buf: ByteArray,
        offset: Int,
    ): Int = readInt32(buf, offset) and STREAM_ID_MASK

    fun readInt32(
        buf: ByteArray,
        offset: Int,
    ): Int {
        if (offset < 0 || offset > buf.size - WINDOW_UPDATE_BYTES) {
            throw IOException("Truncated HTTP/2 32-bit integer (offset=$offset, size=${buf.size})")
        }
        return ((buf[offset].toInt() and BYTE_MASK) shl SHIFT_24) or
            ((buf[offset + 1].toInt() and BYTE_MASK) shl SHIFT_16) or
            ((buf[offset + 2].toInt() and BYTE_MASK) shl SHIFT_8) or
            (buf[offset + BYTE_OFF_3].toInt() and BYTE_MASK)
    }

    fun readUint16(
        buf: ByteArray,
        offset: Int,
    ): Int {
        if (offset < 0 || offset > buf.size - UINT16_BYTES) {
            throw IOException("Truncated HTTP/2 16-bit integer (offset=$offset, size=${buf.size})")
        }
        return ((buf[offset].toInt() and BYTE_MASK) shl SHIFT_8) or (buf[offset + 1].toInt() and BYTE_MASK)
    }

    private fun writeInt32(
        buf: ByteArray,
        offset: Int,
        value: Int,
    ) {
        buf[offset] = ((value ushr SHIFT_24) and BYTE_MASK).toByte()
        buf[offset + 1] = ((value ushr SHIFT_16) and BYTE_MASK).toByte()
        buf[offset + 2] = ((value ushr SHIFT_8) and BYTE_MASK).toByte()
        buf[offset + BYTE_OFF_3] = (value and BYTE_MASK).toByte()
    }

    private fun readPayload(
        input: InputStream,
        length: Int,
    ): ByteArray {
        if (length == 0) return ByteArray(0)
        if (length <= DEFAULT_MAX_FRAME_SIZE) {
            val buf = ByteArray(length)
            readExact(input, buf, 0, length)
            return buf
        }
        val out = ByteArrayOutputStream(DEFAULT_MAX_FRAME_SIZE)
        val chunk = ByteArray(DEFAULT_MAX_FRAME_SIZE)
        var remaining = length
        while (remaining > 0) {
            val n = input.read(chunk, 0, minOf(chunk.size, remaining))
            if (n < 0) throw EOFException("Unexpected EOF mid-HTTP/2 frame")
            if (n == 0) throw IOException("Zero-byte read mid-HTTP/2 frame")
            out.write(chunk, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }

    private fun readExact(
        input: InputStream,
        buf: ByteArray,
        offset: Int,
        length: Int,
    ) {
        var pos = offset
        val end = offset + length
        while (pos < end) {
            val n = input.read(buf, pos, end - pos)
            if (n < 0) throw EOFException("Unexpected EOF mid-HTTP/2 frame")
            if (n == 0) throw IOException("Zero-byte read mid-HTTP/2 frame")
            pos += n
        }
    }
}
