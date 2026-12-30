package com.vayunmathur.appstore.data.play

import java.io.ByteArrayOutputStream
import java.io.IOException

/** Protobuf wire-format constants shared by [ProtoWriter] and [ProtoReader]. */
object ProtoWire {
    const val VARINT = 0
    const val FIXED64 = 1
    const val LEN = 2
    const val START_GROUP = 3
    const val END_GROUP = 4
    const val FIXED32 = 5
    const val MAX_RECURSION_DEPTH = 32
}

/**
 * Lightweight pure-Kotlin protobuf wire encoder supporting varints, fixed32/64, length-delimited
 * fields, nested messages, and proto2 groups.
 */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    /** Writes a varint field (wire type 0). */
    fun writeVarint(
        field: Int,
        value: Long,
    ) {
        writeTag(field, ProtoWire.VARINT)
        writeRawVarint64(value)
    }

    /** Writes an `int32` varint field (wire type 0). */
    fun writeInt32(
        field: Int,
        value: Int,
    ) {
        writeVarint(field, value.toLong())
    }

    /** Writes a `bool` varint field (wire type 0). */
    fun writeBool(
        field: Int,
        value: Boolean,
    ) {
        writeVarint(field, if (value) 1L else 0L)
    }

    /** Writes a little-endian 64-bit fixed field (wire type 1). */
    fun writeFixed64(
        field: Int,
        value: Long,
    ) {
        writeTag(field, ProtoWire.FIXED64)
        for (shift in 0 until FIXED64_BYTES) {
            out.write(((value ushr (shift * BITS_PER_BYTE)) and BYTE_MASK_LONG).toInt())
        }
    }

    /** Writes a little-endian 32-bit fixed field (wire type 5). */
    fun writeFixed32(
        field: Int,
        value: Int,
    ) {
        writeTag(field, ProtoWire.FIXED32)
        for (shift in 0 until FIXED32_BYTES) {
            out.write((value ushr (shift * BITS_PER_BYTE)) and BYTE_MASK)
        }
    }

    /** Writes an IEEE-754 float as a little-endian fixed32 field (wire type 5). */
    fun writeFloat(
        field: Int,
        value: Float,
    ) {
        writeFixed32(field, java.lang.Float.floatToRawIntBits(value))
    }

    /** Writes a length-delimited byte array field (wire type 2). */
    fun writeBytes(
        field: Int,
        value: ByteArray,
    ) {
        writeTag(field, ProtoWire.LEN)
        writeRawVarint64(value.size.toLong())
        out.write(value)
    }

    /** Writes a UTF-8 length-delimited string field (wire type 2). */
    fun writeString(
        field: Int,
        value: String,
    ) {
        writeBytes(field, value.toByteArray(Charsets.UTF_8))
    }

    /** Encodes a nested protobuf message into a length-delimited field (wire type 2). */
    fun writeMessage(
        field: Int,
        block: ProtoWriter.() -> Unit,
    ) {
        val nested = ProtoWriter()
        nested.block()
        writeBytes(field, nested.toByteArray())
    }

    /** Writes a proto2 group delimited by START_GROUP (3) and END_GROUP (4) tags. */
    fun writeGroup(
        field: Int,
        block: ProtoWriter.() -> Unit,
    ) {
        writeTag(field, ProtoWire.START_GROUP)
        block()
        writeTag(field, ProtoWire.END_GROUP)
    }

    /** Returns the encoded wire bytes. */
    fun toByteArray(): ByteArray = out.toByteArray()

    private fun writeTag(
        field: Int,
        wireType: Int,
    ) {
        require(field > 0) { "Protobuf field number must be positive: $field" }
        writeRawVarint64((field.toLong() shl TAG_TYPE_BITS) or wireType.toLong())
    }

    private fun writeRawVarint64(initial: Long) {
        var value = initial
        while (true) {
            if ((value and VARINT_DATA_MASK_INV) == 0L) {
                out.write(value.toInt())
                return
            }
            out.write(((value.toInt() and VARINT_DATA_MASK) or VARINT_CONTINUATION_BIT))
            value = value ushr VARINT_SHIFT
        }
    }

    private companion object {
        const val TAG_TYPE_BITS = 3
        const val BITS_PER_BYTE = 8
        const val FIXED32_BYTES = 4
        const val FIXED64_BYTES = 8
        const val BYTE_MASK = 0xFF
        const val BYTE_MASK_LONG = 0xFFL
        const val VARINT_DATA_MASK = 0x7F
        const val VARINT_DATA_MASK_INV = -0x80L
        const val VARINT_CONTINUATION_BIT = 0x80
        const val VARINT_SHIFT = 7
    }
}

