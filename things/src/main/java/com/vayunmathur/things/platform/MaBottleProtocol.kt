package com.vayunmathur.things.platform

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothStatusCodes
import android.os.Build
import com.vayunmathur.library.log.Log
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Decoded live telemetry snapshot from an MA Smart Water Bottle (`char 7d3e2002-...`).
 * Mirrors `struct ma_bottle_telemetry` in `firmware/ma-bottle/src/bottle_protocol.h`.
 */
data class MaBottleTelemetry(
    val version: Int,
    val flags: Int,
    val volumeMl: Int,
    val capacityMl: Int,
    val tempDeciC: Int?,
    val tdsPpm: Int?,
    val batteryPct: Int,
    val pendingLogs: Int,
    val distanceMm: Int?,
) {
    val charging: Boolean get() = (flags and MaBottleProtocol.FLAG_CHARGING) != 0
    val tdsValid: Boolean get() = (flags and MaBottleProtocol.FLAG_TDS_VALID) != 0
    val tempValid: Boolean get() = (flags and MaBottleProtocol.FLAG_TEMP_VALID) != 0
    val tofValid: Boolean get() = (flags and MaBottleProtocol.FLAG_TOF_VALID) != 0
    val timeSynced: Boolean get() = (flags and MaBottleProtocol.FLAG_TIME_SYNC) != 0
    val upright: Boolean get() = (flags and MaBottleProtocol.FLAG_UPRIGHT) != 0

    /** Rounded whole-degree Celsius temperature for [BottleStatus], or null when invalid. */
    val tempC: Int? get() = tempDeciC?.let { (it / DECI_SCALE).roundToInt() }

    /** Fill level percentage (0..100) derived from calibrated capacity, or null when invalid. */
    val volumePct: Int?
        get() =
            if (tofValid && capacityMl > 0) {
                ((volumeMl.toFloat() / capacityMl.toFloat()) * PERCENT_SCALE)
                    .roundToInt()
                    .coerceIn(0, PERCENT_SCALE)
            } else {
                null
            }

    /** Convert into the shared [BottleStatus] consumed by [DeviceController]. */
    fun toBottleStatus(): BottleStatus =
        BottleStatus(
            tempC = tempC,
            tds = tdsPpm,
            batteryPct = batteryPct.coerceIn(0, PERCENT_SCALE),
            charging = charging,
            volumePct = volumePct,
        )
}

/**
 * Decoded offline sip or refill record from an MA Smart Water Bottle (`char 7d3e2003-...`).
 * Mirrors `struct ma_bottle_sip_record` in `firmware/ma-bottle/src/bottle_protocol.h`.
 */
data class MaBottleSipRecord(
    val version: Int,
    val flags: Int,
    val seq: Int,
    val timestampSeconds: Long,
    val amountMl: Int,
    val tempDeciC: Int?,
    val tdsPpm: Int?,
    val remainingMl: Int,
) {
    val tempValid: Boolean get() = (flags and MaBottleProtocol.SIP_FLAG_TEMP_VALID) != 0
    val tdsValid: Boolean get() = (flags and MaBottleProtocol.SIP_FLAG_TDS_VALID) != 0
    val timeValid: Boolean get() = (flags and MaBottleProtocol.SIP_FLAG_TIME_VALID) != 0
    val isRefill: Boolean get() = (flags and MaBottleProtocol.SIP_FLAG_IS_REFILL) != 0

    /** Rounded whole-degree Celsius temperature at sip time, or null when invalid. */
    val tempC: Int? get() = tempDeciC?.let { (it / DECI_SCALE).roundToInt() }

    /**
     * Convert a real sip record into a [HydrationReading] for Health Connect.
     * Refill events and zero-volume records return null so refills are never logged as drinking.
     */
    fun toHydrationReading(fallbackEpochMillis: Long): HydrationReading? {
        if (isRefill || amountMl <= 0) return null
        val epochMs = if (timeValid) timestampSeconds * MA_MILLIS_PER_SECOND else fallbackEpochMillis
        return HydrationReading(
            amountMl = amountMl,
            epochMillis = epochMs,
            tds = tdsPpm,
            tempC = tempC,
        )
    }
}

/**
 * Pure Kotlin binary wire codec for the open-hardware MA Smart Water Bottle BLE GATT service.
 * Mirrors `firmware/ma-bottle/src/bottle_protocol.h` byte-for-byte (all multi-byte fields LE).
 */
object MaBottleProtocol {
    const val NAME_PREFIX = "MA-Bottle-"
    const val PROTO_VERSION = 0x01

