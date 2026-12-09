package com.vayunmathur.things.platform

import java.util.UUID
import kotlin.math.roundToInt

/**
 * Pure-Kotlin binary codec for the open-hardware MA BIA Smart Scale BLE protocol.
 *
 * Byte-for-byte mirror of `firmware/ma-scale/src/scale_protocol.h`.
 * All multi-byte fields are unsigned little-endian.
 */
object MaScaleProtocol {
    /** Advertised GAP device name prefix (e.g. `MA-Scale-A1B2`). */
    const val NAME_PREFIX: String = "MA-Scale"

    /** Primary MA-Scale GATT service UUID. */
    val SERVICE_UUID: UUID = UUID.fromString("7d3e1001-8c4a-4b1e-9a2d-5e6f7a8b9c0d")

    /** Live & settled weight + BIA measurement characteristic (Notify). */
    val CHAR_MEASUREMENT: UUID = UUID.fromString("7d3e1002-8c4a-4b1e-9a2d-5e6f7a8b9c0d")

    /** Offline timestamped weigh-in history characteristic (Notify). */
    val CHAR_HISTORY: UUID = UUID.fromString("7d3e1003-8c4a-4b1e-9a2d-5e6f7a8b9c0d")

    /** Control characteristic: time sync, history drain/ack, tare, calibration (Write). */
    val CHAR_CONTROL: UUID = UUID.fromString("7d3e1004-8c4a-4b1e-9a2d-5e6f7a8b9c0d")

    /** Device info characteristic: versions, capabilities, battery %, history count (Read). */
    val CHAR_DEVICE_INFO: UUID = UUID.fromString("7d3e1005-8c4a-4b1e-9a2d-5e6f7a8b9c0d")

    /** Measurement/history flags bitmask. */
    const val FLAG_STABLE: Int = 0x01
    const val FLAG_HAS_BIA: Int = 0x02
    const val FLAG_HAS_SEGMENTAL: Int = 0x04
    const val FLAG_OVERLOAD: Int = 0x08
    const val FLAG_LOW_BATTERY: Int = 0x10

    /** Device info capability bitmask. */
    const val CAP_BIA_50K: Int = 0x01
    const val CAP_BIA_500K: Int = 0x02
    const val CAP_EIGHT_ELECTRODE: Int = 0x04
    const val CAP_OFFLINE_HISTORY: Int = 0x08
    const val CAP_DISPLAY: Int = 0x10

    /** Control characteristic opcodes (Phone -> Scale). */
    const val CMD_TIME_SYNC: Int = 0x01
    const val CMD_HISTORY_DRAIN: Int = 0x02
    const val CMD_HISTORY_ACK: Int = 0x03
    const val CMD_TARE: Int = 0x04
    const val CMD_CALIBRATE_KNOWN: Int = 0x05
    const val CMD_CLEAR_HISTORY: Int = 0x06

    const val HISTORY_ACK_ALL: Int = 0xFFFF
    const val HISTORY_END_INDEX: Int = 0xFF

    const val MEAS_CORE_LEN: Int = 12
    const val MEAS_SEGMENTAL_LEN: Int = 32
    const val HISTORY_LEN: Int = 16
    const val DEVICE_INFO_LEN: Int = 10

    private const val CMD_TIME_SYNC_LEN = 5
    private const val CMD_HISTORY_ACK_LEN = 3
    private const val CMD_CALIBRATE_KNOWN_LEN = 3

    private const val WEIGHT_UNITS_PER_KG = 100.0
    private const val DECI_OHM_PER_OHM = 10.0
    private const val DECI_OHM_ROUND_HALF = 5
    private const val DECI_OHM_DIVISOR = 10
    private const val MILLIS_PER_SEC = 1000L
    private const val MAX_U16 = 0xFFFF
    private const val U8_MASK = 0xFF
    private const val U8_MASK_LONG = 0xFFL
    private const val SHIFT_BYTE_1 = 8
    private const val SHIFT_BYTE_2 = 16
    private const val SHIFT_BYTE_3 = 24
    private const val BYTE_OFFSET_3 = 3

