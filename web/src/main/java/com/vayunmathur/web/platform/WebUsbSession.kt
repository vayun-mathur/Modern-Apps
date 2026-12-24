package com.vayunmathur.web.platform

import android.content.Context
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.vayunmathur.web.domain.WebUsbAlternateDescriptor
import com.vayunmathur.web.domain.WebUsbConfigurationDescriptor
import com.vayunmathur.web.domain.WebUsbDeviceInfo
import com.vayunmathur.web.domain.WebUsbEndpointDescriptor
import com.vayunmathur.web.domain.WebUsbInterfaceDescriptor
import com.vayunmathur.web.domain.WebUsbPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

private const val CONTROL_TIMEOUT_MS = 5_000
private const val BULK_CHUNK_BYTES = 16_384
private const val MAX_TRANSFER_BYTES = 16 * 1024 * 1024

/** Structured W3C WebUSB error mapped to `DOMException(message, domName)` in JS. */
internal class WebUsbException(
    val domName: String,
    override val message: String,
) : Exception(message)

internal data class WebUsbInResult(
    val status: String,
    val data: ByteArray,
)

internal data class WebUsbOutResult(
    val status: String,
    val bytesWritten: Int,
)

/** Abstraction over an open Android [UsbDeviceConnection] for testability. */
internal interface WebUsbDeviceHandle {
    val rawDescriptors: ByteArray?
    fun setConfiguration(configurationValue: Int): Boolean
    fun claimInterface(interfaceNumber: Int, alternateSetting: Int): Boolean
    fun releaseInterface(interfaceNumber: Int): Boolean
    fun setInterface(interfaceNumber: Int, alternateSetting: Int): Boolean
    fun controlTransfer(
        requestType: Int,
        request: Int,
        value: Int,
        index: Int,
        buffer: ByteArray?,
        length: Int,
        timeoutMs: Int,
    ): Int

    fun bulkTransferIn(endpointNumber: Int, length: Int): WebUsbInResult
    fun bulkTransferOut(endpointNumber: Int, data: ByteArray): WebUsbOutResult
    fun close()
}

/** Abstraction over Android [UsbManager] for testability. */
internal interface WebUsbBackend {
    fun listDevices(): List<WebUsbDeviceInfo>
    fun findDevice(deviceId: Int): WebUsbDeviceInfo?
    fun hasPermission(deviceId: Int): Boolean
    fun openDevice(deviceId: Int): WebUsbDeviceHandle?
    fun rawUsbDevice(deviceId: Int): UsbDevice? = null
}

/** Real Android [UsbManager] backend. */
internal class AndroidUsbBackend(context: Context) : WebUsbBackend {
    private val appContext = context.applicationContext
    val usbManager: UsbManager? = runCatching {
        appContext.getSystemService(UsbManager::class.java)
    }.getOrNull()

    override fun listDevices(): List<WebUsbDeviceInfo> {
        val mgr = usbManager ?: return emptyList()
        return runCatching { mgr.deviceList.values.map { toDeviceInfo(it, mgr) } }
            .getOrDefault(emptyList())
    }

    override fun findDevice(deviceId: Int): WebUsbDeviceInfo? {
        val mgr = usbManager ?: return null
        val dev = rawUsbDevice(deviceId) ?: return null
        return toDeviceInfo(dev, mgr)
    }

    override fun hasPermission(deviceId: Int): Boolean {
        val mgr = usbManager ?: return false
        val dev = rawUsbDevice(deviceId) ?: return false
        return runCatching { mgr.hasPermission(dev) }.getOrDefault(false)
    }

    override fun rawUsbDevice(deviceId: Int): UsbDevice? {
        val mgr = usbManager ?: return null
        return runCatching { mgr.deviceList.values.firstOrNull { it.deviceId == deviceId } }.getOrNull()
    }

    override fun openDevice(deviceId: Int): WebUsbDeviceHandle? {
        val mgr = usbManager ?: return null
        val dev = rawUsbDevice(deviceId) ?: return null
        val conn = runCatching { mgr.openDevice(dev) }.getOrNull() ?: return null
        return AndroidUsbDeviceHandle(dev, conn)
    }