    val SERVICE_UUID: UUID = UUID.fromString("7d3e2001-8c4a-4b1e-9a2d-5e6f7a8b9c0d")
    val TELEMETRY_CHAR_UUID: UUID = UUID.fromString("7d3e2002-8c4a-4b1e-9a2d-5e6f7a8b9c0d")
    val SIP_LOG_CHAR_UUID: UUID = UUID.fromString("7d3e2003-8c4a-4b1e-9a2d-5e6f7a8b9c0d")
    val CONTROL_CHAR_UUID: UUID = UUID.fromString("7d3e2004-8c4a-4b1e-9a2d-5e6f7a8b9c0d")

    const val TELEMETRY_LEN = 14
    const val SIP_RECORD_LEN = 16

    const val TEMP_INVALID = -32768 // 0x8000 (int16_t min)
    const val TDS_INVALID = 0xFFFF
    const val DIST_INVALID = 0xFFFF

    // Telemetry flags (char 2002, byte 1)
    const val FLAG_CHARGING = 1 shl 0
    const val FLAG_TDS_VALID = 1 shl 1
    const val FLAG_TEMP_VALID = 1 shl 2
    const val FLAG_TOF_VALID = 1 shl 3
    const val FLAG_TIME_SYNC = 1 shl 4
    const val FLAG_UPRIGHT = 1 shl 5

    // Offline sip-log flags (char 2003, byte 1)
    const val SIP_FLAG_TEMP_VALID = 1 shl 0
    const val SIP_FLAG_TDS_VALID = 1 shl 1
    const val SIP_FLAG_TIME_VALID = 1 shl 2
    const val SIP_FLAG_IS_REFILL = 1 shl 3

    // Control opcodes (char 2004, byte 0)
    const val CMD_TIME_SYNC = 0x01
    const val CMD_REQUEST_LOGS = 0x02
    const val CMD_DRAIN_ACK = 0x03
    const val CMD_CALIBRATE = 0x04
    const val CMD_CAPTURE_CAL = 0x05
    const val CMD_REQUEST_TELEMETRY = 0x06
    const val CMD_SET_REMINDER = 0x07

    const val CAL_TARGET_EMPTY = 0x00
    const val CAL_TARGET_FULL = 0x01

    private const val TELEMETRY_VOLUME_OFF = 2
    private const val TELEMETRY_CAPACITY_OFF = 4
    private const val TELEMETRY_TEMP_OFF = 6
    private const val TELEMETRY_TDS_OFF = 8
    private const val TELEMETRY_BATTERY_OFF = 10
    private const val TELEMETRY_PENDING_OFF = 11
    private const val TELEMETRY_DIST_OFF = 12

    private const val SIP_SEQ_OFF = 2
    private const val SIP_TIMESTAMP_OFF = 4
    private const val SIP_AMOUNT_OFF = 8
    private const val SIP_TEMP_OFF = 10
    private const val SIP_TDS_OFF = 12
    private const val SIP_REMAINING_OFF = 14

    private const val CMD_TIME_SYNC_LEN = 5
    private const val CMD_DRAIN_ACK_LEN = 3
    private const val CMD_CALIBRATE_LEN = 9
    private const val CMD_CAPTURE_CAL_LEN = 2
    private const val CMD_SET_REMINDER_LEN = 4

    private const val CAL_EMPTY_OFF = 1
    private const val CAL_FULL_OFF = 3
    private const val CAL_CAP_OFF = 5
    private const val CAL_DIAM_OFF = 7
    private const val REMINDER_INTERVAL_OFF = 2

    private const val SHIFT_BYTE_1 = 8
    private const val SHIFT_BYTE_2 = 16
    private const val SHIFT_BYTE_3 = 24
    private const val BYTE_OFFSET_3 = 3
    private const val WORD_MASK = 0xFFFF
    private const val U32_MASK = 0xFFFFFFFFL

    /** Returns true when a BLE advertisement matches an MA Smart Water Bottle. */
    fun matchesAdvertisement(
        name: String?,
        serviceUuids: List<UUID>?,
    ): Boolean {
        val nameMatch =
            name?.startsWith(NAME_PREFIX, ignoreCase = true) == true ||
                name.equals("MA-Bottle", ignoreCase = true)
        val uuidMatch = serviceUuids?.any { it == SERVICE_UUID } == true
        return nameMatch || uuidMatch
    }

