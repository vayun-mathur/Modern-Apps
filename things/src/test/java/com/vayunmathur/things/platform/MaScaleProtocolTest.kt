package com.vayunmathur.things.platform

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Looper
import androidx.health.connect.client.HealthConnectClient
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Byte-exact codec round-trips and BLE integration tests for the open-hardware MA BIA Smart Scale. */
@RunWith(RobolectricTestRunner::class)
class MaScaleProtocolTest {
    private companion object {
        // Fixed deterministic timestamps (2026-12-09T18:00:00Z and 1 hour earlier).
        const val FIXED_NOW_SEC = 1_796_839_200L
        const val FIXED_NOW_MS = FIXED_NOW_SEC * 1000L
        const val FIXED_HIST_SEC = FIXED_NOW_SEC - 3_600L
        const val FIXED_HIST_MS = FIXED_HIST_SEC * 1000L
        const val FIXED_STALE_SEC = FIXED_NOW_SEC - (400L * 86_400L)
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val adapter: BluetoothAdapter get() =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    private fun flush() = shadowOf(Looper.getMainLooper()).idle()

    private fun freshManager(): ScaleBleManager {
        DeviceController.init(context)
        DeviceController.scaleDevices.clear()
        DeviceController.scaleScanning.value = false
        DeviceController.scaleConnectionState.value = "Disconnected"
        DeviceController.scaleLink.value = DeviceController.LinkState.Waiting
        DeviceController.scaleRealtimeWeight.value = null
        DeviceController.scaleWeight.value = null
        DeviceController.scaleR50.value = null
        DeviceController.scaleR500.value = null
        DeviceController.scaleMetrics.value = null
        DeviceController.scaleSex.value = Sex.Male
        DeviceController.scaleAge.value = "30"
        DeviceController.scaleHeight.value = "175"
        DeviceController.scaleAthlete.value = false
        DeviceController.loadScaleProfile()
        flush()
        return ScaleBleManager()
    }

    private fun withFakeHealth(
        fake: FakeHealthConnect,
        block: () -> Unit,
    ) {
        val oldStatus = healthStatusProvider
        val oldClient = healthClientProvider
        healthStatusProvider = { HealthConnectClient.SDK_AVAILABLE }
        healthClientProvider = { fake.client }
        try {
            block()
        } finally {
            healthStatusProvider = oldStatus
            healthClientProvider = oldClient
        }
    }

    private fun scanRecordWithServiceUuid(uuid: UUID): ScanRecord {
        val bb = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        bb.putLong(uuid.leastSignificantBits)
        bb.putLong(uuid.mostSignificantBits)
        val uuidBytes = bb.array()
        val adv = ByteArray(3 + 2 + 16)
        adv[0] = 2
        adv[1] = 0x01
        adv[2] = 0x06 // LE general discoverable flags
        adv[3] = 17
        adv[4] = 0x07 // Complete list of 128-bit service UUIDs
        System.arraycopy(uuidBytes, 0, adv, 5, 16)
        val parse = ScanRecord::class.java.getMethod("parseFromBytes", ByteArray::class.java)
        return parse.invoke(null, adv) as ScanRecord
    }

    private fun buildMaScaleService(withHistory: Boolean = true): BluetoothGattService {
        val svc = BluetoothGattService(MaScaleProtocol.SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val meas =
            BluetoothGattCharacteristic(
                MaScaleProtocol.CHAR_MEASUREMENT,
                BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                0,
            )
        meas.addDescriptor(
            BluetoothGattDescriptor(ScaleBleManager.CCCD_UUID, BluetoothGattDescriptor.PERMISSION_WRITE),
        )
        svc.addCharacteristic(meas)
        if (withHistory) {
            val hist =
                BluetoothGattCharacteristic(
                    MaScaleProtocol.CHAR_HISTORY,
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                    0,
                )
            hist.addDescriptor(
                BluetoothGattDescriptor(ScaleBleManager.CCCD_UUID, BluetoothGattDescriptor.PERMISSION_WRITE),
            )
            svc.addCharacteristic(hist)
        }
        val ctrl =
            BluetoothGattCharacteristic(
                MaScaleProtocol.CHAR_CONTROL,
                BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            )
        svc.addCharacteristic(ctrl)
        val info =
            BluetoothGattCharacteristic(
                MaScaleProtocol.CHAR_DEVICE_INFO,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ,
            )
        svc.addCharacteristic(info)
        return svc
    }

    @Test
    fun `live measurement encode and decode match wire layout`() {
        val live =
            MaScaleProtocol.Measurement(
                flags = 0,
                seq = 7,
                weightKg = 68.45,
                r50DeciOhm = 0,
                r500DeciOhm = 0,
                timestampSec = FIXED_NOW_SEC,
            )
        val encoded = MaScaleProtocol.encodeMeasurement(live)
        assertEquals(MaScaleProtocol.MEAS_CORE_LEN, encoded.size)
        // Expected LE bytes: flags=0x00, seq=0x07, 6845=0x1ABD -> BD 1A, r50=0, r500=0, ts=0x6B199720 -> 20 97 19 6B
        val expected =
            byteArrayOf(
                0x00,
                0x07,
                0xBD.toByte(),
                0x1A,
                0x00,
                0x00,
                0x00,
                0x00,
                0x20,
                0x97.toByte(),
                0x19,
                0x6B,
            )
        assertContentEquals(expected, encoded)

        val decoded = MaScaleProtocol.decodeMeasurement(encoded)
        assertNotNull(decoded)
        assertFalse(decoded.isStable)
        assertFalse(decoded.hasBia)
        assertFalse(decoded.isOverload)
        assertEquals(7, decoded.seq)
        assertEquals(68.45, decoded.weightKg, 1e-6)
        assertEquals(0, decoded.r50Ohms)
        assertEquals(0, decoded.r500Ohms)
        assertEquals(FIXED_NOW_SEC, decoded.timestampSec)
        assertNull(decoded.segmental)
    }

    @Test
    fun `settled 4-electrode measurement round-trips weight and BIA impedances`() {
        val settled =
            MaScaleProtocol.Measurement(
                flags = MaScaleProtocol.FLAG_STABLE or MaScaleProtocol.FLAG_HAS_BIA or MaScaleProtocol.FLAG_LOW_BATTERY,
                seq = 42,
                weightKg = 75.25,
                r50DeciOhm = 5126, // rounds to 513 ohm
                r500DeciOhm = 4384, // rounds to 438 ohm
                timestampSec = FIXED_NOW_SEC,
            )
        val encoded = MaScaleProtocol.encodeMeasurement(settled)
        assertEquals(MaScaleProtocol.MEAS_CORE_LEN, encoded.size)

        val decoded = MaScaleProtocol.decodeMeasurement(encoded)
        assertNotNull(decoded)
        assertTrue(decoded.isStable)
        assertTrue(decoded.hasBia)
        assertTrue(decoded.isLowBattery)
        assertFalse(decoded.hasSegmental)
        assertEquals(42, decoded.seq)
        assertEquals(75.25, decoded.weightKg, 1e-6)
        assertEquals(5126, decoded.r50DeciOhm)
        assertEquals(4384, decoded.r500DeciOhm)
        assertEquals(513, decoded.r50Ohms)
        assertEquals(438, decoded.r500Ohms)
        assertEquals(FIXED_NOW_SEC, decoded.timestampSec)
    }

    @Test
    fun `settled 8-electrode segmental measurement round-trips all 10 channels`() {
        val seg =
            SegmentalImpedance(
                rh20 = 312.0,
                lh20 = 318.5,
                t20 = 24.5,
                rf20 = 256.0,
                lf20 = 259.5,
                rh100 = 268.0,
                lh100 = 272.5,
                t100 = 21.0,
                rf100 = 219.0,
                lf100 = 221.5,
            )
        val settled =
            MaScaleProtocol.Measurement(
                flags = MaScaleProtocol.FLAG_STABLE or MaScaleProtocol.FLAG_HAS_BIA,
                seq = 12,
                weightKg = 81.60,
                r50DeciOhm = 4950,
                r500DeciOhm = 4210,
                timestampSec = FIXED_NOW_SEC,
                segmental = seg,
            )
        val encoded = MaScaleProtocol.encodeMeasurement(settled)
        assertEquals(MaScaleProtocol.MEAS_SEGMENTAL_LEN, encoded.size)

        val decoded = MaScaleProtocol.decodeMeasurement(encoded)
        assertNotNull(decoded)
        assertTrue(decoded.hasSegmental)
        val outSeg = decoded.segmental
        assertNotNull(outSeg)
        assertEquals(312.0, outSeg.rh20, 1e-6)
        assertEquals(318.5, outSeg.lh20, 1e-6)
        assertEquals(24.5, outSeg.t20, 1e-6)
        assertEquals(256.0, outSeg.rf20, 1e-6)
        assertEquals(259.5, outSeg.lf20, 1e-6)
        assertEquals(268.0, outSeg.rh100, 1e-6)
        assertEquals(272.5, outSeg.lh100, 1e-6)
        assertEquals(21.0, outSeg.t100, 1e-6)
        assertEquals(219.0, outSeg.rf100, 1e-6)
        assertEquals(221.5, outSeg.lf100, 1e-6)

        // Truncated packets are rejected cleanly.
        assertNull(MaScaleProtocol.decodeMeasurement(encoded.copyOf(11)))
        assertNull(MaScaleProtocol.decodeMeasurement(encoded.copyOf(20)))
    }

    @Test
    fun `history record encode and decode match 16-byte layout and empty sentinel`() {
        val record =
            MaScaleProtocol.HistoryRecord(
                recordIndex = 2,
                recordTotal = 5,
                recordId = 1029,
                timestampSec = FIXED_HIST_SEC,
                weightKg = 74.80,
                r50DeciOhm = 5040,
                r500DeciOhm = 4310,
                flags = MaScaleProtocol.FLAG_STABLE or MaScaleProtocol.FLAG_HAS_BIA,
            )
        val encoded = MaScaleProtocol.encodeHistory(record)
        assertEquals(MaScaleProtocol.HISTORY_LEN, encoded.size)

        val decoded = MaScaleProtocol.decodeHistory(encoded)
        assertNotNull(decoded)
        assertFalse(decoded.isEmptySentinel)
        assertEquals(2, decoded.recordIndex)
        assertEquals(5, decoded.recordTotal)
        assertEquals(1029, decoded.recordId)
        assertEquals(FIXED_HIST_SEC, decoded.timestampSec)
        assertEquals(FIXED_HIST_MS, decoded.measuredAtMillis)
        assertEquals(74.80, decoded.weightKg, 1e-6)
        assertEquals(504, decoded.r50Ohms)
        assertEquals(431, decoded.r500Ohms)
        assertEquals(MaScaleProtocol.FLAG_STABLE or MaScaleProtocol.FLAG_HAS_BIA, decoded.flags)

        val sentinel =
            MaScaleProtocol.encodeHistory(
                MaScaleProtocol.HistoryRecord(
                    recordIndex = MaScaleProtocol.HISTORY_END_INDEX,
                    recordTotal = 0,
                    recordId = 0,
                    timestampSec = 0L,
                    weightKg = 0.0,
                ),
            )
        val decodedSentinel = MaScaleProtocol.decodeHistory(sentinel)
        assertNotNull(decodedSentinel)
        assertTrue(decodedSentinel.isEmptySentinel)
        assertNull(MaScaleProtocol.decodeHistory(ByteArray(15)))
    }

    @Test
    fun `device info encode and decode round-trip`() {
        val info =
            MaScaleProtocol.DeviceInfo(
                protocolVersion = 1,
                fwMajor = 1,
                fwMinor = 2,
                fwPatch = 3,
                capabilities =
                    MaScaleProtocol.CAP_BIA_50K or
                        MaScaleProtocol.CAP_BIA_500K or
                        MaScaleProtocol.CAP_EIGHT_ELECTRODE or
                        MaScaleProtocol.CAP_OFFLINE_HISTORY,
                batteryPct = 87,
                historyCount = 4,
                calibrated = true,
                maxLoadKg = 180,
            )
        val encoded = MaScaleProtocol.encodeDeviceInfo(info)
        assertEquals(MaScaleProtocol.DEVICE_INFO_LEN, encoded.size)

        val decoded = MaScaleProtocol.decodeDeviceInfo(encoded)
        assertNotNull(decoded)
        assertEquals(info, decoded)
        assertNull(MaScaleProtocol.decodeDeviceInfo(ByteArray(9)))
    }

    @Test
    fun `control command builders produce exact wire bytes`() {
        // 1796839200 = 0x6B199720 -> LE 20 97 19 6B
        assertContentEquals(
            byteArrayOf(0x01, 0x20, 0x97.toByte(), 0x19, 0x6B),
            MaScaleProtocol.buildTimeSync(FIXED_NOW_MS),
        )
        assertContentEquals(byteArrayOf(0x02), MaScaleProtocol.buildHistoryDrain())
        assertContentEquals(
            byteArrayOf(0x03, 0x05, 0x04), // 1029 = 0x0405
            MaScaleProtocol.buildHistoryAck(1029),
        )
        assertContentEquals(byteArrayOf(0x04), MaScaleProtocol.buildTare())
        assertContentEquals(
            byteArrayOf(0x05, 0xD0.toByte(), 0x07), // 20.00 kg -> 2000 = 0x07D0
            MaScaleProtocol.buildCalibrateKnown(20.0),
        )
        assertContentEquals(byteArrayOf(0x06), MaScaleProtocol.buildClearHistory())
    }

    @Test
    fun `scan discovers MA-Scale by name prefix and by service UUID`() {
        val mgr = freshManager()
        mgr.startScan()
        val cb = shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single()

        val namedDev = adapter.getRemoteDevice("AA:BB:CC:DD:EE:01")
        shadowOf(namedDev).setName("MA-Scale-A1B2")
        @Suppress("DEPRECATION")
        cb.onScanResult(0, ScanResult(namedDev, null, -55, 0L))

        val uuidOnlyDev = adapter.getRemoteDevice("AA:BB:CC:DD:EE:02")
        @Suppress("DEPRECATION")
        cb.onScanResult(0, ScanResult(uuidOnlyDev, scanRecordWithServiceUuid(MaScaleProtocol.SERVICE_UUID), -60, 0L))

        val unrelatedDev = adapter.getRemoteDevice("AA:BB:CC:DD:EE:03")
        shadowOf(unrelatedDev).setName("Random-Beacon")
        @Suppress("DEPRECATION")
        cb.onScanResult(0, ScanResult(unrelatedDev, null, -70, 0L))
        flush()

        assertEquals(
            listOf("AA:BB:CC:DD:EE:01", "AA:BB:CC:DD:EE:02"),
            DeviceController.scaleDevices.map { it.address },
        )
        assertEquals("MA-Scale-A1B2", DeviceController.scaleDevices[0].name)
        assertEquals(MaScaleProtocol.NAME_PREFIX, DeviceController.scaleDevices[1].name)
    }

    private fun connectMaScale(
        mgr: ScaleBleManager,
        address: String,
    ): Pair<BluetoothGatt, BluetoothGattService> {
        mgr.connect(address)
        val device = adapter.getRemoteDevice(address)
        val gatt = shadowOf(device).bluetoothGatts.single()
        val svc = buildMaScaleService()
        shadowOf(gatt).addDiscoverableService(svc)
        val cb = mgr.gattCallback
        cb.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        flush()
        gatt.discoverServices()
        flush()
        val desc =
            svc
                .getCharacteristic(MaScaleProtocol.CHAR_MEASUREMENT)
                .getDescriptor(ScaleBleManager.CCCD_UUID)
        cb.onDescriptorWrite(gatt, desc, BluetoothGatt.GATT_SUCCESS)
        flush()
        cb.onDescriptorWrite(gatt, desc, BluetoothGatt.GATT_SUCCESS)
        flush()
        return gatt to svc
    }

    @Test
    fun `gatt lifecycle subscribes syncs time and computes body composition`() {
        val mgr = freshManager()
        val fake = FakeHealthConnect()
        withFakeHealth(fake) {
            val (gatt, svc) = connectMaScale(mgr, "AA:BB:CC:DD:EE:10")
            assertTrue(mgr.isMaScale)
            assertEquals(MaScaleProtocol.CHAR_MEASUREMENT, mgr.notifyChar)
            assertEquals(MaScaleProtocol.CHAR_HISTORY, mgr.historyChar)
            assertEquals(MaScaleProtocol.CHAR_CONTROL, mgr.bleWriteChar)
            assertEquals("Connected — step on scale", DeviceController.scaleConnectionState.value)

            val measChar = svc.getCharacteristic(MaScaleProtocol.CHAR_MEASUREMENT)
            val livePkt =
                MaScaleProtocol.encodeMeasurement(
                    MaScaleProtocol.Measurement(flags = 0, seq = 1, weightKg = 74.90),
                )
            mgr.gattCallback.onCharacteristicChanged(gatt, measChar, livePkt)
            flush()
            assertEquals(74.90, DeviceController.scaleRealtimeWeight.value)

            val seg =
                SegmentalImpedance(
                    rh20 = 310.0,
                    lh20 = 315.0,
                    t20 = 24.0,
                    rf20 = 255.0,
                    lf20 = 258.0,
                    rh100 = 265.0,
                    lh100 = 270.0,
                    t100 = 20.5,
                    rf100 = 218.0,
                    lf100 = 220.0,
                )
            val settledPkt =
                MaScaleProtocol.encodeMeasurement(
                    MaScaleProtocol.Measurement(
                        flags = MaScaleProtocol.FLAG_STABLE or MaScaleProtocol.FLAG_HAS_BIA,
                        seq = 2,
                        weightKg = 75.25,
                        r50DeciOhm = 5120,
                        r500DeciOhm = 4380,
                        timestampSec = FIXED_NOW_SEC,
                        segmental = seg,
                    ),
                )
            mgr.gattCallback.onCharacteristicChanged(gatt, measChar, settledPkt)
            flush()
            assertNull(DeviceController.scaleRealtimeWeight.value)
            assertEquals(75.25, DeviceController.scaleWeight.value)
            assertEquals(512, DeviceController.scaleR50.value)
            assertEquals(438, DeviceController.scaleR500.value)
            val metrics = DeviceController.scaleMetrics.value
            assertNotNull(metrics)
            assertTrue(metrics.bodyFatPercent in 5.1..75.0)
            assertTrue(metrics.muscleMassKg > 0.0 && metrics.boneKg > 0.0 && metrics.waterPercent > 0.0)
            assertTrue(metrics.bmrKcal > 0 && metrics.visceralLevel > 0)
            assertNotNull(metrics.segmental)
            assertTrue(fake.inserted.isNotEmpty())
        }
    }

    @Test
    fun `offline history drain archives plausible readings and handles overload`() {
        val mgr = freshManager()
        val fake = FakeHealthConnect()
        withFakeHealth(fake) {
            connectMaScale(mgr, "AA:BB:CC:DD:EE:11")
            val histPkt =
                MaScaleProtocol.encodeHistory(
                    MaScaleProtocol.HistoryRecord(
                        recordIndex = 0,
                        recordTotal = 2,
                        recordId = 10,
                        timestampSec = FIXED_HIST_SEC,
                        weightKg = 74.80,
                        r50DeciOhm = 5050,
                        r500DeciOhm = 4300,
                        flags = MaScaleProtocol.FLAG_STABLE or MaScaleProtocol.FLAG_HAS_BIA,
                    ),
                )
            mgr.dispatchMaScale(MaScaleProtocol.CHAR_HISTORY, histPkt, nowMillis = FIXED_NOW_MS)
            flush()
            val insertedAfterHist = fake.inserted.size
            assertTrue(insertedAfterHist > 0)

            val stalePkt =
                MaScaleProtocol.encodeHistory(
                    MaScaleProtocol.HistoryRecord(
                        recordIndex = 1,
                        recordTotal = 2,
                        recordId = 11,
                        timestampSec = FIXED_STALE_SEC,
                        weightKg = 74.50,
                    ),
                )
            mgr.dispatchMaScale(MaScaleProtocol.CHAR_HISTORY, stalePkt, nowMillis = FIXED_NOW_MS)
            flush()
            assertEquals(insertedAfterHist, fake.inserted.size)

            val overloadPkt =
                MaScaleProtocol.encodeMeasurement(
                    MaScaleProtocol.Measurement(
                        flags = MaScaleProtocol.FLAG_OVERLOAD,
                        seq = 3,
                        weightKg = 195.0,
                    ),
                )
            mgr.dispatchMaScale(MaScaleProtocol.CHAR_MEASUREMENT, overloadPkt, nowMillis = FIXED_NOW_MS)
            flush()
            assertEquals("Scale overloaded", DeviceController.scaleConnectionState.value)
            assertNull(DeviceController.scaleWeight.value)
        }
    }
}
