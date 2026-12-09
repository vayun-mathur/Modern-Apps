package com.vayunmathur.home.network

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import com.vayunmathur.home.protocol.HubBleCodec
import com.vayunmathur.home.protocol.HubBleContract
import com.vayunmathur.home.protocol.HubProvisionStatus
import com.vayunmathur.home.protocol.HubWifiProvision
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

private const val TAG = "HubBleProvisioner"
private const val PREFERRED_MTU = 517

/** One unprovisioned hardware Matter hub advertising over BLE GATT. */
data class BleHubCandidate(
    val address: String,
    val name: String,
    val rssi: Int,
)

/**
 * Internal BLE GATT client owned by [Networking] for first-boot Wi-Fi
 * provisioning of a Wi-Fi-only RW612 Matter hub.
 *
 * Implements the exact GATT contract in [HubBleContract]: scan for
 * [HubBleContract.SERVICE_UUID], connect, enable notifications on
 * [HubBleContract.CHAR_STATUS_UUID], write [HubWifiProvision] JSON to
 * [HubBleContract.CHAR_PROVISION_UUID], and publish live [HubProvisionStatus]
 * frames until the hub joins the LAN.
 */
@SuppressLint("MissingPermission")
internal class HubBleProvisioner(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val bluetoothManager: BluetoothManager? =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private val serviceUuid = UUID.fromString(HubBleContract.SERVICE_UUID)
    private val provisionCharUuid = UUID.fromString(HubBleContract.CHAR_PROVISION_UUID)
    private val statusCharUuid = UUID.fromString(HubBleContract.CHAR_STATUS_UUID)
    private val cccdUuid = UUID.fromString(HubBleContract.CCCD_UUID)

    private val _candidates = MutableStateFlow<List<BleHubCandidate>>(emptyList())
    val candidates: StateFlow<List<BleHubCandidate>> = _candidates.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _provisionStatus = MutableStateFlow<HubProvisionStatus?>(null)
    val provisionStatus: StateFlow<HubProvisionStatus?> = _provisionStatus.asStateFlow()

    private var scanCallback: ScanCallback? = null
    private var activeGatt: BluetoothGatt? = null

    fun isBluetoothReady(): Boolean = adapter?.isEnabled == true

    fun startScan() {
        val scanner =
            adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: run {
                _scanning.value = false
                Log.status(TAG, "Bluetooth LE scanner unavailable")
                return
            }
        if (scanCallback != null) return
        _candidates.value = emptyList()
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(serviceUuid)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        val callback =
            object : ScanCallback() {
                override fun onScanResult(
                    callbackType: Int,
                    result: ScanResult,
                ) {
                    val device = result.device ?: return
                    val name =
                        result.scanRecord?.deviceName
                            ?: runCatching { device.name }.getOrNull()
                            ?: HubBleContract.ADVERTISED_NAME_PREFIX + device.address.takeLast(5)
                    val entry = BleHubCandidate(device.address, name, result.rssi)
                    _candidates.update { list ->
                        (list.filter { it.address != entry.address } + entry).sortedByDescending { it.rssi }
                    }
                }

                override fun onScanFailed(errorCode: Int) {
                    _scanning.value = false
                    scanCallback = null
                    Log.status(TAG, "BLE scan failed: $errorCode")
                }
            }
        scanCallback = callback
        try {
            scanner.startScan(listOf(filter), settings, callback)
            _scanning.value = true
        } catch (e: SecurityException) {
            scanCallback = null
            _scanning.value = false
            Log.status(TAG, "Bluetooth scan permission missing", e)
        }
    }

    fun stopScan() {
        val callback = scanCallback ?: return
        scanCallback = null
        _scanning.value = false
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
    }

    /** Connects over GATT to [address] and writes [request] to start Wi-Fi join. */
    fun provision(
        address: String,
        request: HubWifiProvision,
    ) {
        stopScan()
        closeGatt()
        val device =
            try {
                adapter?.getRemoteDevice(address)
            } catch (_: IllegalArgumentException) {
                null
            } ?: run {
                _provisionStatus.value =
                    HubProvisionStatus(
                        state = HubBleContract.STATE_FAILED,
                        detail = "Hub Bluetooth device not found.",
                    )
                return
            }
        _provisionStatus.value =
            HubProvisionStatus(
                state = HubBleContract.STATE_CONNECTING,
                detail = "Connecting to hub over Bluetooth…",
            )
        val payload = HubBleCodec.encodeProvision(request)
        val callback =
            object : BluetoothGattCallback() {
                override fun onConnectionStateChange(
                    gatt: BluetoothGatt,
                    status: Int,
                    newState: Int,
                ) {
                    if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                        val latest = _provisionStatus.value?.state
                        if (latest != HubBleContract.STATE_CONNECTED) {
                            _provisionStatus.value =
                                HubProvisionStatus(
                                    state = HubBleContract.STATE_FAILED,
                                    detail = "Bluetooth link to hub closed (status $status).",
                                )
                        }
                        closeGatt()
                        return
                    }
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        if (!gatt.requestMtu(PREFERRED_MTU)) {
                            gatt.discoverServices()
                        }
                    }
                }

                override fun onMtuChanged(
                    gatt: BluetoothGatt,
                    mtu: Int,
                    status: Int,
                ) {
                    gatt.discoverServices()
                }

                override fun onServicesDiscovered(
                    gatt: BluetoothGatt,
                    status: Int,
                ) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        failGatt("Service discovery failed (status $status).")
                        return
                    }
                    val service =
                        gatt.getService(serviceUuid) ?: run {
                            failGatt("Hub provisioning service not found.")
                            return
                        }
                    val statusChar = service.getCharacteristic(statusCharUuid)
                    val provisionChar = service.getCharacteristic(provisionCharUuid)
                    if (provisionChar == null) {
                        failGatt("Hub provisioning characteristic missing.")
                        return
                    }
                    if (statusChar != null) {
                        gatt.setCharacteristicNotification(statusChar, true)
                        val cccd = statusChar.getDescriptor(cccdUuid)
                        if (cccd != null) {
                            writeDescriptorCompat(gatt, cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                            return
                        }
                    }
                    writeCharacteristicCompat(gatt, provisionChar, payload)
                }

                override fun onDescriptorWrite(
                    gatt: BluetoothGatt,
                    descriptor: BluetoothGattDescriptor,
                    status: Int,
                ) {
                    val provisionChar = gatt.getService(serviceUuid)?.getCharacteristic(provisionCharUuid)
                    if (provisionChar == null) {
                        failGatt("Hub provisioning characteristic missing.")
                        return
                    }
                    _provisionStatus.value =
                        HubProvisionStatus(
                            state = HubBleContract.STATE_CONNECTING,
                            detail = "Sending Wi-Fi credentials to hub…",
                        )
                    writeCharacteristicCompat(gatt, provisionChar, payload)
                }

                override fun onCharacteristicWrite(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int,
                ) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        failGatt("Hub rejected Wi-Fi credentials (status $status).")
                    } else {
                        _provisionStatus.value =
                            HubProvisionStatus(
                                state = HubBleContract.STATE_CONNECTING,
                                detail = "Hub is joining Wi-Fi…",
                            )
                    }
                }

                override fun onCharacteristicChanged(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray,
                ) {
                    onStatusBytes(characteristic.uuid, value)
                }

                @Deprecated("Deprecated in API 33")
                override fun onCharacteristicChanged(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                ) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        @Suppress("DEPRECATION")
                        val bytes = characteristic.value ?: return
                        onStatusBytes(characteristic.uuid, bytes)
                    }
                }
            }
        try {
            activeGatt = device.connectGatt(appContext, false, callback, android.bluetooth.BluetoothDevice.TRANSPORT_LE)
        } catch (e: SecurityException) {
            _provisionStatus.value =
                HubProvisionStatus(
                    state = HubBleContract.STATE_FAILED,
                    detail = "Bluetooth permission is required to set up the hub.",
                )
            Log.status(TAG, "connectGatt refused", e)
        }
    }

    private fun onStatusBytes(
        uuid: UUID,
        bytes: ByteArray,
    ) {
        if (uuid != statusCharUuid) return
        val decoded = HubBleCodec.decodeStatus(bytes) ?: return
        _provisionStatus.value = decoded
        if (decoded.state == HubBleContract.STATE_CONNECTED || decoded.state == HubBleContract.STATE_FAILED) {
            closeGatt()
        }
    }

    private fun failGatt(detail: String) {
        _provisionStatus.value = HubProvisionStatus(state = HubBleContract.STATE_FAILED, detail = detail)
        closeGatt()
    }

    fun clearStatus() {
        _provisionStatus.value = null
    }

    fun closeGatt() {
        val gatt = activeGatt ?: return
        activeGatt = null
        runCatching { gatt.disconnect() }
        runCatching { gatt.close() }
    }

    fun close() {
        stopScan()
        closeGatt()
    }

    private fun writeDescriptorCompat(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value)
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }

    private fun writeCharacteristicCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        } else {
            @Suppress("DEPRECATION")
            characteristic.value = value
            @Suppress("DEPRECATION")
            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }
    }
}