    private fun toDeviceInfo(device: UsbDevice, mgr: UsbManager): WebUsbDeviceInfo {
        val permitted = runCatching { mgr.hasPermission(device) }.getOrDefault(false)
        // Android 10+ throws SecurityException from UsbDevice.serialNumber without USB permission.
        val serial = if (permitted) runCatching { device.serialNumber }.getOrNull() else null
        val (usbMajor, usbMinor, usbSubminor) = WebUsbPolicy.parseUsbVersion(
            runCatching { device.version }.getOrNull(),
        )
        val configurations = buildConfigurations(device)
        return WebUsbDeviceInfo(
            deviceKey = WebUsbPolicy.buildDeviceKey(
                vendorId = device.vendorId,
                productId = device.productId,
                serialNumber = serial,
                deviceName = device.deviceName,
            ),
            deviceId = device.deviceId,
            deviceName = device.deviceName,
            vendorId = device.vendorId and 0xFFFF,
            productId = device.productId and 0xFFFF,
            deviceClass = device.deviceClass and 0xFF,
            deviceSubclass = device.deviceSubclass and 0xFF,
            deviceProtocol = device.deviceProtocol and 0xFF,
            usbVersionMajor = usbMajor,
            usbVersionMinor = usbMinor,
            usbVersionSubminor = usbSubminor,
            manufacturerName = runCatching { device.manufacturerName }.getOrNull(),
            productName = runCatching { device.productName }.getOrNull(),
            serialNumber = serial,
            configurations = configurations,
        )
    }

    private fun buildConfigurations(device: UsbDevice): List<WebUsbConfigurationDescriptor> {
        val configCount = device.configurationCount
        if (configCount > 0) {
            return (0 until configCount).map { idx ->
                val cfg = device.getConfiguration(idx)
                val ifaces = (0 until cfg.interfaceCount).map { cfg.getInterface(it) }
                WebUsbConfigurationDescriptor(
                    configurationValue = cfg.id,
                    configurationName = runCatching { cfg.name }.getOrNull(),
                    interfaces = groupInterfaces(ifaces),
                )
            }
        }
        val fallbackIfaces = (0 until device.interfaceCount).map { device.getInterface(it) }
        if (fallbackIfaces.isEmpty()) return emptyList()
        return listOf(
            WebUsbConfigurationDescriptor(
                configurationValue = 1,
                interfaces = groupInterfaces(fallbackIfaces),
            ),
        )
    }

    private fun groupInterfaces(rawInterfaces: List<UsbInterface>): List<WebUsbInterfaceDescriptor> {
        val grouped = LinkedHashMap<Int, MutableList<UsbInterface>>()
        for (iface in rawInterfaces) {
            grouped.getOrPut(iface.id) { mutableListOf() }.add(iface)
        }
        return grouped.entries.map { (ifaceNumber, alts) ->
            val altDescriptors = alts
                .sortedBy { it.alternateSetting }
                .map { alt ->
                    val endpoints = (0 until alt.endpointCount).map { epIdx ->
                        val ep = alt.getEndpoint(epIdx)
                        WebUsbEndpointDescriptor(
                            endpointNumber = WebUsbPolicy.parseEndpointNumber(ep.address),
                            direction = WebUsbPolicy.parseEndpointDirection(ep.address),
                            type = WebUsbPolicy.parseEndpointType(ep.attributes),
                            packetSize = ep.maxPacketSize,
                            address = ep.address and 0xFF,
                        )
                    }
                    WebUsbAlternateDescriptor(
                        alternateSetting = alt.alternateSetting,
                        interfaceClass = alt.interfaceClass and 0xFF,
                        interfaceSubclass = alt.interfaceSubclass and 0xFF,
                        interfaceProtocol = alt.interfaceProtocol and 0xFF,
                        interfaceName = runCatching { alt.name }.getOrNull(),
                        endpoints = endpoints,
                    )
                }
            WebUsbInterfaceDescriptor(
                interfaceNumber = ifaceNumber,
                alternates = altDescriptors,
                selectedAlternateSetting = altDescriptors.firstOrNull()?.alternateSetting ?: 0,
            )
        }
    }
}

