package com.vayunmathur.things.platform

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.ParcelUuid
import androidx.core.util.isNotEmpty
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.things.R
import java.util.UUID

/**
 * The connection half of [ScaleBleManager]: scan, passive watch, GATT open,
 * disconnect and close, plus MA-Scale GATT service setup and dispatch, as
 * `internal` members of the manager so ScaleBleManager.kt stays under the
 * FileLength and complexity limits.
 */

private val MA_SCALE_PARCEL_UUID = ParcelUuid(MaScaleProtocol.SERVICE_UUID)

private fun isScaleName(name: String?): Boolean {
    if (name == null) return false
    return ScaleBleManager.SCALE_NAME_PREFIXES.any { name.startsWith(it, ignoreCase = true) }
}

private fun hasMaScaleServiceUuid(result: ScanResult): Boolean =
    result.scanRecord?.serviceUuids?.contains(MA_SCALE_PARCEL_UUID) == true

internal fun ScaleBleManager.makeScanCallback(): ScanCallback =
    object : ScanCallback() {
        override fun onScanResult(
            callbackType: Int,
            result: ScanResult,
        ) {
            val name =
                try {
                    result.device.name
                } catch (e: SecurityException) {
                    Log.status(ScaleBleManager.TAG, "scale onScanResult dropped: Bluetooth permission revoked", e)
                    return
                }
            val maService = hasMaScaleServiceUuid(result)
            if (!isScaleName(name) && !maService) return
            val addr = result.device.address
            val mfgData =
                result.scanRecord?.manufacturerSpecificData?.let { data ->
                    if (data.isNotEmpty()) {
                        data.valueAt(0)?.also {
                            Log.dev(
                                ScaleBleManager.TAG,
                                "scan $name company=0x${data.keyAt(0).toString(HEX_RADIX)} mfg=${it.toHex()} " +
                                    "category=${qnScaleCategory(it)} " +
                                    "encryptRes=${qnUsesResistanceEncrypt(qnScaleCategory(it), it)}",
                            )
                        }
                    } else {
                        null
                    }
                }
            if (mfgData == null) {
                Log.dev(ScaleBleManager.TAG, "scan $name (no manufacturer data)")
            }
            val displayName = name ?: if (maService) MaScaleProtocol.NAME_PREFIX else "Scale"
            DeviceController.runOnMain {
                if (mfgData != null) manufacturerData[addr] = mfgData
                if (DeviceController.scaleDevices.none { it.address == addr }) {
                    DeviceController.scaleDevices.add(ScaleBleManager.ScaleBleDevice(displayName, addr))
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.error(ScaleBleManager.TAG, "scale scan failed error=$errorCode")
            DeviceController.runOnMain {
                stopScan()
                DeviceController.scaleConnectionState.value = "Scan failed ($errorCode)"
                AppMessages.show(DeviceController.appContext.getString(R.string.ble_scan_failed, errorCode))
            }
        }
    }

internal fun ScaleBleManager.makeWatchCallback(): ScanCallback =
    object : ScanCallback() {
        override fun onScanResult(
            callbackType: Int,
            result: ScanResult,
        ) {
            val device = result.device
            val mfgData =
                result.scanRecord?.manufacturerSpecificData?.let { data ->
                    if (data.isNotEmpty()) data.valueAt(0) else null
                }
            DeviceController.runOnMain {
                if (!device.address.equals(watchAddress, ignoreCase = true)) return@runOnMain
                if (mfgData != null) manufacturerData[device.address] = mfgData
                Log.dev(ScaleBleManager.TAG, "scale woke up; connecting")
                stopWatch()
                openGattFor(device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.error(ScaleBleManager.TAG, "watch scan failed error=$errorCode")
            DeviceController.runOnMain {
                watchAddress = null
                DeviceController.scaleConnectionState.value = "Scan failed ($errorCode)"
            }
        }
    }

@SuppressLint("MissingPermission")
internal fun ScaleBleManager.startScanNow(scanCallback: ScanCallback) {
    DeviceController.scaleDevices.clear()
    manufacturerData.clear()
    DeviceController.scaleScanning.value = true
    val settings =
        ScanSettings
            .Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
    try {
        scanner?.startScan(null, settings, scanCallback)
    } catch (e: SecurityException) {
        // Permission revoked between the gate and the scan start.
        Log.error(ScaleBleManager.TAG, "startScan not permitted", e)
        DeviceController.scaleScanning.value = false
        AppMessages.show(DeviceController.appContext.getString(R.string.ble_permission_required))
        return
    }
    DeviceController.scaleConnectionState.value = SCALE_SCANNING_STATE
    handler.removeCallbacks(scanTimeout)
    handler.postDelayed(scanTimeout, ScaleBleManager.SCAN_TIMEOUT_MS)
}

@SuppressLint("MissingPermission")
internal fun ScaleBleManager.stopScanNow(scanCallback: ScanCallback) {
    handler.removeCallbacks(scanTimeout)
    runCatching { scanner?.stopScan(scanCallback) }
        .onFailure { Log.error(ScaleBleManager.TAG, "scale stopScan failed", it) }
    DeviceController.scaleScanning.value = false
}

/**
 * A body scale is powered off between weigh-ins, so rather than hold a GATT connection open we
 * watch for its advertisement and connect the moment it appears.
 *
 * This deliberately does not use `connectGatt(autoConnect = true)`: the scale advertises a
 * random static address, and [android.bluetooth.BluetoothAdapter.getRemoteDevice] can only
 * build a public-address device, so a background connection against it never matches. The
 * [ScanResult]'s own device carries the correct address type.
 */
@SuppressLint("MissingPermission")
internal fun ScaleBleManager.startWatchNow(
    address: String,
    watchCallback: ScanCallback,
) {
    if (watchAddress == address) return
    stopWatch()
    watchAddress = address
    // setDeviceAddress throws on a corrupt persisted address; drop the watch instead.
    val filters =
        try {
            listOf(ScanFilter.Builder().setDeviceAddress(address).build())
        } catch (e: IllegalArgumentException) {
            Log.error(ScaleBleManager.TAG, "invalid bluetooth address", e)
            watchAddress = null
            return
        }
    val settings =
        ScanSettings
            .Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .build()
    runCatching { scanner?.startScan(filters, settings, watchCallback) }
        .onFailure { Log.error(ScaleBleManager.TAG, "watch scan failed to start", it) }
    Log.dev(ScaleBleManager.TAG, "watching for $address to wake up")
    DeviceController.scaleLink.value = DeviceController.LinkState.Waiting
    DeviceController.scaleConnectionState.value = SCALE_WAITING_STATE
}

@SuppressLint("MissingPermission")
internal fun ScaleBleManager.stopWatchNow(watchCallback: ScanCallback) {
    if (watchAddress == null) return
    watchAddress = null
    runCatching { scanner?.stopScan(watchCallback) }
        .onFailure { Log.error(ScaleBleManager.TAG, "scale stopWatch failed", it) }
}

@SuppressLint("MissingPermission")
internal fun ScaleBleManager.openGattNow(device: BluetoothDevice) {
    stopScan()
    stopWatch()
    val address = device.address
    // The category and encryption flag are only ever advertised, so a reconnect that never
    // scanned has to fall back to what the last scan learned.
    val mfg = manufacturerData[address]
    if (mfg != null) {
        scaleCategory = qnScaleCategory(mfg)
        useResistanceEncrypt = qnUsesResistanceEncrypt(scaleCategory, mfg)
        DeviceController.saveScaleAdvertisedTraits(scaleCategory, useResistanceEncrypt)
    } else {
        scaleCategory = DeviceController.savedScaleCategory() ?: CATEGORY_DEFAULT
        useResistanceEncrypt = DeviceController.savedScaleEncryptsResistance()
    }
    isVaScale = scaleCategory in VA_CATEGORIES
    Log.dev(
        ScaleBleManager.TAG,
        "connect $address category=$scaleCategory va=$isVaScale encryptRes=$useResistanceEncrypt",
    )
    DeviceController.scaleLink.value = DeviceController.LinkState.Connecting
    DeviceController.scaleConnectionState.value = "Connecting scale..."
    gatt =
        try {
            device.connectGatt(DeviceController.appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: SecurityException) {
            Log.error(ScaleBleManager.TAG, "connectGatt not permitted", e)
            DeviceController.scaleLink.value = DeviceController.LinkState.Waiting
            DeviceController.scaleConnectionState.value = "Bluetooth permission required"
            AppMessages.show(DeviceController.appContext.getString(R.string.ble_permission_required))
            null
        }
}

internal fun ScaleBleManager.closeGattNow() {
    handler.removeCallbacks(timeRetry)
    handler.removeCallbacks(sendStart)
    handler.removeCallbacks(disconnectCleanupTimeout)
    stopScan()
    stopWatch()
    clearWriteQueues()
    gatt?.let {
        try {
            it.close()
        } catch (e: SecurityException) {
            // Permission revoked after connecting: log and drop the reference below anyway.
            Log.status(ScaleBleManager.TAG, "scale gatt close not permitted", e)
        }
        refreshCache(it)
    }
    gatt = null
}

/** Configures GATT characteristics and notification descriptors for an open-hardware MA-Scale. */
@SuppressLint("MissingPermission")
internal fun ScaleBleManager.setupMaScaleService(
    g: BluetoothGatt,
    svc: BluetoothGattService,
) {
    val measChar = svc.getCharacteristic(MaScaleProtocol.CHAR_MEASUREMENT)
    if (measChar == null) {
        DeviceController.scaleConnectionState.value = "Scale notifying char not found"
        return
    }
    serviceUuid = svc.uuid
    isMaScale = true
    isHoltek = false
    notifyChar = measChar.uuid
    indicateChar = null
    configChar = MaScaleProtocol.CHAR_CONTROL
    bleWriteChar = MaScaleProtocol.CHAR_CONTROL

    descriptorQueue.clear()
    g.setCharacteristicNotification(measChar, true)
    val measCccd = measChar.getDescriptor(ScaleBleManager.CCCD_UUID)
    if (measCccd == null) {
        Log.status(ScaleBleManager.TAG, "MA-Scale measurement char has no CCCD")
        DeviceController.scaleConnectionState.value = "Scale CCCD not found"
    } else {
        descriptorQueue.addLast(measCccd to BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
    }

    historyChar =
        svc.getCharacteristic(MaScaleProtocol.CHAR_HISTORY)?.let { hist ->
            g.setCharacteristicNotification(hist, true)
            hist.getDescriptor(ScaleBleManager.CCCD_UUID)?.let {
                descriptorQueue.addLast(it to BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            }
            hist.uuid
        }
    Log.dev(ScaleBleManager.TAG, "MA-Scale service ready notify=$notifyChar history=$historyChar")
    writeNextDescriptor(g)
}

/** Syncs wall clock and requests any buffered offline weigh-ins once subscribed. */
internal fun ScaleBleManager.onMaScaleReady(nowMillis: Long = System.currentTimeMillis()) {
    enqueue(MaScaleProtocol.CHAR_CONTROL, MaScaleProtocol.buildTimeSync(nowMillis))
    enqueue(MaScaleProtocol.CHAR_CONTROL, MaScaleProtocol.buildHistoryDrain())
    DeviceController.scaleConnectionState.value = "Connected — step on scale"
}

/** Routes MA-Scale measurement (1002) and offline history (1003) notifications. */
internal fun ScaleBleManager.dispatchMaScale(
    charUuid: UUID,
    value: ByteArray,
    nowMillis: Long = System.currentTimeMillis(),
) {
    when (charUuid) {
        MaScaleProtocol.CHAR_MEASUREMENT -> handleMaScaleMeasurement(value)
        MaScaleProtocol.CHAR_HISTORY -> handleMaScaleHistory(value, nowMillis)
    }
}

private fun handleMaScaleMeasurement(value: ByteArray) {
    val reading = MaScaleProtocol.decodeMeasurement(value) ?: return
    if (reading.isOverload) {
        DeviceController.scaleConnectionState.value = "Scale overloaded"
        return
    }
    if (reading.weightKg <= 0.0) return
    if (!reading.isStable) {
        DeviceController.onScaleRealtimeWeight(reading.weightKg)
    } else {
        DeviceController.onScaleMeasurement(
            weightKg = reading.weightKg,
            r50 = reading.r50Ohms,
            r500 = reading.r500Ohms,
            segmental = reading.segmental,
        )
    }
}

private fun ScaleBleManager.handleMaScaleHistory(
    value: ByteArray,
    nowMillis: Long,
) {
    val record = MaScaleProtocol.decodeHistory(value) ?: return
    if (record.isEmptySentinel) {
        Log.dev(ScaleBleManager.TAG, "MA-Scale has no buffered offline records")
        return
    }
    val tsValid =
        record.timestampSec > 0L &&
            nowMillis >= record.measuredAtMillis &&
            nowMillis - record.measuredAtMillis <= MAX_STORED_AGE_MILLIS
    if (tsValid && record.weightKg > 0.0) {
        DeviceController.onScaleHistory(
            weightKg = record.weightKg,
            r50 = record.r50Ohms,
            r500 = record.r500Ohms,
            measuredAtMillis = record.measuredAtMillis,
        )
    }
    if (record.recordIndex + 1 >= record.recordTotal) {
        enqueue(MaScaleProtocol.CHAR_CONTROL, MaScaleProtocol.buildHistoryAck(record.recordId))
    }
}
