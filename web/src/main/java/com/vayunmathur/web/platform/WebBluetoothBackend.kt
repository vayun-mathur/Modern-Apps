package com.vayunmathur.web.platform

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.web.domain.WebBluetoothCharacteristicInfo
import com.vayunmathur.web.domain.WebBluetoothDeviceInfo
import com.vayunmathur.web.domain.WebBluetoothPolicy
import com.vayunmathur.web.domain.WebBluetoothServiceInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.UUID

private const val TAG = "WebBluetoothBackend"
private const val GATT_OP_TIMEOUT_MS = 10_000L

/** Abstraction over an open BLE GATT connection for testability. */
internal interface WebBluetoothGattHandle {
    suspend fun getPrimaryServices(): List<WebBluetoothServiceInfo>
    suspend fun getCharacteristics(serviceUuid: String): List<WebBluetoothCharacteristicInfo>
    suspend fun readCharacteristic(serviceUuid: String, characteristicUuid: String): ByteArray
    suspend fun writeCharacteristic(
        serviceUuid: String,
        characteristicUuid: String,
        data: ByteArray,
        withResponse: Boolean,
    )
    suspend fun setNotifications(serviceUuid: String, characteristicUuid: String, enabled: Boolean)
    fun disconnectAndClose()
}

/** Abstraction over Android BLE scanning and GATT connections for testability. */
internal interface WebBluetoothBackend {
    fun isAvailable(): Boolean
    fun hasScanAndConnectPermissions(): Boolean
    fun startScan(onResult: (WebBluetoothDeviceInfo) -> Unit): () -> Unit
    suspend fun connectGatt(
        deviceId: String,
        onDisconnected: () -> Unit,
        onCharacteristicChanged: (serviceUuid: String, charUuid: String, value: ByteArray) -> Unit,
    ): WebBluetoothGattHandle
}

/** Real Android [BluetoothManager] / [BluetoothGatt] backend. */
internal class AndroidBluetoothBackend(context: Context) : WebBluetoothBackend {
    private val appContext = context.applicationContext
    private val manager: BluetoothManager? = runCatching {
        appContext.getSystemService(BluetoothManager::class.java)
    }.getOrNull()

    private val adapter: BluetoothAdapter? get() = manager?.adapter

    override fun isAvailable(): Boolean =
        appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) &&
            adapter != null

    override fun hasScanAndConnectPermissions(): Boolean {
        val scan = ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_SCAN) ==
            PackageManager.PERMISSION_GRANTED
        val connect = ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        return scan && connect
    }

    @SuppressLint("MissingPermission")
    override fun startScan(onResult: (WebBluetoothDeviceInfo) -> Unit): () -> Unit {
        if (!hasScanAndConnectPermissions()) return {}
        val scanner = runCatching { adapter?.bluetoothLeScanner }.getOrNull() ?: return {}
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                emitResult(result)
            }

            override fun onBatchScanResults(results: List<ScanResult>) {
                results.forEach(::emitResult)
            }

            private fun emitResult(result: ScanResult) {
                val dev = result.device ?: return
                val record = result.scanRecord
                val name = record?.deviceName?.takeIf { it.isNotBlank() }
                    ?: runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() }
                val services = record?.serviceUuids?.map { it.uuid.toString().lowercase() }.orEmpty()
                val mfgIds = buildList {
                    val sparse = record?.manufacturerSpecificData
                    if (sparse != null) {
                        for (i in 0 until sparse.size()) add(sparse.keyAt(i))
                    }
                }
                onResult(
                    WebBluetoothDeviceInfo(
                        id = dev.address,
                        name = name,
                        rssi = result.rssi,
                        advertisedServices = services,
                        manufacturerIds = mfgIds,
                    ),
                )
            }
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        runCatching { scanner.startScan(null, settings, callback) }
            .onFailure { Log.status(TAG, "BLE startScan failed", it) }
        return {
            runCatching { scanner.stopScan(callback) }
                .onFailure { Log.status(TAG, "BLE stopScan failed", it) }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun connectGatt(
        deviceId: String,
        onDisconnected: () -> Unit,
        onCharacteristicChanged: (serviceUuid: String, charUuid: String, value: ByteArray) -> Unit,
    ): WebBluetoothGattHandle {
        if (!hasScanAndConnectPermissions()) {
            throw WebUsbException("SecurityError", "Missing Bluetooth permissions")
        }
        val btAdapter = adapter ?: throw WebUsbException("NotFoundError", "Bluetooth adapter unavailable")
        val remote = runCatching { btAdapter.getRemoteDevice(deviceId) }.getOrNull()
            ?: throw WebUsbException("NotFoundError", "Unknown Bluetooth device: $deviceId")
        val handle = AndroidBluetoothGattHandle(appContext, remote, onDisconnected, onCharacteristicChanged)
        handle.connectAndDiscover()
        return handle
    }
}