    /** Decode a 14-byte live telemetry frame from characteristic `2002`. */
    fun decodeTelemetry(bytes: ByteArray): MaBottleTelemetry? {
        if (bytes.size < TELEMETRY_LEN) return null
        val version = bytes[0].toInt() and BYTE_MASK
        if (version != PROTO_VERSION) return null
        val flags = bytes[1].toInt() and BYTE_MASK
        val rawTemp = leI16(bytes, TELEMETRY_TEMP_OFF)
        val rawTds = leU16(bytes, TELEMETRY_TDS_OFF)
        val rawDist = leU16(bytes, TELEMETRY_DIST_OFF)
        val tempValid = (flags and FLAG_TEMP_VALID) != 0 && rawTemp != TEMP_INVALID
        val tdsValid = (flags and FLAG_TDS_VALID) != 0 && rawTds != TDS_INVALID
        val distValid = (flags and FLAG_TOF_VALID) != 0 && rawDist != DIST_INVALID
        return MaBottleTelemetry(
            version = version,
            flags = flags,
            volumeMl = leU16(bytes, TELEMETRY_VOLUME_OFF),
            capacityMl = leU16(bytes, TELEMETRY_CAPACITY_OFF),
            tempDeciC = if (tempValid) rawTemp else null,
            tdsPpm = if (tdsValid) rawTds else null,
            batteryPct = bytes[TELEMETRY_BATTERY_OFF].toInt() and BYTE_MASK,
            pendingLogs = bytes[TELEMETRY_PENDING_OFF].toInt() and BYTE_MASK,
            distanceMm = if (distValid) rawDist else null,
        )
    }

    /** Encode a [MaBottleTelemetry] frame into the exact 14-byte little-endian wire layout. */
    fun encodeTelemetry(telemetry: MaBottleTelemetry): ByteArray {
        val out = ByteArray(TELEMETRY_LEN)
        out[0] = telemetry.version.toByte()
        out[1] = telemetry.flags.toByte()
        putLe16(out, TELEMETRY_VOLUME_OFF, telemetry.volumeMl)
        putLe16(out, TELEMETRY_CAPACITY_OFF, telemetry.capacityMl)
        putLe16(out, TELEMETRY_TEMP_OFF, telemetry.tempDeciC ?: TEMP_INVALID)
        putLe16(out, TELEMETRY_TDS_OFF, telemetry.tdsPpm ?: TDS_INVALID)
        out[TELEMETRY_BATTERY_OFF] = telemetry.batteryPct.toByte()
        out[TELEMETRY_PENDING_OFF] = telemetry.pendingLogs.toByte()
        putLe16(out, TELEMETRY_DIST_OFF, telemetry.distanceMm ?: DIST_INVALID)
        return out
    }

    /** Decode a 16-byte offline sip-log record from characteristic `2003`. */
    fun decodeSipRecord(bytes: ByteArray): MaBottleSipRecord? {
        if (bytes.size < SIP_RECORD_LEN) return null
        val version = bytes[0].toInt() and BYTE_MASK
        if (version != PROTO_VERSION) return null
        val flags = bytes[1].toInt() and BYTE_MASK
        val rawTemp = leI16(bytes, SIP_TEMP_OFF)
        val rawTds = leU16(bytes, SIP_TDS_OFF)
        val tempValid = (flags and SIP_FLAG_TEMP_VALID) != 0 && rawTemp != TEMP_INVALID
        val tdsValid = (flags and SIP_FLAG_TDS_VALID) != 0 && rawTds != TDS_INVALID
        return MaBottleSipRecord(
            version = version,
            flags = flags,
            seq = leU16(bytes, SIP_SEQ_OFF),
            timestampSeconds = leU32(bytes, SIP_TIMESTAMP_OFF),
            amountMl = leU16(bytes, SIP_AMOUNT_OFF),
            tempDeciC = if (tempValid) rawTemp else null,
            tdsPpm = if (tdsValid) rawTds else null,
            remainingMl = leU16(bytes, SIP_REMAINING_OFF),
        )
    }

    /** Encode a [MaBottleSipRecord] into the exact 16-byte little-endian wire layout. */
    fun encodeSipRecord(record: MaBottleSipRecord): ByteArray {
        val out = ByteArray(SIP_RECORD_LEN)
        out[0] = record.version.toByte()
        out[1] = record.flags.toByte()
        putLe16(out, SIP_SEQ_OFF, record.seq)
        putLe32(out, SIP_TIMESTAMP_OFF, record.timestampSeconds)
        putLe16(out, SIP_AMOUNT_OFF, record.amountMl)
        putLe16(out, SIP_TEMP_OFF, record.tempDeciC ?: TEMP_INVALID)
        putLe16(out, SIP_TDS_OFF, record.tdsPpm ?: TDS_INVALID)
        putLe16(out, SIP_REMAINING_OFF, record.remainingMl)
        return out
    }