    // Measurement field offsets.
    private const val MEAS_OFF_FLAGS = 0
    private const val MEAS_OFF_SEQ = 1
    private const val MEAS_OFF_WEIGHT = 2
    private const val MEAS_OFF_R50 = 4
    private const val MEAS_OFF_R500 = 6
    private const val MEAS_OFF_TIMESTAMP = 8
    private const val MEAS_OFF_RH20 = 12
    private const val MEAS_OFF_LH20 = 14
    private const val MEAS_OFF_T20 = 16
    private const val MEAS_OFF_RF20 = 18
    private const val MEAS_OFF_LF20 = 20
    private const val MEAS_OFF_RH100 = 22
    private const val MEAS_OFF_LH100 = 24
    private const val MEAS_OFF_T100 = 26
    private const val MEAS_OFF_RF100 = 28
    private const val MEAS_OFF_LF100 = 30

    // History field offsets.
    private const val HIST_OFF_INDEX = 0
    private const val HIST_OFF_TOTAL = 1
    private const val HIST_OFF_RECORD_ID = 2
    private const val HIST_OFF_TIMESTAMP = 4
    private const val HIST_OFF_WEIGHT = 8
    private const val HIST_OFF_R50 = 10
    private const val HIST_OFF_R500 = 12
    private const val HIST_OFF_FLAGS = 14
    private const val HIST_OFF_RESERVED = 15

    // Device info field offsets.
    private const val INFO_OFF_PROTO_VER = 0
    private const val INFO_OFF_FW_MAJOR = 1
    private const val INFO_OFF_FW_MINOR = 2
    private const val INFO_OFF_FW_PATCH = 3
    private const val INFO_OFF_CAPS = 4
    private const val INFO_OFF_BATTERY = 5
    private const val INFO_OFF_HIST_COUNT = 6
    private const val INFO_OFF_CALIBRATED = 7
    private const val INFO_OFF_MAX_LOAD = 8

    /** Decoded live or settled reading from [CHAR_MEASUREMENT]. */
    data class Measurement(
        val flags: Int,
        val seq: Int,
        val weightKg: Double,
        val r50DeciOhm: Int = 0,
        val r500DeciOhm: Int = 0,
        val timestampSec: Long = 0L,
        val segmental: SegmentalImpedance? = null,
    ) {
        val isStable: Boolean get() = (flags and FLAG_STABLE) != 0
        val hasBia: Boolean get() = (flags and FLAG_HAS_BIA) != 0
        val hasSegmental: Boolean get() = (flags and FLAG_HAS_SEGMENTAL) != 0
        val isOverload: Boolean get() = (flags and FLAG_OVERLOAD) != 0
        val isLowBattery: Boolean get() = (flags and FLAG_LOW_BATTERY) != 0

        /** 50 kHz impedance rounded to whole ohms for [BodyComposition.calculate]. */
        val r50Ohms: Int get() = deciOhmToWholeOhms(r50DeciOhm)

        /** 500 kHz high-frequency impedance rounded to whole ohms. */
        val r500Ohms: Int get() = deciOhmToWholeOhms(r500DeciOhm)
    }

    /** Decoded buffered offline weigh-in from [CHAR_HISTORY]. */
    data class HistoryRecord(
        val recordIndex: Int,
        val recordTotal: Int,
        val recordId: Int,
        val timestampSec: Long,
        val weightKg: Double,
        val r50DeciOhm: Int = 0,
        val r500DeciOhm: Int = 0,
        val flags: Int = FLAG_STABLE,
    ) {
        val isEmptySentinel: Boolean get() = recordTotal == 0 || recordIndex == HISTORY_END_INDEX
        val measuredAtMillis: Long get() = timestampSec * MILLIS_PER_SEC
        val r50Ohms: Int get() = deciOhmToWholeOhms(r50DeciOhm)
        val r500Ohms: Int get() = deciOhmToWholeOhms(r500DeciOhm)
    }

    /** Decoded firmware/hardware metadata from [CHAR_DEVICE_INFO]. */
    data class DeviceInfo(
        val protocolVersion: Int,
        val fwMajor: Int,
        val fwMinor: Int,
        val fwPatch: Int,
        val capabilities: Int,
        val batteryPct: Int,
        val historyCount: Int,
        val calibrated: Boolean,
        val maxLoadKg: Int,
    )

