package com.vayunmathur.watch.domain.bootstrap

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/**
 * Pure ADB wire protocol (AOSP system/adb/protocol.txt): 24-byte little-endian
 * headers followed by an optional payload. No Android types, so the framing,
 * checksum and handshake sequencing are unit-testable on the JVM.
 */
object AdbProtocol {
    const val SYNC = 0x434e5953
    const val CNXN = 0x4e584e43
    const val OPEN = 0x4e45504f
    const val OKAY = 0x59414b4f
    const val CLSE = 0x45534c43
    const val WRTE = 0x45545257
    const val AUTH = 0x48545541
    const val STLS = 0x534c5453

    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3

    const val VERSION_MIN = 0x01000000
    const val VERSION = 0x01000001
    const val STLS_VERSION = 0x01000000
    const val MAX_PAYLOAD = 256 * 1024
    const val SYNC_DATA_MAX = 64 * 1024

    const val HEADER_BYTES = 24

    fun checksum(payload: ByteArray): Int {
        var sum = 0
        for (byte in payload) sum += byte.toInt() and 0xff
        return sum
    }

    /** One ADB protocol message (header fields plus payload). */
    class Message(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val payload: ByteArray = ByteArray(0),
    ) {
        fun writeTo(out: OutputStream) {
            val header = ByteArray(HEADER_BYTES)
            putInt(header, 0, command)
            putInt(header, 4, arg0)
            putInt(header, 8, arg1)
            putInt(header, 12, payload.size)
            putInt(header, 16, checksum(payload))
            putInt(header, 20, command.inv())
            out.write(header)
            if (payload.isNotEmpty()) out.write(payload)
            out.flush()
        }

        /** Message framing helpers. */
        companion object {
            fun readFrom(
                input: InputStream,
                skipChecksum: Boolean = false,
            ): Message {
                val header = ByteArray(HEADER_BYTES)
                readExactly(input, header)
                val command = getInt(header, 0)
                val magic = getInt(header, 20)
                require(magic == command.inv()) { "ADB header magic mismatch" }
                val arg0 = getInt(header, 4)
                val length = getInt(header, 12)
                require(length in 0..(4 * MAX_PAYLOAD)) { "ADB payload length out of range: $length" }
                val payload = ByteArray(length)
                if (length > 0) readExactly(input, payload)
                val mustVerifyChecksum = !skipChecksum || (command == CNXN && arg0 <= VERSION_MIN)
                if (mustVerifyChecksum && length > 0) {
                    require(checksum(payload) == getInt(header, 16)) { "ADB payload checksum mismatch" }
                }
                return Message(command, arg0, getInt(header, 8), payload)
            }

            private fun readExactly(
                input: InputStream,
                buffer: ByteArray,
            ) {
                var offset = 0
                while (offset < buffer.size) {
                    val read = input.read(buffer, offset, buffer.size - offset)
                    if (read < 0) throw EOFException("ADB stream closed")
                    offset += read
                }
            }

            private fun putInt(
                buffer: ByteArray,
                offset: Int,
                value: Int,
            ) {
                buffer[offset] = value.toByte()
                buffer[offset + 1] = (value ushr 8).toByte()
                buffer[offset + 2] = (value ushr 16).toByte()
                buffer[offset + 3] = (value ushr 24).toByte()
            }

            private fun getInt(
                buffer: ByteArray,
                offset: Int,
            ): Int =
                (buffer[offset].toInt() and 0xff) or
                    ((buffer[offset + 1].toInt() and 0xff) shl 8) or
                    ((buffer[offset + 2].toInt() and 0xff) shl 16) or
                    ((buffer[offset + 3].toInt() and 0xff) shl 24)
        }
    }
}