    /** Build `CMD_TIME_SYNC` (`[0x01][u32 LE epochSeconds]`, 5 bytes). */
    fun buildTimeSyncCommand(epochSeconds: Long): ByteArray {
        val out = ByteArray(CMD_TIME_SYNC_LEN)
        out[0] = CMD_TIME_SYNC.toByte()
        putLe32(out, 1, epochSeconds and U32_MASK)
        return out
    }

    /** Build `CMD_REQUEST_LOGS` (`[0x02]`, 1 byte). */
    fun buildRequestLogsCommand(): ByteArray = byteArrayOf(CMD_REQUEST_LOGS.toByte())

    /** Build `CMD_DRAIN_ACK` (`[0x03][u16 LE ackSeq]`, 3 bytes). */
    fun buildDrainAckCommand(ackSeq: Int): ByteArray {
        val out = ByteArray(CMD_DRAIN_ACK_LEN)
        out[0] = CMD_DRAIN_ACK.toByte()
        putLe16(out, 1, ackSeq and WORD_MASK)
        return out
    }

    /** Build `CMD_CALIBRATE` (`[0x04][emptyMm][fullMm][capacityMl][innerDiamMm]`, 9 bytes LE). */
    fun buildCalibrateCommand(
        emptyDistMm: Int,
        fullDistMm: Int,
        capacityMl: Int,
        innerDiamMm: Int,
    ): ByteArray {
        val out = ByteArray(CMD_CALIBRATE_LEN)
        out[0] = CMD_CALIBRATE.toByte()
        putLe16(out, CAL_EMPTY_OFF, emptyDistMm and WORD_MASK)
        putLe16(out, CAL_FULL_OFF, fullDistMm and WORD_MASK)
        putLe16(out, CAL_CAP_OFF, capacityMl and WORD_MASK)
        putLe16(out, CAL_DIAM_OFF, innerDiamMm and WORD_MASK)
        return out
    }

    /** Build `CMD_CAPTURE_CAL` (`[0x05][target]`, 2 bytes; `0=empty`, `1=full`). */
    fun buildCaptureCalCommand(captureFull: Boolean): ByteArray {
        val out = ByteArray(CMD_CAPTURE_CAL_LEN)
        out[0] = CMD_CAPTURE_CAL.toByte()
        out[1] = (if (captureFull) CAL_TARGET_FULL else CAL_TARGET_EMPTY).toByte()
        return out
    }

    /** Build `CMD_REQUEST_TELEMETRY` (`[0x06]`, 1 byte). */
    fun buildRequestTelemetryCommand(): ByteArray = byteArrayOf(CMD_REQUEST_TELEMETRY.toByte())

    /** Build `CMD_SET_REMINDER` (`[0x07][enabled][u16 LE intervalMinutes]`, 4 bytes). */
    fun buildSetReminderCommand(
        enabled: Boolean,
        intervalMinutes: Int,
    ): ByteArray {
        val out = ByteArray(CMD_SET_REMINDER_LEN)
        out[0] = CMD_SET_REMINDER.toByte()
        out[1] = (if (enabled) 1 else 0).toByte()
        putLe16(out, REMINDER_INTERVAL_OFF, intervalMinutes and WORD_MASK)
        return out
    }

    private fun leU16(
        b: ByteArray,
        off: Int,
    ): Int = (b[off].toInt() and BYTE_MASK) or ((b[off + 1].toInt() and BYTE_MASK) shl SHIFT_BYTE_1)

    private fun leI16(
        b: ByteArray,
        off: Int,
    ): Int = leU16(b, off).toShort().toInt()

    private fun leU32(
        b: ByteArray,
        off: Int,
    ): Long =
        (b[off].toLong() and BYTE_MASK.toLong()) or
            ((b[off + 1].toLong() and BYTE_MASK.toLong()) shl SHIFT_BYTE_1) or
            ((b[off + 2].toLong() and BYTE_MASK.toLong()) shl SHIFT_BYTE_2) or
            ((b[off + BYTE_OFFSET_3].toLong() and BYTE_MASK.toLong()) shl SHIFT_BYTE_3)

    private fun putLe16(
        dst: ByteArray,
        off: Int,
        value: Int,
    ) {
        dst[off] = (value and BYTE_MASK).toByte()
        dst[off + 1] = ((value ushr SHIFT_BYTE_1) and BYTE_MASK).toByte()
    }