/**
 * Lightweight bounds-checked pure-Kotlin protobuf wire decoder.
 * Rejects truncated varints, negative/out-of-bounds lengths, invalid tags, unmatched groups,
 * and excessive nesting depth with [IOException] rather than throwing unchecked errors or OOMing.
 */
class ProtoReader private constructor(
    private val bytes: ByteArray,
    offset: Int,
    private val limit: Int,
    private val depth: Int,
    private val endGroupField: Int,
) {
    /** Creates a reader over `bytes[offset until limit]`. */
    constructor(
        bytes: ByteArray,
        offset: Int = 0,
        limit: Int = bytes.size,
    ) : this(bytes, offset, limit, depth = 0, endGroupField = 0)

    private var pos: Int = offset
    private var groupClosed: Boolean = false

    init {
        if (offset < 0 || limit < offset || limit > bytes.size) {
            badWire("Invalid protobuf slice: offset=$offset limit=$limit size=${bytes.size}")
        }
        if (depth > ProtoWire.MAX_RECURSION_DEPTH) {
            badWire("Protobuf nesting exceeds maximum depth ${ProtoWire.MAX_RECURSION_DEPTH}")
        }
    }

    /** Iterates every field in the current message or group slice, invoking [block] per tag. */
    fun forEachField(block: (fieldNumber: Int, wireType: Int) -> Unit) {
        while (pos < limit) {
            val tag = readVarint64()
            val fieldLong = tag ushr TAG_TYPE_BITS
            if (fieldLong <= 0L || fieldLong > Int.MAX_VALUE.toLong()) {
                badWire("Invalid protobuf field number: $fieldLong")
            }
            val fieldNumber = fieldLong.toInt()
            val wireType = (tag and WIRE_TYPE_MASK).toInt()
            if (wireType == ProtoWire.END_GROUP) {
                if (endGroupField != 0 && fieldNumber == endGroupField) {
                    groupClosed = true
                    return
                }
                badWire("Unexpected END_GROUP for field $fieldNumber")
            }
            if (wireType > ProtoWire.FIXED32) {
                badWire("Unsupported protobuf wire type: $wireType")
            }
            block(fieldNumber, wireType)
        }
        if (endGroupField != 0 && !groupClosed) {
            badWire("Truncated protobuf group: missing END_GROUP for field $endGroupField")
        }
    }

    /** Reads an unsigned/two's-complement 64-bit varint (at most 10 bytes). */
    fun readVarint64(): Long {
        var result = 0L
        var shift = 0
        while (shift <= MAX_VARINT_SHIFT) {
            if (pos >= limit) badWire("Truncated varint")
            val b = bytes[pos++].toInt() and BYTE_MASK
            result = result or ((b and VARINT_DATA_MASK).toLong() shl shift)
            if ((b and VARINT_CONTINUATION_BIT) == 0) {
                return result
            }
            shift += VARINT_SHIFT
        }
        badWire("Malformed varint exceeds 10 bytes")
    }

    /** Reads a 32-bit varint. */
    fun readVarint32(): Int = readVarint64().toInt()

    /** Reads a boolean varint (non-zero is true). */
    fun readBool(): Boolean = readVarint64() != 0L

    /** Reads an 8-byte little-endian fixed64 value. */
    fun readFixed64(): Long {
        ensureRemaining(FIXED64_BYTES)
        var result = 0L
        for (i in 0 until FIXED64_BYTES) {
            val byteVal = (bytes[pos++].toInt() and BYTE_MASK).toLong()
            result = result or (byteVal shl (i * BITS_PER_BYTE))
        }
        return result
    }

    /** Reads a 4-byte little-endian fixed32 value. */
    fun readFixed32(): Int {
        ensureRemaining(FIXED32_BYTES)
        var result = 0
        for (i in 0 until FIXED32_BYTES) {
            val byteVal = bytes[pos++].toInt() and BYTE_MASK
            result = result or (byteVal shl (i * BITS_PER_BYTE))
        }
        return result
    }

    /** Reads an IEEE-754 float from a fixed32 field. */
    fun readFloat(): Float = java.lang.Float.intBitsToFloat(readFixed32())

    /** Reads a length-delimited byte slice as a newly allocated [ByteArray]. */
    fun readBytes(): ByteArray {
        val len = readLength()
        val slice = bytes.copyOfRange(pos, pos + len)
        pos += len
        return slice
    }

    /** Reads a length-delimited UTF-8 string. */
    fun readString(): String {
        val len = readLength()
        val str = String(bytes, pos, len, Charsets.UTF_8)
        pos += len
        return str
    }

    /** Reads a length-delimited nested message using a bounded sub-reader. */
    fun readMessage(block: ProtoReader.() -> Unit) {
        val len = readLength()
        val sub = ProtoReader(bytes, pos, pos + len, depth + 1, endGroupField = 0)
        pos += len
        sub.block()
    }

    /** Reads a proto2 group up to its matching END_GROUP tag for [groupFieldNumber]. */
    fun readGroup(
        groupFieldNumber: Int,
        block: ProtoReader.() -> Unit,
    ) {
        val sub = ProtoReader(bytes, pos, limit, depth + 1, endGroupField = groupFieldNumber)
        sub.block()
        if (!sub.groupClosed) {
            sub.forEachField { nestedField, nestedWire ->
                sub.skipField(nestedField, nestedWire)
            }
        }
        pos = sub.pos
    }

    /** Skips one field value matching [wireType], including recursively skipping proto2 groups. */
    fun skipField(
        fieldNumber: Int,
        wireType: Int,
    ) {
        when (wireType) {
            ProtoWire.VARINT -> readVarint64()
            ProtoWire.FIXED64 -> skipBytes(FIXED64_BYTES)
            ProtoWire.LEN -> skipBytes(readLength())
            ProtoWire.START_GROUP ->
                readGroup(fieldNumber) {
                    forEachField { nestedField, nestedWire ->
                        skipField(nestedField, nestedWire)
                    }
                }
            ProtoWire.FIXED32 -> skipBytes(FIXED32_BYTES)
            else -> badWire("Cannot skip protobuf wire type: $wireType")
        }
    }

    private fun readLength(): Int {
        val raw = readVarint64()
        if (raw < 0L || raw > (limit - pos).toLong()) {
            badWire("Invalid length-delimited size: $raw (remaining=${limit - pos})")
        }
        return raw.toInt()
    }

    private fun skipBytes(count: Int) {
        ensureRemaining(count)
        pos += count
    }

    private fun ensureRemaining(count: Int) {
        if (count < 0 || limit - pos < count) {
            badWire("Truncated protobuf field: need $count bytes, remaining=${limit - pos}")
        }
    }

    private fun badWire(message: String): Nothing = throw IOException(message)

    private companion object {
        const val TAG_TYPE_BITS = 3
        const val WIRE_TYPE_MASK = 0x7L
        const val BITS_PER_BYTE = 8
        const val FIXED32_BYTES = 4
        const val FIXED64_BYTES = 8
        const val BYTE_MASK = 0xFF
        const val VARINT_DATA_MASK = 0x7F
        const val VARINT_CONTINUATION_BIT = 0x80
        const val VARINT_SHIFT = 7
        const val MAX_VARINT_SHIFT = 63
    }
}
