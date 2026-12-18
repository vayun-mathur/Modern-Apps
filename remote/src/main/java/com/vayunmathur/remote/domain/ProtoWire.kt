package com.vayunmathur.remote.domain

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Minimal pure-Kotlin protobuf wire encoder/decoder and varint-prefixed stream framing.
 *
 * Android TV Remote Protocol v2 uses varint-length-prefixed protobuf messages on both
 * the pairing socket (port 6467) and the remote control socket (port 6466).
 */
object ProtoWire {
    const val WIRE_VARINT = 0
    const val WIRE_FIXED64 = 1
    const val WIRE_LENGTH_DELIMITED = 2
    const val WIRE_FIXED32 = 5

    private const val MAX_FRAME_BYTES = 1024 * 1024
    private const val VARINT_MASK = 0x7F
    private const val VARINT_CONT = 0x80
    private const val MAX_VARINT_SHIFT = 63
    private const val MAX_FRAME_VARINT_SHIFT = 35

    /** Builds a protobuf message payload. */
    class Writer {
        private val out = ByteArrayOutputStream()

        fun writeVarintField(
            fieldNumber: Int,
            value: Long,
        ) {
            writeTag(fieldNumber, WIRE_VARINT)
            writeVarint(value)
        }

        fun writeInt32Field(
            fieldNumber: Int,
            value: Int,
        ) {
            if (value != 0) writeVarintField(fieldNumber, value.toLong())
        }

        fun writeBoolField(
            fieldNumber: Int,
            value: Boolean,
        ) {
            if (value) writeVarintField(fieldNumber, 1L)
        }

        fun writeStringField(
            fieldNumber: Int,
            value: String,
        ) {
            if (value.isNotEmpty()) writeBytesField(fieldNumber, value.toByteArray(Charsets.UTF_8))
        }

        fun writeBytesField(
            fieldNumber: Int,
            value: ByteArray,
            writeEmpty: Boolean = false,
        ) {
            if (value.isEmpty() && !writeEmpty) return
            writeTag(fieldNumber, WIRE_LENGTH_DELIMITED)
            writeVarint(value.size.toLong())
            out.write(value)
        }

        fun writeMessageField(
            fieldNumber: Int,
            writeEmpty: Boolean = false,
            block: Writer.() -> Unit,
        ) {
            val nested = Writer().apply(block).toByteArray()
            writeBytesField(fieldNumber, nested, writeEmpty = writeEmpty)
        }

        fun toByteArray(): ByteArray = out.toByteArray()

        private fun writeTag(
            fieldNumber: Int,
            wireType: Int,
        ) {
            writeVarint(((fieldNumber shl 3) or wireType).toLong())
        }

        private fun writeVarint(raw: Long) {
            var v = raw
            while ((v and VARINT_MASK.toLong().inv()) != 0L) {
                out.write(((v.toInt() and VARINT_MASK) or VARINT_CONT))
                v = v ushr 7
            }
            out.write(v.toInt() and VARINT_MASK)
        }
    }

    /** Reads fields sequentially from a protobuf message payload. */
    class Reader(
        private val data: ByteArray,
    ) {
        private var pos = 0

        fun hasRemaining(): Boolean = pos < data.size

        fun readTag(): Pair<Int, Int>? {
            if (!hasRemaining()) return null
            val tag = readVarint().toInt()
            val fieldNumber = tag ushr 3
            val wireType = tag and 0x07
            if (fieldNumber <= 0) throw IOException("Invalid protobuf field number: $fieldNumber")
            return fieldNumber to wireType
        }

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (pos < data.size) {
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b and VARINT_MASK).toLong() shl shift)
                if ((b and VARINT_CONT) == 0) return result
                shift += 7
                if (shift > MAX_VARINT_SHIFT) throw IOException("Protobuf varint overflow")
            }
            throw IOException("Truncated protobuf varint")
        }

        fun readBytes(): ByteArray {
            val length = readVarint().toInt()
            if (length < 0 || pos + length > data.size) {
                throw IOException("Invalid length-delimited field size: $length")
            }
            val slice = data.copyOfRange(pos, pos + length)
            pos += length
            return slice
        }

        fun readString(): String = readBytes().toString(Charsets.UTF_8)

        fun skipField(wireType: Int) {
            when (wireType) {
                WIRE_VARINT -> readVarint()
                WIRE_FIXED64 -> skipBytes(8)
                WIRE_LENGTH_DELIMITED -> readBytes()
                WIRE_FIXED32 -> skipBytes(4)
                else -> throw IOException("Unsupported protobuf wire type: $wireType")
            }
        }

        private fun skipBytes(count: Int) {
            if (pos + count > data.size) throw IOException("Truncated fixed protobuf field")
            pos += count
        }
    }

    /** Encodes a single varint-length-prefixed frame. */
    fun encodeFrame(payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(payload.size + 5)
        writeVarint(out, payload.size)
        out.write(payload)
        return out.toByteArray()
    }

    /** Writes a varint-length-prefixed frame and flushes [output]. */
    fun writeFrame(
        output: OutputStream,
        payload: ByteArray,
    ) {
        output.write(encodeFrame(payload))
        output.flush()
    }

    /**
     * Reads the next varint-length-prefixed frame from [input], or returns `null` on clean EOF
     * before the first byte of the length prefix.
     */
    fun readFrame(input: InputStream): ByteArray? {
        var length = 0
        var shift = 0
        while (true) {
            val b = input.read()
            if (b == -1) {
                if (shift == 0) return null
                throw IOException("Truncated frame length varint")
            }
            length = length or ((b and VARINT_MASK) shl shift)
            if ((b and VARINT_CONT) == 0) break
            shift += 7
            if (shift >= MAX_FRAME_VARINT_SHIFT) throw IOException("Frame length varint overflow")
        }
        if (length < 0 || length > MAX_FRAME_BYTES) {
            throw IOException("Frame length out of bounds: $length")
        }
        val buf = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buf, offset, length - offset)
            if (read == -1) throw IOException("Truncated frame payload ($offset/$length)")
            offset += read
        }
        return buf
    }

    private fun writeVarint(
        out: OutputStream,
        value: Int,
    ) {
        var v = value
        while ((v and VARINT_MASK.inv()) != 0) {
            out.write((v and VARINT_MASK) or VARINT_CONT)
            v = v ushr 7
        }
        out.write(v and VARINT_MASK)
    }
}