    private fun putLe32(
        dst: ByteArray,
        off: Int,
        value: Long,
    ) {
        dst[off] = (value and BYTE_MASK.toLong()).toByte()
        dst[off + 1] = ((value ushr SHIFT_BYTE_1) and BYTE_MASK.toLong()).toByte()
        dst[off + 2] = ((value ushr SHIFT_BYTE_2) and BYTE_MASK.toLong()).toByte()
        dst[off + BYTE_OFFSET_3] = ((value ushr SHIFT_BYTE_3) and BYTE_MASK.toLong()).toByte()
    }
}

private const val DECI_SCALE = 10f
private const val MA_MILLIS_PER_SECOND = 1000L
private const val MA_COMMAND_DELAY_MS = 100L

@Suppress("DEPRECATION")
internal fun enableGattNotification(
    g: BluetoothGatt,
    char: BluetoothGattCharacteristic,
    cccdUuid: UUID = BleManager.CCCD_UUID,
): Boolean =
    try {
        g.setCharacteristicNotification(char, true)
        val cccd = char.getDescriptor(cccdUuid) ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                BluetoothStatusCodes.SUCCESS
        } else {
            cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            g.writeDescriptor(cccd)
        }
    } catch (e: SecurityException) {
        Log.error(BleManager.TAG, "enableGattNotification not permitted", e)
        false
    }

internal fun BleManager.setupMaBottleGatt(
    g: BluetoothGatt,
    service: BluetoothGattService,
) {
    isMaBottle = true
    val telemetryChar = service.getCharacteristic(MaBottleProtocol.TELEMETRY_CHAR_UUID)
    if (telemetryChar == null) {
        Log.status(BleManager.TAG, "MA-Bottle telemetry char 2002 not found")
        return
    }
    if (!enableGattNotification(g, telemetryChar)) {
        Log.status(BleManager.TAG, "MA-Bottle telemetry CCCD write failed")
    }
}

internal fun BleManager.onMaBottleDescriptorWrite(
    g: BluetoothGatt,
    descriptor: BluetoothGattDescriptor,
) {
    val charUuid = descriptor.characteristic?.uuid
    if (charUuid == MaBottleProtocol.TELEMETRY_CHAR_UUID) {
        val sipChar =
            g
                .getService(MaBottleProtocol.SERVICE_UUID)
                ?.getCharacteristic(MaBottleProtocol.SIP_LOG_CHAR_UUID)
        if (sipChar != null && enableGattNotification(g, sipChar)) {
            return
        }
        Log.status(BleManager.TAG, "MA-Bottle sip-log char 2003 missing or CCCD failed; syncing telemetry only")
    }
    enqueueMaBottleControl(
        MaBottleProtocol.buildTimeSyncCommand(System.currentTimeMillis() / MA_MILLIS_PER_SECOND),
    )
    enqueueMaBottleControl(MaBottleProtocol.buildRequestTelemetryCommand())
    enqueueMaBottleControl(MaBottleProtocol.buildRequestLogsCommand())
}

internal fun BleManager.handleMaBottleNotification(
    charUuid: UUID,
    value: ByteArray,
) {
    when (charUuid) {
        MaBottleProtocol.TELEMETRY_CHAR_UUID -> {
            val telemetry = MaBottleProtocol.decodeTelemetry(value) ?: return
            Log.dev(
                BleManager.TAG,
                "MA-Bottle telem: vol=${telemetry.volumeMl}/${telemetry.capacityMl}mL " +
                    "temp=${telemetry.tempC}C tds=${telemetry.tdsPpm} batt=${telemetry.batteryPct}% " +
                    "chg=${telemetry.charging} pending=${telemetry.pendingLogs}",
            )
            DeviceController.onBottleStatus(telemetry.toBottleStatus())
        }
        MaBottleProtocol.SIP_LOG_CHAR_UUID -> {
            val record = MaBottleProtocol.decodeSipRecord(value) ?: return
            Log.dev(
                BleManager.TAG,
                "MA-Bottle sip seq=${record.seq} amt=${record.amountMl}mL refill=${record.isRefill}",
            )
            record.toHydrationReading(System.currentTimeMillis())?.let { DeviceController.onDrinkLog(it) }
            enqueueMaBottleControl(MaBottleProtocol.buildDrainAckCommand(record.seq))
        }
    }
}

internal fun BleManager.enqueueMaBottleControl(payload: ByteArray) {
    enqueueCommand(
        hex = payload.toHex(),
        delayMs = MA_COMMAND_DELAY_MS,
        serviceUuid = MaBottleProtocol.SERVICE_UUID,
        charUuid = MaBottleProtocol.CONTROL_CHAR_UUID,
    )
}