    /** Decodes a 12-byte core or 32-byte segmental [CHAR_MEASUREMENT] notification. */
    fun decodeMeasurement(bytes: ByteArray): Measurement? {
        if (bytes.size < MEAS_CORE_LEN) return null
        val flags = bytes[MEAS_OFF_FLAGS].toInt() and U8_MASK
        val seq = bytes[MEAS_OFF_SEQ].toInt() and U8_MASK
        val weightKg = getU16Le(bytes, MEAS_OFF_WEIGHT) / WEIGHT_UNITS_PER_KG
        val r50Deci = getU16Le(bytes, MEAS_OFF_R50)
        val r500Deci = getU16Le(bytes, MEAS_OFF_R500)
        val timestampSec = getU32Le(bytes, MEAS_OFF_TIMESTAMP)
        val segmental =
            if ((flags and FLAG_HAS_SEGMENTAL) != 0) {
                if (bytes.size < MEAS_SEGMENTAL_LEN) return null
                SegmentalImpedance(
                    rh20 = getU16Le(bytes, MEAS_OFF_RH20) / DECI_OHM_PER_OHM,
                    lh20 = getU16Le(bytes, MEAS_OFF_LH20) / DECI_OHM_PER_OHM,
                    t20 = getU16Le(bytes, MEAS_OFF_T20) / DECI_OHM_PER_OHM,
                    rf20 = getU16Le(bytes, MEAS_OFF_RF20) / DECI_OHM_PER_OHM,
                    lf20 = getU16Le(bytes, MEAS_OFF_LF20) / DECI_OHM_PER_OHM,
                    rh100 = getU16Le(bytes, MEAS_OFF_RH100) / DECI_OHM_PER_OHM,
                    lh100 = getU16Le(bytes, MEAS_OFF_LH100) / DECI_OHM_PER_OHM,
                    t100 = getU16Le(bytes, MEAS_OFF_T100) / DECI_OHM_PER_OHM,
                    rf100 = getU16Le(bytes, MEAS_OFF_RF100) / DECI_OHM_PER_OHM,
                    lf100 = getU16Le(bytes, MEAS_OFF_LF100) / DECI_OHM_PER_OHM,
                )
            } else {
                null
            }
        return Measurement(
            flags = flags,
            seq = seq,
            weightKg = weightKg,
            r50DeciOhm = r50Deci,
            r500DeciOhm = r500Deci,
            timestampSec = timestampSec,
            segmental = segmental,
        )
    }

    /** Encodes a [Measurement] into the exact wire layout of `ma_scale_meas_core`/`full`. */
    fun encodeMeasurement(measurement: Measurement): ByteArray {
        val seg = measurement.segmental
        val out = ByteArray(if (seg != null) MEAS_SEGMENTAL_LEN else MEAS_CORE_LEN)
        val wireFlags = if (seg != null) measurement.flags or FLAG_HAS_SEGMENTAL else measurement.flags
        out[MEAS_OFF_FLAGS] = wireFlags.toByte()
        out[MEAS_OFF_SEQ] = measurement.seq.toByte()
        putU16Le(out, MEAS_OFF_WEIGHT, kgToWeight10g(measurement.weightKg))
        putU16Le(out, MEAS_OFF_R50, measurement.r50DeciOhm.coerceIn(0, MAX_U16))
        putU16Le(out, MEAS_OFF_R500, measurement.r500DeciOhm.coerceIn(0, MAX_U16))
        putU32Le(out, MEAS_OFF_TIMESTAMP, measurement.timestampSec)
        if (seg != null) {
            putU16Le(out, MEAS_OFF_RH20, ohmsToDeciOhm(seg.rh20))
            putU16Le(out, MEAS_OFF_LH20, ohmsToDeciOhm(seg.lh20))
            putU16Le(out, MEAS_OFF_T20, ohmsToDeciOhm(seg.t20))
            putU16Le(out, MEAS_OFF_RF20, ohmsToDeciOhm(seg.rf20))
            putU16Le(out, MEAS_OFF_LF20, ohmsToDeciOhm(seg.lf20))
            putU16Le(out, MEAS_OFF_RH100, ohmsToDeciOhm(seg.rh100))
            putU16Le(out, MEAS_OFF_LH100, ohmsToDeciOhm(seg.lh100))
            putU16Le(out, MEAS_OFF_T100, ohmsToDeciOhm(seg.t100))
            putU16Le(out, MEAS_OFF_RF100, ohmsToDeciOhm(seg.rf100))
            putU16Le(out, MEAS_OFF_LF100, ohmsToDeciOhm(seg.lf100))
        }
        return out
    }

