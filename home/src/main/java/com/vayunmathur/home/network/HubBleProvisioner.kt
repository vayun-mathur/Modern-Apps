package com.vayunmathur.home.network

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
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
private const val ADDRESS_SUFFIX_LENGTH = 5

/** One unprovisioned hardware Matter hub advertising over BLE GATT. */
data class BleHubCandidate(
    val address: String,
    val name: String,
    val rssi: Int,
)

/** Minimal GATT link abstraction so provisioning state transitions are unit-testable on the JVM. */
internal interface BleGattLink {
    fun requestMtu(mtu: Int): Boolean

    fun discoverServices(): Boolean

    fun hasProvisionCharacteristic(
        serviceUuid: UUID,
        provisionCharUuid: UUID,
    ): Boolean

    /**
     * Enables status notifications if the status characteristic + CCCD exist:
     * returns `true` when the CCCD write was queued, `false` when it failed to start,
     * or `null` when no status characteristic/CCCD is present.
     */
    fun enableStatusNotifications(
        serviceUuid: UUID,
        statusCharUuid: UUID,
        cccdUuid: UUID,
    ): Boolean?

    fun writeProvisionPayload(
        serviceUuid: UUID,
        provisionCharUuid: UUID,
        payload: ByteArray,
    ): Boolean

    fun disconnect()

    fun close()
}

/**
 * Thread-safe BLE GATT provisioning state machine shared by [HubBleProvisioner]
 * and its unit tests. Tracks a monotonic generation per attempt so stale Binder
 * callbacks from a closed or superseded GATT link can never close a newer link
 * or clobber terminal [HubProvisionStatus] states.
 */
