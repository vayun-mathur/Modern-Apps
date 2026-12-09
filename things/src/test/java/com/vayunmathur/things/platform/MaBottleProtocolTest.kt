package com.vayunmathur.things.platform

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Deterministic wire-codec round-trip tests and GATT integration tests for the open-hardware
 * MA Smart Water Bottle protocol ([MaBottleProtocol] + [BleManager]).
 */
@RunWith(RobolectricTestRunner::class)
class MaBottleProtocolTest {
    private companion object {
        // Fixed deterministic timestamps (2026-12-09T12:00:00Z = 1796817600)
        private const val FIXED_EPOCH_S = 1_796_817_600L
        private const val FIXED_FALLBACK_MS = 1_796_817_999_000L
        private const val MA_BOTTLE_ADDR = "AA:BB:CC:DD:EE:01"
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val adapter: BluetoothAdapter
        get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    private fun manager(): BleManager {
        DeviceController.init(context)
        DeviceController.discoveredDevices.clear()
        DeviceController.scanning.value = false
        DeviceController.connectionState.value = "Disconnected"
        DeviceController.bottleLink.value = DeviceController.LinkState.Waiting
        DeviceController.waterTempC.value = null
        DeviceController.tds.value = null
        DeviceController.batteryPct.value = null
        DeviceController.bottleVolumePct.value = null
        DeviceController.charging.value = false
        shadowOf(Looper.getMainLooper()).idle()
        return BleManager()
    }

    private fun flush() = shadowOf(Looper.getMainLooper()).idle()

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    private fun maBottleService(): BluetoothGattService {
        val service =
            BluetoothGattService(
                MaBottleProtocol.SERVICE_UUID,
                BluetoothGattService.SERVICE_TYPE_PRIMARY,
            )
        val telemetry =
            BluetoothGattCharacteristic(
                MaBottleProtocol.TELEMETRY_CHAR_UUID,
                BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ,
            )
        telemetry.addDescriptor(
            BluetoothGattDescriptor(BleManager.CCCD_UUID, BluetoothGattDescriptor.PERMISSION_WRITE),
        )
        val sipLog =
            BluetoothGattCharacteristic(
                MaBottleProtocol.SIP_LOG_CHAR_UUID,
                BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                0,
            )
        sipLog.addDescriptor(
            BluetoothGattDescriptor(BleManager.CCCD_UUID, BluetoothGattDescriptor.PERMISSION_WRITE),
        )
        val control =
            BluetoothGattCharacteristic(
                MaBottleProtocol.CONTROL_CHAR_UUID,
                BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            )
        service.addCharacteristic(telemetry)
        service.addCharacteristic(sipLog)
        service.addCharacteristic(control)
        return service
    }

    @Test
    fun `telemetry frame round-trip matches exact little-endian wire fixture`() {
        val flags =
            MaBottleProtocol.FLAG_CHARGING or
                MaBottleProtocol.FLAG_TDS_VALID or
                MaBottleProtocol.FLAG_TEMP_VALID or
                MaBottleProtocol.FLAG_TOF_VALID or
                MaBottleProtocol.FLAG_TIME_SYNC or
                MaBottleProtocol.FLAG_UPRIGHT
        val fixture =
            MaBottleTelemetry(
                version = MaBottleProtocol.PROTO_VERSION,
                flags = flags,
                volumeMl = 525, // 0x020D -> 0x0D, 0x02
                capacityMl = 750, // 0x02EE -> 0xEE, 0x02
                tempDeciC = 186, // 18.6 C -> 0x00BA -> 0xBA, 0x00
                tdsPpm = 42, // 0x002A -> 0x2A, 0x00
                batteryPct = 87, // 0x57
                pendingLogs = 3, // 0x03
                distanceMm = 86, // 0x0056 -> 0x56, 0x00
            )
        val expectedBytes =
            byteArrayOf(
                0x01,
                0x3F,
                0x0D,
                0x02,
                0xEE.toByte(),
                0x02,
                0xBA.toByte(),
                0x00,
                0x2A,
                0x00,
                0x57,
                0x03,
                0x56,
                0x00,
            )

        val encoded = MaBottleProtocol.encodeTelemetry(fixture)
        assertContentEquals(expectedBytes, encoded)

        val decoded = MaBottleProtocol.decodeTelemetry(expectedBytes)
        assertNotNull(decoded)
        assertEquals(fixture, decoded)
        assertTrue(decoded.charging)
        assertTrue(decoded.tdsValid)
        assertTrue(decoded.tempValid)
        assertTrue(decoded.tofValid)
        assertTrue(decoded.timeSynced)
        assertTrue(decoded.upright)
        assertEquals(19, decoded.tempC) // 18.6 rounds to 19 C
        assertEquals(70, decoded.volumePct) // 525 / 750 = 70%

        val status = decoded.toBottleStatus()
        assertEquals(BottleStatus(tempC = 19, tds = 42, batteryPct = 87, charging = true, volumePct = 70), status)
    }

    @Test
    fun `telemetry handles negative temperatures and invalid optional sensors`() {
        val flags = MaBottleProtocol.FLAG_TEMP_VALID // no TDS, no ToF, not charging
        val fixture =
            MaBottleTelemetry(
                version = MaBottleProtocol.PROTO_VERSION,
                flags = flags,
                volumeMl = 0,
                capacityMl = 750,
                tempDeciC = -25, // -2.5 C (ice water / cold ambient)
                tdsPpm = null,
                batteryPct = 44,
                pendingLogs = 0,
                distanceMm = null,
            )

        val wire = MaBottleProtocol.encodeTelemetry(fixture)
        val decoded = MaBottleProtocol.decodeTelemetry(wire)
        assertNotNull(decoded)
        assertEquals(-25, decoded.tempDeciC)
        assertEquals(-2, decoded.tempC)
        assertNull(decoded.tdsPpm)
        assertNull(decoded.distanceMm)
        assertNull(decoded.volumePct)
        assertFalse(decoded.charging)
        assertEquals(44, decoded.batteryPct)
    }

    @Test
    fun `telemetry rejects short frames and wrong protocol version`() {
        assertNull(MaBottleProtocol.decodeTelemetry(ByteArray(MaBottleProtocol.TELEMETRY_LEN - 1)))
        val badVer = ByteArray(MaBottleProtocol.TELEMETRY_LEN)
        badVer[0] = 0x02
        assertNull(MaBottleProtocol.decodeTelemetry(badVer))
    }

    @Test
    fun `sip log record round-trip matches exact little-endian wire fixture`() {
        val flags =
            MaBottleProtocol.SIP_FLAG_TEMP_VALID or
                MaBottleProtocol.SIP_FLAG_TDS_VALID or
                MaBottleProtocol.SIP_FLAG_TIME_VALID
        val fixture =
            MaBottleSipRecord(
                version = MaBottleProtocol.PROTO_VERSION,
                flags = flags,
                seq = 0x012B, // 299 -> 0x2B, 0x01
                timestampSeconds = FIXED_EPOCH_S, // 0x6B1942C0 -> 0xC0, 0x42, 0x19, 0x6B
                amountMl = 185, // 0x00B9 -> 0xB9, 0x00
                tempDeciC = 214, // 21.4 C -> 0x00D6 -> 0xD6, 0x00
                tdsPpm = 68, // 0x0044 -> 0x44, 0x00
                remainingMl = 565, // 0x0235 -> 0x35, 0x02
            )
        val expectedBytes =
            byteArrayOf(
                0x01,
                0x07,
                0x2B,
                0x01,
                0xC0.toByte(),
                0x42,
                0x19,
                0x6B,
                0xB9.toByte(),
                0x00,
                0xD6.toByte(),
                0x00,
                0x44,
                0x00,
                0x35,
                0x02,
            )

        val encoded = MaBottleProtocol.encodeSipRecord(fixture)
        assertContentEquals(expectedBytes, encoded)

        val decoded = MaBottleProtocol.decodeSipRecord(expectedBytes)
        assertNotNull(decoded)
        assertEquals(fixture, decoded)
        assertFalse(decoded.isRefill)
        assertTrue(decoded.timeValid)
        assertEquals(21, decoded.tempC)

        val reading = decoded.toHydrationReading(FIXED_FALLBACK_MS)
        assertEquals(
            HydrationReading(amountMl = 185, epochMillis = FIXED_EPOCH_S * 1000L, tds = 68, tempC = 21),
            reading,
        )
    }

    @Test
    fun `sip record uses fallback timestamp when unsynced and ignores refills`() {
        val unsyncedSip =
            MaBottleSipRecord(
                version = MaBottleProtocol.PROTO_VERSION,
                flags = 0, // time not synced, no temp/tds
                seq = 1,
                timestampSeconds = 420L,
                amountMl = 90,
                tempDeciC = null,
                tdsPpm = null,
                remainingMl = 660,
            )
        val decoded = MaBottleProtocol.decodeSipRecord(MaBottleProtocol.encodeSipRecord(unsyncedSip))
        assertNotNull(decoded)
        assertEquals(
            HydrationReading(amountMl = 90, epochMillis = FIXED_FALLBACK_MS, tds = null, tempC = null),
            decoded.toHydrationReading(FIXED_FALLBACK_MS),
        )

        val refill = unsyncedSip.copy(flags = MaBottleProtocol.SIP_FLAG_IS_REFILL, amountMl = 500)
        val decodedRefill = MaBottleProtocol.decodeSipRecord(MaBottleProtocol.encodeSipRecord(refill))
        assertNotNull(decodedRefill)
        assertTrue(decodedRefill.isRefill)
        assertNull(decodedRefill.toHydrationReading(FIXED_FALLBACK_MS))

        assertNull(MaBottleProtocol.decodeSipRecord(ByteArray(MaBottleProtocol.SIP_RECORD_LEN - 1)))
        val badVer = ByteArray(MaBottleProtocol.SIP_RECORD_LEN)
        badVer[0] = 0x09
        assertNull(MaBottleProtocol.decodeSipRecord(badVer))
    }

    @Test
    fun `control command builders produce exact expected wire payloads`() {
        // CMD_TIME_SYNC: [0x01][1796817600 LE = 0x6B1942C0]
        assertContentEquals(
            byteArrayOf(0x01, 0xC0.toByte(), 0x42, 0x19, 0x6B),
            MaBottleProtocol.buildTimeSyncCommand(FIXED_EPOCH_S),
        )
        // CMD_REQUEST_LOGS: [0x02]
        assertContentEquals(byteArrayOf(0x02), MaBottleProtocol.buildRequestLogsCommand())
        // CMD_DRAIN_ACK: [0x03][0x012B LE]
        assertContentEquals(byteArrayOf(0x03, 0x2B, 0x01), MaBottleProtocol.buildDrainAckCommand(0x012B))
        // CMD_CALIBRATE: [0x04][empty=205][full=35][cap=750][diam=70]
        assertContentEquals(
            byteArrayOf(
                0x04,
                0xCD.toByte(),
                0x00,
                0x23,
                0x00,
                0xEE.toByte(),
                0x02,
                0x46,
                0x00,
            ),
            MaBottleProtocol.buildCalibrateCommand(
                emptyDistMm = 205,
                fullDistMm = 35,
                capacityMl = 750,
                innerDiamMm = 70,
            ),
        )
        // CMD_CAPTURE_CAL: empty=0, full=1
        assertContentEquals(byteArrayOf(0x05, 0x00), MaBottleProtocol.buildCaptureCalCommand(captureFull = false))
        assertContentEquals(byteArrayOf(0x05, 0x01), MaBottleProtocol.buildCaptureCalCommand(captureFull = true))
        // CMD_REQUEST_TELEMETRY: [0x06]
        assertContentEquals(byteArrayOf(0x06), MaBottleProtocol.buildRequestTelemetryCommand())
        // CMD_SET_REMINDER: enabled=true, interval=90 min (0x005A)
        assertContentEquals(
            byteArrayOf(0x07, 0x01, 0x5A, 0x00),
            MaBottleProtocol.buildSetReminderCommand(enabled = true, intervalMinutes = 90),
        )
        assertContentEquals(
            byteArrayOf(0x07, 0x00, 0x00, 0x00),
            MaBottleProtocol.buildSetReminderCommand(enabled = false, intervalMinutes = 0),
        )
    }

    @Test
    fun `advertisement matching accepts MA-Bottle prefix or service UUID`() {
        assertTrue(MaBottleProtocol.matchesAdvertisement("MA-Bottle-A1B2", null))
        assertTrue(MaBottleProtocol.matchesAdvertisement("ma-bottle", null))
        assertTrue(MaBottleProtocol.matchesAdvertisement(null, listOf(MaBottleProtocol.SERVICE_UUID)))
        assertFalse(MaBottleProtocol.matchesAdvertisement("WaterH Bottle", null))
        assertFalse(
            MaBottleProtocol.matchesAdvertisement(
                "OtherDevice",
                listOf(UUID.fromString("0000180F-0000-1000-8000-00805F9B34FB")),
            ),
        )
    }

    @Test
    fun `ble manager discovers MA-Bottle during scan`() {
        val mgr = manager()
        mgr.startScan()
        val cb = shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single()
        val dev = adapter.getRemoteDevice(MA_BOTTLE_ADDR)
        shadowOf(dev).setName("MA-Bottle-A1B2")
        @Suppress("DEPRECATION")
        cb.onScanResult(0, ScanResult(dev, null, -48, 0L))
        flush()
        assertEquals(listOf(MA_BOTTLE_ADDR), DeviceController.discoveredDevices.map { it.address })
        assertEquals("MA-Bottle-A1B2", DeviceController.discoveredDevices.single().name)
    }

    @Test
    fun `ble manager subscribes to 2002 and 2003 and routes telemetry and sips`() {
        val mgr = manager()
        mgr.connect(MA_BOTTLE_ADDR)
        val dev = adapter.getRemoteDevice(MA_BOTTLE_ADDR)
        val gatt = shadowOf(dev).bluetoothGatts.single()
        val gattCb = shadowOf(gatt).gattCallback
        val svc = maBottleService()
        shadowOf(gatt).addDiscoverableService(svc)
        gatt.discoverServices()
        flush()
        assertTrue(mgr.isMaBottle)

        val telemChar = svc.getCharacteristic(MaBottleProtocol.TELEMETRY_CHAR_UUID)
        val sipChar = svc.getCharacteristic(MaBottleProtocol.SIP_LOG_CHAR_UUID)
        gattCb.onDescriptorWrite(gatt, telemChar.getDescriptor(BleManager.CCCD_UUID), BluetoothGatt.GATT_SUCCESS)
        gattCb.onDescriptorWrite(gatt, sipChar.getDescriptor(BleManager.CCCD_UUID), BluetoothGatt.GATT_SUCCESS)
        flush()
        advance(500)

        val telemBytes =
            MaBottleProtocol.encodeTelemetry(
                MaBottleTelemetry(
                    version = MaBottleProtocol.PROTO_VERSION,
                    flags =
                        MaBottleProtocol.FLAG_CHARGING or
                            MaBottleProtocol.FLAG_TDS_VALID or
                            MaBottleProtocol.FLAG_TEMP_VALID or
                            MaBottleProtocol.FLAG_TOF_VALID,
                    volumeMl = 600,
                    capacityMl = 750,
                    tempDeciC = 203,
                    tdsPpm = 55,
                    batteryPct = 92,
                    pendingLogs = 1,
                    distanceMm = 69,
                ),
            )
        gattCb.onCharacteristicChanged(gatt, telemChar, telemBytes)
        flush()
        assertEquals(20, DeviceController.waterTempC.value)
        assertEquals(55, DeviceController.tds.value)
        assertEquals(92, DeviceController.batteryPct.value)
        assertTrue(DeviceController.charging.value)
        assertEquals(80, DeviceController.bottleVolumePct.value)

        val sipBytes =
            MaBottleProtocol.encodeSipRecord(
                MaBottleSipRecord(
                    version = MaBottleProtocol.PROTO_VERSION,
                    flags = MaBottleProtocol.SIP_FLAG_TEMP_VALID or MaBottleProtocol.SIP_FLAG_TIME_VALID,
                    seq = 7,
                    timestampSeconds = FIXED_EPOCH_S,
                    amountMl = 150,
                    tempDeciC = 200,
                    tdsPpm = null,
                    remainingMl = 450,
                ),
            )
        gattCb.onCharacteristicChanged(gatt, sipChar, sipBytes)
        flush()
        advance(500)
    }
}