    /** Decodes a 16-byte [CHAR_HISTORY] notification. */
    fun decodeHistory(bytes: ByteArray): HistoryRecord? {
        if (bytes.size < HISTORY_LEN) return null
        return HistoryRecord(
            recordIndex = bytes[HIST_OFF_INDEX].toInt() and U8_MASK,
            recordTotal = bytes[HIST_OFF_TOTAL].toInt() and U8_MASK,
            recordId = getU16Le(bytes, HIST_OFF_RECORD_ID),
            timestampSec = getU32Le(bytes, HIST_OFF_TIMESTAMP),
            weightKg = getU16Le(bytes, HIST_OFF_WEIGHT) / WEIGHT_UNITS_PER_KG,
            r50DeciOhm = getU16Le(bytes, HIST_OFF_R50),
            r500DeciOhm = getU16Le(bytes, HIST_OFF_R500),
            flags = bytes[HIST_OFF_FLAGS].toInt() and U8_MASK,
        )
    }

    /** Encodes a [HistoryRecord] into the 16-byte `ma_scale_history_pkt` layout. */
    fun encodeHistory(record: HistoryRecord): ByteArray {
        val out = ByteArray(HISTORY_LEN)
        out[HIST_OFF_INDEX] = record.recordIndex.toByte()
        out[HIST_OFF_TOTAL] = record.recordTotal.toByte()
        putU16Le(out, HIST_OFF_RECORD_ID, record.recordId)
        putU32Le(out, HIST_OFF_TIMESTAMP, record.timestampSec)
        putU16Le(out, HIST_OFF_WEIGHT, kgToWeight10g(record.weightKg))
        putU16Le(out, HIST_OFF_R50, record.r50DeciOhm.coerceIn(0, MAX_U16))
        putU16Le(out, HIST_OFF_R500, record.r500DeciOhm.coerceIn(0, MAX_U16))
        out[HIST_OFF_FLAGS] = record.flags.toByte()
        out[HIST_OFF_RESERVED] = 0
        return out
    }

    /** Decodes a 10-byte [CHAR_DEVICE_INFO] read payload. */
    fun decodeDeviceInfo(bytes: ByteArray): DeviceInfo? {
        if (bytes.size < DEVICE_INFO_LEN) return null
        return DeviceInfo(
            protocolVersion = bytes[INFO_OFF_PROTO_VER].toInt() and U8_MASK,
            fwMajor = bytes[INFO_OFF_FW_MAJOR].toInt() and U8_MASK,
            fwMinor = bytes[INFO_OFF_FW_MINOR].toInt() and U8_MASK,
            fwPatch = bytes[INFO_OFF_FW_PATCH].toInt() and U8_MASK,
            capabilities = bytes[INFO_OFF_CAPS].toInt() and U8_MASK,
            batteryPct = bytes[INFO_OFF_BATTERY].toInt() and U8_MASK,
            historyCount = bytes[INFO_OFF_HIST_COUNT].toInt() and U8_MASK,
            calibrated = (bytes[INFO_OFF_CALIBRATED].toInt() and U8_MASK) != 0,
            maxLoadKg = getU16Le(bytes, INFO_OFF_MAX_LOAD),
        )
    }

    /** Encodes a [DeviceInfo] into the 10-byte `ma_scale_device_info_pkt` layout. */
    fun encodeDeviceInfo(info: DeviceInfo): ByteArray {
        val out = ByteArray(DEVICE_INFO_LEN)
        out[INFO_OFF_PROTO_VER] = info.protocolVersion.toByte()
        out[INFO_OFF_FW_MAJOR] = info.fwMajor.toByte()
        out[INFO_OFF_FW_MINOR] = info.fwMinor.toByte()
        out[INFO_OFF_FW_PATCH] = info.fwPatch.toByte()
        out[INFO_OFF_CAPS] = info.capabilities.toByte()
        out[INFO_OFF_BATTERY] = info.batteryPct.toByte()
        out[INFO_OFF_HIST_COUNT] = info.historyCount.toByte()
        out[INFO_OFF_CALIBRATED] = if (info.calibrated) 1 else 0
        putU16Le(out, INFO_OFF_MAX_LOAD, info.maxLoadKg)
        return out
    }

