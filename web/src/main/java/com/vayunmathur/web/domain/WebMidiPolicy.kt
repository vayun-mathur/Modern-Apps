package com.vayunmathur.web.domain

import kotlinx.serialization.Serializable

/** Pure immutable snapshot of a W3C Web MIDI input or output port. */
@Serializable
data class WebMidiPortInfo(
    val id: String,
    val manufacturer: String = "",
    val name: String = "",
    val version: String = "",
    val type: String, // "input" or "output"
    val state: String = "connected", // "connected" or "disconnected"
    val connection: String = "closed", // "open", "closed", or "pending"
)

/**
 * Pure W3C Web MIDI message validation and SysEx enforcement helpers.
 */
object WebMidiPolicy {

    const val STATUS_SYSEX_START = 0xF0
    const val STATUS_SYSEX_END = 0xF7
    const val STATUS_REALTIME_MIN = 0xF8

    /** Builds a deterministic port identifier from Android MIDI device ID, direction, and port number. */
    fun buildPortId(deviceId: Int, type: String, portNumber: Int): String =
        "$type:$deviceId:$portNumber"

    /**
     * Returns `true` if [data] contains a System Exclusive start (`0xF0`) or end (`0xF7`) status byte.
     */
    fun isSysExMessage(data: ByteArray): Boolean =
        data.any { b ->
            val u = b.toInt() and 0xFF
            u == STATUS_SYSEX_START || u == STATUS_SYSEX_END
        }

    /**
     * Validates an outgoing MIDI message per W3C Web MIDI §6.2 (`MIDIOutput.send()`).
     * Returns a `DOMException` / JS error name on failure, or `null` if the message is valid.
     */
    fun validateOutgoingMessage(data: ByteArray, sysexEnabled: Boolean): String? {
        if (data.isEmpty()) return "TypeError"
        val first = data[0].toInt() and 0xFF
        // Running status is disallowed by W3C Web MIDI: byte 0 must be a status byte (>= 0x80).
        if (first < 0x80) return "TypeError"
        if (!sysexEnabled && isSysExMessage(data)) return "InvalidAccessError"
        if (first == STATUS_SYSEX_START) {
            val last = data.last().toInt() and 0xFF
            if (last != STATUS_SYSEX_END) return "TypeError"
            // Inside SysEx, only 7-bit data bytes (0x00..0x7F) or System Real-Time (>= 0xF8) may appear.
            for (i in 1 until data.size - 1) {
                val b = data[i].toInt() and 0xFF
                if (b >= 0x80 && b < STATUS_REALTIME_MIN) return "TypeError"
            }
        }
        return null
    }
}