internal class BleProvisionController(
    private val serviceUuid: UUID = UUID.fromString(HubBleContract.SERVICE_UUID),
    private val provisionCharUuid: UUID = UUID.fromString(HubBleContract.CHAR_PROVISION_UUID),
    private val statusCharUuid: UUID = UUID.fromString(HubBleContract.CHAR_STATUS_UUID),
    private val cccdUuid: UUID = UUID.fromString(HubBleContract.CCCD_UUID),
) {
    private enum class GattStep {
        CONNECTING,
        MTU_REQUESTED,
        SERVICES_DISCOVERING,
        NOTIFICATIONS_ENABLING,
        CREDENTIALS_WRITING,
        AWAITING_STATUS,
        DONE,
    }

    private val gattLock = Any()
    private var activeGeneration: Long = 0L
    private var activeLink: BleGattLink? = null
    private var pendingPayload: ByteArray = ByteArray(0)
    private var step: GattStep = GattStep.DONE

    private val _provisionStatus = MutableStateFlow<HubProvisionStatus?>(null)
    val provisionStatus: StateFlow<HubProvisionStatus?> = _provisionStatus.asStateFlow()

    fun startProvision(
        payload: ByteArray,
        connect: (generation: Long) -> BleGattLink?,
    ) {
        val generation: Long
        val previous: BleGattLink?
        synchronized(gattLock) {
            generation = ++activeGeneration
            previous = activeLink
            activeLink = null
            pendingPayload = payload
            step = GattStep.CONNECTING
            _provisionStatus.value =
                HubProvisionStatus(
                    state = HubBleContract.STATE_CONNECTING,
                    detail = "Connecting to hub over Bluetooth…",
                )
        }
        closeLinkQuietly(previous)
        val opened =
            try {
                connect(generation)
            } catch (e: SecurityException) {
                Log.status(TAG, "connectGatt refused", e)
                failIfCurrent(generation, null, "Bluetooth permission is required to set up the hub.")
                return
            }
        if (opened == null) {
            failIfCurrent(generation, null, "Could not start Bluetooth connection to hub.")
            return
        }
        val keep =
            synchronized(gattLock) {
                if (generation == activeGeneration) {
                    activeLink = opened
                    true
                } else {
                    false
                }
            }
        if (!keep) closeLinkQuietly(opened)
    }

    fun onConnectionStateChange(
        generation: Long,
        link: BleGattLink,
        status: Int,
        newState: Int,
    ) {
        if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
            val toClose =
                synchronized(gattLock) {
                    if (generation != activeGeneration) return@synchronized link
                    val latest = _provisionStatus.value?.state
                    if (latest != HubBleContract.STATE_CONNECTED && latest != HubBleContract.STATE_FAILED) {
                        _provisionStatus.value =
                            HubProvisionStatus(
                                state = HubBleContract.STATE_FAILED,
                                detail = "Bluetooth link to hub closed (status $status).",
                            )
                    }
                    step = GattStep.DONE
                    activeGeneration++
                    val current = activeLink
                    activeLink = null
                    current ?: link
                }
            closeLinkQuietly(toClose)
            if (link !== toClose) closeLinkQuietly(link)
            return
        }
        if (newState == BluetoothProfile.STATE_CONNECTED) {
            val stale = synchronized(gattLock) { generation != activeGeneration }
            if (stale) {
                closeLinkQuietly(link)
                return
            }
            if (!advanceStep(generation, GattStep.MTU_REQUESTED)) return
            try {
                if (!link.requestMtu(PREFERRED_MTU)) {
                    if (!advanceStep(generation, GattStep.SERVICES_DISCOVERING)) return
                    if (!link.discoverServices()) {
                        failIfCurrent(generation, link, "Could not discover hub services.")
                    }
                }
            } catch (e: SecurityException) {
                Log.status(TAG, "Bluetooth permission lost during connect", e)
                failIfCurrent(generation, link, "Bluetooth permission is required to set up the hub.")
            }
        }
    }

    fun onMtuChanged(
        generation: Long,
        link: BleGattLink,
    ) {
        if (!advanceStep(generation, GattStep.SERVICES_DISCOVERING)) return
        try {
            if (!link.discoverServices()) {
                failIfCurrent(generation, link, "Could not discover hub services.")
            }
        } catch (e: SecurityException) {
            Log.status(TAG, "Bluetooth permission lost during service discovery", e)
            failIfCurrent(generation, link, "Bluetooth permission is required to set up the hub.")
        }
    }

    fun onServicesDiscovered(
        generation: Long,
        link: BleGattLink,
        status: Int,
    ) {
        if (!advanceStep(generation, GattStep.NOTIFICATIONS_ENABLING)) return
        if (status != BluetoothGatt.GATT_SUCCESS) {
            failIfCurrent(generation, link, "Service discovery failed (status $status).")
            return
        }
        if (!link.hasProvisionCharacteristic(serviceUuid, provisionCharUuid)) {
            failIfCurrent(generation, link, "Hub provisioning characteristic missing.")
            return
        }
        try {
            when (link.enableStatusNotifications(serviceUuid, statusCharUuid, cccdUuid)) {
                true -> return
                false -> {
                    failIfCurrent(generation, link, "Could not subscribe to hub status.")
                    return
                }
                null -> sendCredentials(generation, link)
            }
        } catch (e: SecurityException) {
            Log.status(TAG, "Bluetooth permission lost enabling notifications", e)
            failIfCurrent(generation, link, "Bluetooth permission is required to set up the hub.")
        }
    }

    fun onDescriptorWrite(
        generation: Long,
        link: BleGattLink,
        status: Int,
    ) {
        if (status != BluetoothGatt.GATT_SUCCESS) {
            if (isBeforeStep(generation, GattStep.CREDENTIALS_WRITING)) {
                failIfCurrent(generation, link, "Could not subscribe to hub status (status $status).")
            }
            return
        }
        sendCredentials(generation, link)
    }

    fun onCharacteristicWrite(
        generation: Long,
        link: BleGattLink,
        status: Int,
    ) {
        if (status != BluetoothGatt.GATT_SUCCESS) {
            if (isBeforeStep(generation, GattStep.DONE)) {
                failIfCurrent(generation, link, "Hub rejected Wi-Fi credentials (status $status).")
            }
            return
        }
        synchronized(gattLock) {
            if (generation != activeGeneration || step.ordinal >= GattStep.AWAITING_STATUS.ordinal) return
            step = GattStep.AWAITING_STATUS
            if (_provisionStatus.value?.state == HubBleContract.STATE_CONNECTING) {
                _provisionStatus.value =
                    HubProvisionStatus(
                        state = HubBleContract.STATE_CONNECTING,
                        detail = "Hub is joining Wi-Fi…",
                    )
            }
        }
    }

    fun onStatusBytes(
        generation: Long,
        link: BleGattLink,
        uuid: UUID,
        bytes: ByteArray,
    ) {
        if (uuid != statusCharUuid) return
        val decoded = HubBleCodec.decodeStatus(bytes) ?: return
        val terminal = decoded.state == HubBleContract.STATE_CONNECTED || decoded.state == HubBleContract.STATE_FAILED
        val toClose =
            synchronized(gattLock) {
                if (generation != activeGeneration) return
                _provisionStatus.value = decoded
                if (!terminal) return
                step = GattStep.DONE
                activeGeneration++
                val current = activeLink
                activeLink = null
                current ?: link
            }
        closeLinkQuietly(toClose)
        if (link !== toClose) closeLinkQuietly(link)
    }

    fun reportFailure(detail: String) {
        val link =
            synchronized(gattLock) {
                activeGeneration++
                step = GattStep.DONE
                val current = activeLink
                activeLink = null
                _provisionStatus.value = HubProvisionStatus(state = HubBleContract.STATE_FAILED, detail = detail)
                current
            }
        closeLinkQuietly(link)
    }

    fun clearStatus() {
        synchronized(gattLock) {
            _provisionStatus.value = null
        }
    }

    fun closeActive() {
        val link =
            synchronized(gattLock) {
                activeGeneration++
                step = GattStep.DONE
                val current = activeLink
                activeLink = null
                current
            }
        closeLinkQuietly(link)
    }

    private fun sendCredentials(
        generation: Long,
        link: BleGattLink,
    ) {
        val payload =
            synchronized(gattLock) {
                if (generation != activeGeneration || step.ordinal >= GattStep.CREDENTIALS_WRITING.ordinal) return
                step = GattStep.CREDENTIALS_WRITING
                _provisionStatus.value =
                    HubProvisionStatus(
                        state = HubBleContract.STATE_CONNECTING,
                        detail = "Sending Wi-Fi credentials to hub…",
                    )
                pendingPayload
            }
        val started =
            try {
                link.writeProvisionPayload(serviceUuid, provisionCharUuid, payload)
            } catch (e: SecurityException) {
                Log.status(TAG, "Bluetooth permission lost writing credentials", e)
                failIfCurrent(generation, link, "Bluetooth permission is required to set up the hub.")
                return
            }
        if (!started) {
            failIfCurrent(generation, link, "Could not send Wi-Fi credentials to hub.")
        }
    }

    private fun advanceStep(
        generation: Long,
        target: GattStep,
    ): Boolean =
        synchronized(gattLock) {
            if (generation != activeGeneration || step.ordinal >= target.ordinal) return false
            step = target
            true
        }

    private fun isBeforeStep(
        generation: Long,
        limit: GattStep,
    ): Boolean = synchronized(gattLock) { generation == activeGeneration && step.ordinal < limit.ordinal }

    private fun failIfCurrent(
        generation: Long,
        link: BleGattLink?,
        detail: String,
    ) {
        val toClose =
            synchronized(gattLock) {
                if (generation != activeGeneration) return
                _provisionStatus.value = HubProvisionStatus(state = HubBleContract.STATE_FAILED, detail = detail)
                step = GattStep.DONE
                activeGeneration++
                val current = activeLink
                activeLink = null
                current ?: link
            }
        closeLinkQuietly(toClose)
        if (link != null && link !== toClose) {
            closeLinkQuietly(link)
        }
    }

    private fun closeLinkQuietly(link: BleGattLink?) {
        if (link == null) return
        runCatching { link.disconnect() }
        runCatching { link.close() }
    }
}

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
    private val controller = BleProvisionController(serviceUuid = serviceUuid)

    private val _candidates = MutableStateFlow<List<BleHubCandidate>>(emptyList())
    val candidates: StateFlow<List<BleHubCandidate>> = _candidates.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    val provisionStatus: StateFlow<HubProvisionStatus?> get() = controller.provisionStatus

    private val scanLock = Any()
    private var scanCallback: ScanCallback? = null

    fun isBluetoothReady(): Boolean = adapter?.isEnabled == true

    fun startScan() {
        stopScan()
        val scanner =
            adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: run {
                _scanning.value = false
                Log.status(TAG, "Bluetooth LE scanner unavailable")
                return
            }
        _candidates.value = emptyList()
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(serviceUuid)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        val callback = createScanCallback()
        synchronized(scanLock) {
            scanCallback = callback
            try {
                scanner.startScan(listOf(filter), settings, callback)
                _scanning.value = true
            } catch (e: SecurityException) {
                scanCallback = null
                _scanning.value = false
                Log.status(TAG, "Bluetooth scan permission missing", e)
            } catch (e: IllegalStateException) {
                scanCallback = null
                _scanning.value = false
                Log.status(TAG, "Bluetooth LE scanner not ready", e)
            }
        }
    }

    fun stopScan() {
        val callback =
            synchronized(scanLock) {
                val current = scanCallback
                scanCallback = null
                _scanning.value = false
                current
            } ?: return
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
    }

    /** Connects over GATT to [address] and writes [request] to start Wi-Fi join. */
    fun provision(
        address: String,
        request: HubWifiProvision,
    ) {
        stopScan()
        val activeAdapter =
            adapter?.takeIf { it.isEnabled } ?: run {
                controller.reportFailure("Turn on Bluetooth to set up the hub.")
                return
            }
        val device =
            try {
                activeAdapter.getRemoteDevice(address)
            } catch (_: IllegalArgumentException) {
                null
            } ?: run {
                controller.reportFailure("Hub Bluetooth device not found.")
                return
            }
        val payload = HubBleCodec.encodeProvision(request)
        controller.startProvision(payload) { generation ->
            val callback = createGattCallback(generation)
            device
                .connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
                ?.let(::AndroidBleGattLink)
        }
    }

    fun clearStatus() = controller.clearStatus()

    fun stopSetup() {
        stopScan()
        controller.closeActive()
    }

    fun close() {
        stopSetup()
    }

    private fun createScanCallback(): ScanCallback =
        object : ScanCallback() {
            override fun onScanResult(
                callbackType: Int,
                result: ScanResult,
            ) {
                if (!synchronized(scanLock) { scanCallback === this }) return
                val device = result.device ?: return
                val name =
                    result.scanRecord?.deviceName
                        ?: runCatching { device.name }.getOrNull()
                        ?: HubBleContract.ADVERTISED_NAME_PREFIX + device.address.takeLast(ADDRESS_SUFFIX_LENGTH)
                val entry = BleHubCandidate(device.address, name, result.rssi)
                _candidates.update { list ->
                    (list.filter { it.address != entry.address } + entry).sortedByDescending { it.rssi }
                }
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
            }

            override fun onScanFailed(errorCode: Int) {
                synchronized(scanLock) {
                    if (scanCallback === this) {
                        scanCallback = null
                        _scanning.value = false
                    }
                }
                Log.status(TAG, "BLE scan failed: $errorCode")
            }
        }

    private fun createGattCallback(generation: Long): BluetoothGattCallback =
        object : BluetoothGattCallback() {
            override fun onConnectionStateChange(
                gatt: BluetoothGatt,
                status: Int,
                newState: Int,
            ) {
                controller.onConnectionStateChange(generation, AndroidBleGattLink(gatt), status, newState)
            }

            override fun onMtuChanged(
                gatt: BluetoothGatt,
                mtu: Int,
                status: Int,
            ) {
                controller.onMtuChanged(generation, AndroidBleGattLink(gatt))
            }

            override fun onServicesDiscovered(
                gatt: BluetoothGatt,
                status: Int,
            ) {
                controller.onServicesDiscovered(generation, AndroidBleGattLink(gatt), status)
            }

            override fun onDescriptorWrite(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int,
            ) {
                controller.onDescriptorWrite(generation, AndroidBleGattLink(gatt), status)
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                controller.onCharacteristicWrite(generation, AndroidBleGattLink(gatt), status)
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                controller.onStatusBytes(generation, AndroidBleGattLink(gatt), characteristic.uuid, value)
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
            ) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    @Suppress("DEPRECATION")
                    val bytes = characteristic.value ?: return
                    controller.onStatusBytes(generation, AndroidBleGattLink(gatt), characteristic.uuid, bytes)
                }
            }
        }

    @SuppressLint("MissingPermission")
    private class AndroidBleGattLink(
        private val gatt: BluetoothGatt,
    ) : BleGattLink {
        override fun requestMtu(mtu: Int): Boolean = gatt.requestMtu(mtu)

        override fun discoverServices(): Boolean = gatt.discoverServices()

        override fun hasProvisionCharacteristic(
            serviceUuid: UUID,
            provisionCharUuid: UUID,
        ): Boolean = gatt.getService(serviceUuid)?.getCharacteristic(provisionCharUuid) != null

        override fun enableStatusNotifications(
            serviceUuid: UUID,
            statusCharUuid: UUID,
            cccdUuid: UUID,
        ): Boolean? {
            val statusChar = gatt.getService(serviceUuid)?.getCharacteristic(statusCharUuid) ?: return null
            val cccd = statusChar.getDescriptor(cccdUuid) ?: return null
            if (!gatt.setCharacteristicNotification(statusChar, true)) return false
            return writeDescriptorCompat(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        }

        override fun writeProvisionPayload(
            serviceUuid: UUID,
            provisionCharUuid: UUID,
            payload: ByteArray,
        ): Boolean {
            val provisionChar = gatt.getService(serviceUuid)?.getCharacteristic(provisionCharUuid) ?: return false
            return writeCharacteristicCompat(provisionChar, payload)
        }

        override fun disconnect() {
            gatt.disconnect()
        }

        override fun close() {
            gatt.close()
        }

        private fun writeDescriptorCompat(
            descriptor: BluetoothGattDescriptor,
            value: ByteArray,
        ): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                descriptor.value = value
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(descriptor)
            }

        private fun writeCharacteristicCompat(
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(
                    characteristic,
                    value,
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
                ) == BluetoothStatusCodes.SUCCESS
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