    /** Builds a 5-byte `CMD_TIME_SYNC` command from Unix epoch milliseconds. */
    fun buildTimeSync(epochMillis: Long): ByteArray {
        val out = ByteArray(CMD_TIME_SYNC_LEN)
        out[0] = CMD_TIME_SYNC.toByte()
        val unixSec = (epochMillis / MILLIS_PER_SEC).coerceAtLeast(0L)
        putU32Le(out, 1, unixSec)
        return out
    }

    /** Builds a 1-byte `CMD_HISTORY_DRAIN` command. */
    fun buildHistoryDrain(): ByteArray = byteArrayOf(CMD_HISTORY_DRAIN.toByte())

    /** Builds a 3-byte `CMD_HISTORY_ACK` command acknowledging records up to [lastRecordId]. */
    fun buildHistoryAck(lastRecordId: Int): ByteArray {
        val out = ByteArray(CMD_HISTORY_ACK_LEN)
        out[0] = CMD_HISTORY_ACK.toByte()
        putU16Le(out, 1, lastRecordId)
        return out
    }

    /** Builds a 1-byte `CMD_TARE` command. */
    fun buildTare(): ByteArray = byteArrayOf(CMD_TARE.toByte())

    /** Builds a 3-byte `CMD_CALIBRATE_KNOWN` command for a known calibration weight in kg. */
    fun buildCalibrateKnown(knownWeightKg: Double): ByteArray {
        val out = ByteArray(CMD_CALIBRATE_KNOWN_LEN)
        out[0] = CMD_CALIBRATE_KNOWN.toByte()
        putU16Le(out, 1, kgToWeight10g(knownWeightKg))
        return out
    }

    /** Builds a 1-byte `CMD_CLEAR_HISTORY` command. */
    fun buildClearHistory(): ByteArray = byteArrayOf(CMD_CLEAR_HISTORY.toByte())

    private fun deciOhmToWholeOhms(deciOhm: Int): Int =
        if (deciOhm <= 0) 0 else (deciOhm + DECI_OHM_ROUND_HALF) / DECI_OHM_DIVISOR

    private fun kgToWeight10g(kg: Double): Int = (kg * WEIGHT_UNITS_PER_KG).roundToInt().coerceIn(0, MAX_U16)

    private fun ohmsToDeciOhm(ohms: Double): Int = (ohms * DECI_OHM_PER_OHM).roundToInt().coerceIn(0, MAX_U16)

    private fun getU16Le(
        buf: ByteArray,
        offset: Int,
    ): Int =
        (buf[offset].toInt() and U8_MASK) or
            ((buf[offset + 1].toInt() and U8_MASK) shl SHIFT_BYTE_1)

    private fun getU32Le(
        buf: ByteArray,
        offset: Int,
    ): Long =
        (buf[offset].toLong() and U8_MASK_LONG) or
            ((buf[offset + 1].toLong() and U8_MASK_LONG) shl SHIFT_BYTE_1) or
            ((buf[offset + 2].toLong() and U8_MASK_LONG) shl SHIFT_BYTE_2) or
            ((buf[offset + BYTE_OFFSET_3].toLong() and U8_MASK_LONG) shl SHIFT_BYTE_3)

    private fun putU16Le(
        buf: ByteArray,
        offset: Int,
        value: Int,
    ) {
        buf[offset] = (value and U8_MASK).toByte()
        buf[offset + 1] = ((value shr SHIFT_BYTE_1) and U8_MASK).toByte()
    }

    private fun putU32Le(
        buf: ByteArray,
        offset: Int,
        value: Long,
    ) {
        buf[offset] = (value and U8_MASK_LONG).toByte()
        buf[offset + 1] = ((value shr SHIFT_BYTE_1) and U8_MASK_LONG).toByte()
        buf[offset + 2] = ((value shr SHIFT_BYTE_2) and U8_MASK_LONG).toByte()
        buf[offset + BYTE_OFFSET_3] = ((value shr SHIFT_BYTE_3) and U8_MASK_LONG).toByte()
    }
}