private class AndroidUsbDeviceHandle(
    private val device: UsbDevice,
    private val connection: UsbDeviceConnection,
) : WebUsbDeviceHandle {
    private val stateLock = Any()
    private var activeConfig: UsbConfiguration? =
        if (device.configurationCount > 0) device.getConfiguration(0) else null
    private val claimed = mutableMapOf<Int, UsbInterface>()

    override val rawDescriptors: ByteArray?
        get() = runCatching { connection.rawDescriptors }.getOrNull()

    override fun setConfiguration(configurationValue: Int): Boolean {
        val cfg = (0 until device.configurationCount)
            .map { device.getConfiguration(it) }
            .firstOrNull { it.id == configurationValue }
            ?: return false
        synchronized(stateLock) {
            claimed.values.forEach { runCatching { connection.releaseInterface(it) } }
            claimed.clear()
            val ok = connection.setConfiguration(cfg)
            if (ok) activeConfig = cfg
            return ok
        }
    }

    override fun claimInterface(interfaceNumber: Int, alternateSetting: Int): Boolean {
        val iface = findInterface(interfaceNumber, alternateSetting) ?: return false
        synchronized(stateLock) {
            if (claimed.containsKey(interfaceNumber)) return true
            val ok = connection.claimInterface(iface, true)
            if (ok) claimed[interfaceNumber] = iface
            return ok
        }
    }

    override fun releaseInterface(interfaceNumber: Int): Boolean {
        synchronized(stateLock) {
            val iface = claimed.remove(interfaceNumber) ?: return true
            return runCatching { connection.releaseInterface(iface) }.getOrDefault(false)
        }
    }

    override fun setInterface(interfaceNumber: Int, alternateSetting: Int): Boolean {
        val iface = findInterface(interfaceNumber, alternateSetting) ?: return false
        synchronized(stateLock) {
            if (!claimed.containsKey(interfaceNumber)) return false
            val ok = connection.setInterface(iface)
            if (ok) claimed[interfaceNumber] = iface
            return ok
        }
    }

    override fun controlTransfer(
        requestType: Int,
        request: Int,
        value: Int,
        index: Int,
        buffer: ByteArray?,
        length: Int,
        timeoutMs: Int,
    ): Int = connection.controlTransfer(requestType, request, value, index, buffer, length, timeoutMs)

    override fun bulkTransferIn(endpointNumber: Int, length: Int): WebUsbInResult {
        val ep = findClaimedEndpoint(endpointNumber, UsbConstants.USB_DIR_IN)
            ?: throw WebUsbException("NotFoundError", "IN endpoint $endpointNumber is not on a claimed interface")
        if (length == 0) {
            val n = connection.bulkTransfer(ep, ByteArray(0), 0, 0)
            return if (n >= 0) WebUsbInResult("ok", ByteArray(0)) else WebUsbInResult("stall", ByteArray(0))
        }
        val out = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val chunk = minOf(length - offset, BULK_CHUNK_BYTES)
            val n = connection.bulkTransfer(ep, out, offset, chunk, 0)
            if (n < 0) {
                if (offset > 0) return WebUsbInResult("ok", out.copyOf(offset))
                return WebUsbInResult("stall", ByteArray(0))
            }
            offset += n
            // A short packet (< chunk size) signals the end of a USB bulk transfer.
            if (n < chunk) break
        }
        return WebUsbInResult("ok", if (offset == out.size) out else out.copyOf(offset))
    }

    override fun bulkTransferOut(endpointNumber: Int, data: ByteArray): WebUsbOutResult {
        val ep = findClaimedEndpoint(endpointNumber, UsbConstants.USB_DIR_OUT)
            ?: throw WebUsbException("NotFoundError", "OUT endpoint $endpointNumber is not on a claimed interface")
        if (data.isEmpty()) {
            val n = connection.bulkTransfer(ep, data, 0, 0)
            return if (n >= 0) WebUsbOutResult("ok", 0) else WebUsbOutResult("stall", 0)
        }
        var offset = 0
        while (offset < data.size) {
            val chunk = minOf(data.size - offset, BULK_CHUNK_BYTES)
            val n = connection.bulkTransfer(ep, data, offset, chunk, 0)
            if (n < 0) {
                return WebUsbOutResult("stall", offset)
            }
            offset += n
            if (n == 0) break
        }
        return WebUsbOutResult("ok", offset)
    }

    override fun close() {
        synchronized(stateLock) {
            claimed.values.forEach { runCatching { connection.releaseInterface(it) } }
            claimed.clear()
        }
        runCatching { connection.close() }
    }

    private fun findInterface(interfaceNumber: Int, alternateSetting: Int): UsbInterface? {
        val cfg = synchronized(stateLock) { activeConfig }
        if (cfg != null) {
            for (i in 0 until cfg.interfaceCount) {
                val iface = cfg.getInterface(i)
                if (iface.id == interfaceNumber && iface.alternateSetting == alternateSetting) {
                    return iface
                }
            }
        }
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.id == interfaceNumber && iface.alternateSetting == alternateSetting) {
                return iface
            }
        }
        return null
    }

    private fun findClaimedEndpoint(endpointNumber: Int, direction: Int): UsbEndpoint? {
        val ifaces = synchronized(stateLock) { claimed.values.toList() }
        for (iface in ifaces) {
            for (i in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(i)
                if (ep.endpointNumber == endpointNumber && ep.direction == direction) {
                    return ep
                }
            }
        }
        return null
    }
}