@SuppressLint("MissingPermission")
private class AndroidBluetoothGattHandle(
    private val appContext: Context,
    private val device: BluetoothDevice,
    private val onDisconnected: () -> Unit,
    private val onCharacteristicChanged: (String, String, ByteArray) -> Unit,
) : WebBluetoothGattHandle {
    private val opMutex = Mutex()

    @Volatile
    private var gatt: BluetoothGatt? = null

    @Volatile
    private var closed = false

    @Volatile
    private var pendingConnect: CompletableDeferred<Boolean>? = null

    @Volatile
    private var pendingDiscover: CompletableDeferred<Boolean>? = null

    @Volatile
    private var pendingRead: CompletableDeferred<ByteArray>? = null

    @Volatile
    private var pendingWrite: CompletableDeferred<Int>? = null

    @Volatile
    private var pendingDescriptorWrite: CompletableDeferred<Int>? = null

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                pendingConnect?.complete(true)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                pendingConnect?.complete(false)
                failInFlight()
                if (!closed) onDisconnected()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            pendingDiscover?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            val d = pendingRead
            if (status == BluetoothGatt.GATT_SUCCESS) {
                d?.complete(value)
            } else {
                d?.completeExceptionally(WebUsbException("NetworkError", "GATT read failed ($status)"))
            }
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                onCharacteristicRead(g, characteristic, characteristic.value ?: ByteArray(0), status)
            }
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            pendingWrite?.complete(status)
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            pendingDescriptorWrite?.complete(status)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            val svcUuid = characteristic.service?.uuid?.toString()?.lowercase() ?: return
            val charUuid = characteristic.uuid.toString().lowercase()
            onCharacteristicChanged(svcUuid, charUuid, value)
        }

        @Deprecated("Deprecated in API 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                onCharacteristicChanged(g, characteristic, characteristic.value ?: ByteArray(0))
            }
        }
    }

    suspend fun connectAndDiscover() {
        val connectDef = CompletableDeferred<Boolean>()
        pendingConnect = connectDef
        val opened = device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw WebUsbException("NetworkError", "connectGatt returned null")
        gatt = opened
        val connected = runCatching { withTimeout(GATT_OP_TIMEOUT_MS) { connectDef.await() } }.getOrDefault(false)
        pendingConnect = null
        if (!connected) {
            disconnectAndClose()
            throw WebUsbException("NetworkError", "Failed to connect to Bluetooth GATT server")
        }
        val discoverDef = CompletableDeferred<Boolean>()
        pendingDiscover = discoverDef
        if (!opened.discoverServices()) {
            disconnectAndClose()
            throw WebUsbException("NetworkError", "Failed to start GATT service discovery")
        }
        val discovered = runCatching { withTimeout(GATT_OP_TIMEOUT_MS) { discoverDef.await() } }.getOrDefault(false)
        pendingDiscover = null
        if (!discovered) {
            disconnectAndClose()
            throw WebUsbException("NetworkError", "GATT service discovery failed")
        }
    }

    override suspend fun getPrimaryServices(): List<WebBluetoothServiceInfo> {
        val g = requireGatt()
        return g.services.map { svc ->
            WebBluetoothServiceInfo(
                uuid = svc.uuid.toString().lowercase(),
                isPrimary = svc.type == android.bluetooth.BluetoothGattService.SERVICE_TYPE_PRIMARY,
            )
        }
    }

    override suspend fun getCharacteristics(serviceUuid: String): List<WebBluetoothCharacteristicInfo> {
        val svc = requireGatt().getService(UUID.fromString(serviceUuid))
            ?: throw WebUsbException("NotFoundError", "GATT service $serviceUuid not found")
        return svc.characteristics.map { ch ->
            WebBluetoothCharacteristicInfo(
                uuid = ch.uuid.toString().lowercase(),
                serviceUuid = serviceUuid,
                properties = WebBluetoothPolicy.decodeCharacteristicProperties(ch.properties),
            )
        }
    }

    override suspend fun readCharacteristic(serviceUuid: String, characteristicUuid: String): ByteArray =
        opMutex.withLock {
            val g = requireGatt()
            val ch = findCharacteristic(g, serviceUuid, characteristicUuid)
            val def = CompletableDeferred<ByteArray>()
            pendingRead = def
            try {
                if (!g.readCharacteristic(ch)) {
                    throw WebUsbException("NetworkError", "Failed to initiate GATT read")
                }
                withTimeout(GATT_OP_TIMEOUT_MS) { def.await() }
            } finally {
                pendingRead = null
            }
        }

    @Suppress("DEPRECATION")
    override suspend fun writeCharacteristic(
        serviceUuid: String,
        characteristicUuid: String,
        data: ByteArray,
        withResponse: Boolean,
    ) = opMutex.withLock {
        val g = requireGatt()
        val ch = findCharacteristic(g, serviceUuid, characteristicUuid)
        val writeType = if (withResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        val def = CompletableDeferred<Int>()
        pendingWrite = def
        try {
            val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(ch, data, writeType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                ch.writeType = writeType
                ch.value = data
                g.writeCharacteristic(ch)
            }
            if (!started) throw WebUsbException("NetworkError", "Failed to initiate GATT write")
            val status = withTimeout(GATT_OP_TIMEOUT_MS) { def.await() }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                throw WebUsbException("NetworkError", "GATT write failed ($status)")
            }
        } finally {
            pendingWrite = null
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun setNotifications(
        serviceUuid: String,
        characteristicUuid: String,
        enabled: Boolean,
    ) = opMutex.withLock {
        val g = requireGatt()
        val ch = findCharacteristic(g, serviceUuid, characteristicUuid)
        if (!g.setCharacteristicNotification(ch, enabled)) {
            throw WebUsbException("NetworkError", "setCharacteristicNotification failed")
        }
        val cccd = ch.getDescriptor(UUID.fromString(WebBluetoothPolicy.CCCD_UUID)) ?: return@withLock
        val value = when {
            !enabled -> BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ->
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            else -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        val def = CompletableDeferred<Int>()
        pendingDescriptorWrite = def
        try {
            val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, value) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                cccd.value = value
                g.writeDescriptor(cccd)
            }
            if (!started) throw WebUsbException("NetworkError", "Failed to write CCCD descriptor")
            val status = withTimeout(GATT_OP_TIMEOUT_MS) { def.await() }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                throw WebUsbException("NetworkError", "CCCD write failed ($status)")
            }
        } finally {
            pendingDescriptorWrite = null
        }
    }

    override fun disconnectAndClose() {
        closed = true
        failInFlight()
        val g = gatt
        gatt = null
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
    }

    private fun failInFlight() {
        pendingRead?.completeExceptionally(WebUsbException("NetworkError", "GATT disconnected"))
        pendingWrite?.complete(BluetoothGatt.GATT_FAILURE)
        pendingDescriptorWrite?.complete(BluetoothGatt.GATT_FAILURE)
    }

    private fun requireGatt(): BluetoothGatt =
        gatt ?: throw WebUsbException("NetworkError", "GATT Server is disconnected")

    private fun findCharacteristic(
        g: BluetoothGatt,
        serviceUuid: String,
        charUuid: String,
    ): BluetoothGattCharacteristic {
        val svc = g.getService(UUID.fromString(serviceUuid))
            ?: throw WebUsbException("NotFoundError", "GATT service $serviceUuid not found")
        return svc.getCharacteristic(UUID.fromString(charUuid))
            ?: throw WebUsbException("NotFoundError", "GATT characteristic $charUuid not found")
    }
}