/**
 * Manages open USB device handles and executes all USB I/O off the main thread on [ioDispatcher].
 *
 * Transfers on different endpoints (e.g. concurrent bulk IN read loop + bulk OUT writes used by
 * ADB-over-WebUSB and serial tools) run concurrently on [ioDispatcher] without mutual blocking.
 */
internal class WebUsbSession(
    private val backend: WebUsbBackend,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private class OpenDeviceState(
        val handle: WebUsbDeviceHandle,
        var activeConfigurationValue: Int?,
        val claimedInterfaces: MutableSet<Int> = mutableSetOf(),
        val selectedAlternates: MutableMap<Int, Int> = mutableMapOf(),
        val rawVersions: Pair<Triple<Int, Int, Int>, Triple<Int, Int, Int>>? =
            WebUsbPolicy.parseRawDeviceVersions(handle.rawDescriptors),
    )

    private val openDevices = ConcurrentHashMap<Int, OpenDeviceState>()

    fun isOpen(deviceId: Int): Boolean = openDevices.containsKey(deviceId)

    fun openDeviceIds(): Set<Int> = openDevices.keys.toSet()

    fun snapshotFor(base: WebUsbDeviceInfo): WebUsbDeviceInfo {
        val state = openDevices[base.deviceId] ?: return base
        synchronized(state) {
            val (usbVer, devVer) = state.rawVersions ?: (
                Triple(base.usbVersionMajor, base.usbVersionMinor, base.usbVersionSubminor) to
                    Triple(base.deviceVersionMajor, base.deviceVersionMinor, base.deviceVersionSubminor)
                )
            val activeCfg = state.activeConfigurationValue
            val updatedConfigs = base.configurations.map { cfg ->
                val isActive = cfg.configurationValue == activeCfg
                cfg.copy(
                    interfaces = cfg.interfaces.map { iface ->
                        val alt = if (isActive) {
                            state.selectedAlternates[iface.interfaceNumber]
                                ?: iface.alternates.firstOrNull()?.alternateSetting
                                ?: 0
                        } else {
                            iface.selectedAlternateSetting
                        }
                        iface.copy(
                            claimed = isActive && (iface.interfaceNumber in state.claimedInterfaces),
                            selectedAlternateSetting = alt,
                        )
                    },
                )
            }
            return base.copy(
                opened = true,
                activeConfigurationValue = activeCfg,
                usbVersionMajor = usbVer.first,
                usbVersionMinor = usbVer.second,
                usbVersionSubminor = usbVer.third,
                deviceVersionMajor = devVer.first,
                deviceVersionMinor = devVer.second,
                deviceVersionSubminor = devVer.third,
                configurations = updatedConfigs,
            )
        }
    }

    suspend fun open(deviceId: Int): WebUsbDeviceInfo = withContext(ioDispatcher) {
        val info = backend.findDevice(deviceId)
            ?: throw WebUsbException("NotFoundError", "USB device $deviceId is not attached")
        if (!backend.hasPermission(deviceId)) {
            throw WebUsbException("SecurityError", "Missing Android USB permission for device")
        }
        openDevices[deviceId]?.let { return@withContext snapshotFor(info) }
        val handle = backend.openDevice(deviceId)
            ?: throw WebUsbException("NetworkError", "Failed to open USB device")
        val defaultConfig = info.configurations.firstOrNull()?.configurationValue
        val state = OpenDeviceState(handle = handle, activeConfigurationValue = defaultConfig)
        val existing = openDevices.putIfAbsent(deviceId, state)
        if (existing != null) {
            handle.close()
        }
        snapshotFor(info)
    }

    suspend fun close(deviceId: Int) = withContext(ioDispatcher) {
        closeDeviceSync(deviceId)
    }

    fun closeDeviceSync(deviceId: Int) {
        val state = openDevices.remove(deviceId) ?: return
        synchronized(state) {
            state.claimedInterfaces.clear()
            state.selectedAlternates.clear()
        }
        state.handle.close()
    }

    fun closeAll() {
        val ids = openDevices.keys.toList()
        ids.forEach(::closeDeviceSync)
    }

    suspend fun selectConfiguration(deviceId: Int, configurationValue: Int): WebUsbDeviceInfo =
        withContext(ioDispatcher) {
            val state = requireOpen(deviceId)
            val info = backend.findDevice(deviceId)
                ?: throw WebUsbException("NotFoundError", "USB device is disconnected")
            if (info.configurations.none { it.configurationValue == configurationValue }) {
                throw WebUsbException("NotFoundError", "Configuration $configurationValue not found")
            }
            val ok = state.handle.setConfiguration(configurationValue)
            if (!ok) {
                throw WebUsbException("NetworkError", "Failed to select configuration $configurationValue")
            }
            synchronized(state) {
                state.activeConfigurationValue = configurationValue
                state.claimedInterfaces.clear()
                state.selectedAlternates.clear()
            }
            snapshotFor(info)
        }

    suspend fun claimInterface(deviceId: Int, interfaceNumber: Int): WebUsbDeviceInfo =
        withContext(ioDispatcher) {
            val state = requireOpen(deviceId)
            val info = backend.findDevice(deviceId)
                ?: throw WebUsbException("NotFoundError", "USB device is disconnected")
            val alt = synchronized(state) { state.selectedAlternates[interfaceNumber] ?: 0 }
            val ok = state.handle.claimInterface(interfaceNumber, alt)
            if (!ok) {
                throw WebUsbException("NetworkError", "Unable to claim interface $interfaceNumber")
            }
            synchronized(state) {
                state.claimedInterfaces.add(interfaceNumber)
                state.selectedAlternates.putIfAbsent(interfaceNumber, alt)
            }
            snapshotFor(info)
        }

    suspend fun releaseInterface(deviceId: Int, interfaceNumber: Int): WebUsbDeviceInfo =
        withContext(ioDispatcher) {
            val state = requireOpen(deviceId)
            val info = backend.findDevice(deviceId)
                ?: throw WebUsbException("NotFoundError", "USB device is disconnected")
            state.handle.releaseInterface(interfaceNumber)
            synchronized(state) {
                state.claimedInterfaces.remove(interfaceNumber)
                state.selectedAlternates.remove(interfaceNumber)
            }
            snapshotFor(info)
        }

    suspend fun selectAlternateInterface(
        deviceId: Int,
        interfaceNumber: Int,
        alternateSetting: Int,
    ): WebUsbDeviceInfo = withContext(ioDispatcher) {
        val state = requireOpen(deviceId)
        val info = backend.findDevice(deviceId)
            ?: throw WebUsbException("NotFoundError", "USB device is disconnected")
        val isClaimed = synchronized(state) { interfaceNumber in state.claimedInterfaces }
        if (!isClaimed) {
            throw WebUsbException("InvalidStateError", "Interface $interfaceNumber must be claimed first")
        }
        val ok = state.handle.setInterface(interfaceNumber, alternateSetting)
        if (!ok) {
            throw WebUsbException("NetworkError", "Failed to select alternate $alternateSetting")
        }
        synchronized(state) {
            state.selectedAlternates[interfaceNumber] = alternateSetting
        }
        snapshotFor(info)
    }

    suspend fun controlTransferIn(
        deviceId: Int,
        requestType: String,
        recipient: String,
        request: Int,
        value: Int,
        index: Int,
        length: Int,
    ): WebUsbInResult = withContext(ioDispatcher) {
        if (length !in 0..MAX_TRANSFER_BYTES) {
            throw WebUsbException("TypeError", "Invalid transfer length: $length")
        }
        val state = requireOpen(deviceId)
        val bmRequestType = try {
            WebUsbPolicy.packControlRequestType("in", requestType, recipient)
        } catch (e: IllegalArgumentException) {
            throw WebUsbException("TypeError", e.message ?: "Invalid control transfer setup")
        }
        val buf = if (length > 0) ByteArray(length) else null
        val n = state.handle.controlTransfer(
            requestType = bmRequestType,
            request = request and 0xFF,
            value = value and 0xFFFF,
            index = index and 0xFFFF,
            buffer = buf,
            length = length,
            timeoutMs = CONTROL_TIMEOUT_MS,
        )
        if (n < 0) {
            if (!isOpen(deviceId) || backend.findDevice(deviceId) == null) {
                throw WebUsbException("NetworkError", "USB device disconnected during transfer")
            }
            WebUsbInResult("stall", ByteArray(0))
        } else {
            val out = if (buf == null || n == 0) ByteArray(0) else buf.copyOf(n)
            WebUsbInResult("ok", out)
        }
    }

    suspend fun controlTransferOut(
        deviceId: Int,
        requestType: String,
        recipient: String,
        request: Int,
        value: Int,
        index: Int,
        data: ByteArray,
    ): WebUsbOutResult = withContext(ioDispatcher) {
        val state = requireOpen(deviceId)
        val bmRequestType = try {
            WebUsbPolicy.packControlRequestType("out", requestType, recipient)
        } catch (e: IllegalArgumentException) {
            throw WebUsbException("TypeError", e.message ?: "Invalid control transfer setup")
        }
        val buf = if (data.isNotEmpty()) data else null
        val n = state.handle.controlTransfer(
            requestType = bmRequestType,
            request = request and 0xFF,
            value = value and 0xFFFF,
            index = index and 0xFFFF,
            buffer = buf,
            length = data.size,
            timeoutMs = CONTROL_TIMEOUT_MS,
        )
        if (n < 0) {
            if (!isOpen(deviceId) || backend.findDevice(deviceId) == null) {
                throw WebUsbException("NetworkError", "USB device disconnected during transfer")
            }
            WebUsbOutResult("stall", 0)
        } else {
            WebUsbOutResult("ok", n)
        }
    }

    suspend fun transferIn(deviceId: Int, endpointNumber: Int, length: Int): WebUsbInResult =
        withContext(ioDispatcher) {
            if (length !in 0..MAX_TRANSFER_BYTES) {
                throw WebUsbException("TypeError", "Invalid transfer length: $length")
            }
            val state = requireOpen(deviceId)
            val result = state.handle.bulkTransferIn(endpointNumber, length)
            if (result.status != "ok" && (!isOpen(deviceId) || backend.findDevice(deviceId) == null)) {
                throw WebUsbException("NetworkError", "USB device disconnected during transfer")
            }
            result
        }

    suspend fun transferOut(deviceId: Int, endpointNumber: Int, data: ByteArray): WebUsbOutResult =
        withContext(ioDispatcher) {
            val state = requireOpen(deviceId)
            val result = state.handle.bulkTransferOut(endpointNumber, data)
            if (result.status != "ok" && (!isOpen(deviceId) || backend.findDevice(deviceId) == null)) {
                throw WebUsbException("NetworkError", "USB device disconnected during transfer")
            }
            result
        }

    suspend fun clearHalt(deviceId: Int, direction: String, endpointNumber: Int) =
        withContext(ioDispatcher) {
            val state = requireOpen(deviceId)
            val wIndex = try {
                WebUsbPolicy.packEndpointAddress(direction, endpointNumber)
            } catch (e: IllegalArgumentException) {
                throw WebUsbException("TypeError", e.message ?: "Invalid endpoint")
            }
            val bmRequestType = WebUsbPolicy.packControlRequestType("out", "standard", "endpoint")
            val n = state.handle.controlTransfer(
                requestType = bmRequestType,
                request = WebUsbPolicy.REQUEST_CLEAR_FEATURE,
                value = WebUsbPolicy.FEATURE_ENDPOINT_HALT,
                index = wIndex,
                buffer = null,
                length = 0,
                timeoutMs = CONTROL_TIMEOUT_MS,
            )
            if (n < 0) {
                throw WebUsbException("NetworkError", "Failed to clear halt on endpoint $endpointNumber")
            }
        }

    suspend fun reset(deviceId: Int): WebUsbDeviceInfo = withContext(ioDispatcher) {
        val prev = requireOpen(deviceId)
        val prevConfig = synchronized(prev) { prev.activeConfigurationValue }
        closeDeviceSync(deviceId)
        val reopened = open(deviceId)
        if (prevConfig != null && reopened.configurations.any { it.configurationValue == prevConfig }) {
            runCatching { selectConfiguration(deviceId, prevConfig) }.getOrElse { reopened }
        } else {
            reopened
        }
    }

    private fun requireOpen(deviceId: Int): OpenDeviceState =
        openDevices[deviceId]
            ?: throw WebUsbException("InvalidStateError", "The device must be opened first")
}
