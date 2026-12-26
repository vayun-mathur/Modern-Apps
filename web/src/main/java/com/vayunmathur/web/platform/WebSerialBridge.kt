@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.web.platform

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.WebView
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.vayunmathur.library.log.Log
import com.vayunmathur.web.domain.WebSerialDriverKind
import com.vayunmathur.web.domain.WebSerialDrivers
import com.vayunmathur.web.domain.WebSerialEndpoints
import com.vayunmathur.web.domain.WebSerialInputSignals
import com.vayunmathur.web.domain.WebSerialOpenOptions
import com.vayunmathur.web.domain.WebSerialPortFilter
import com.vayunmathur.web.domain.WebSerialPortInfo
import com.vayunmathur.web.domain.WebUsbPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.uuid.Uuid

private const val TAG = "WebSerialBridge"
private const val SERIAL_CONTROL_TIMEOUT_MS = 2_000
private const val EXTRA_SERIAL_DEVICE_ID = "com.vayunmathur.web.WEBSERIAL_DEVICE_ID"

@Serializable
private data class WebSerialRpcRequest(
    val id: Int = 0,
    val op: String = "",
    val deviceId: Int = -1,
    val deviceKey: String = "",
    val filters: List<WebSerialPortFilter> = emptyList(),
    val options: WebSerialOpenOptions? = null,
    val data: String = "",
    val dataTerminalReady: Boolean? = null,
    val requestToSend: Boolean? = null,
    val breakSignal: Boolean? = null,
)

@Serializable
private data class WebSerialRpcError(val name: String, val message: String)

@Serializable
private data class WebSerialRpcResult(
    val ports: List<WebSerialPortInfo>? = null,
    val port: WebSerialPortInfo? = null,
    val signals: WebSerialInputSignals? = null,
)

@Serializable
private data class WebSerialRpcResponse(
    val id: Int,
    val result: WebSerialRpcResult? = null,
    val error: WebSerialRpcError? = null,
)

@Serializable
private data class WebSerialDataEvent(
    val type: String = "data",
    val deviceKey: String,
    val data: String,
)

@Serializable
private data class WebSerialConnectionEvent(
    val type: String = "event",
    val event: String,
    val port: WebSerialPortInfo,
)

/**
 * Per-WebView W3C Web Serial bridge (`navigator.serial`) backed by Android [UsbManager]
 * with built-in CDC-ACM, CP210x, CH340/CH341, FTDI, and PL2303 drivers.
 */
internal class WebSerialBridge(
    context: Context,
    private val isPrivate: Boolean,
    private val permissionStore: WebHardwarePermissionStore = WebHardwarePermissionStore.shared(context),
    private val backend: WebUsbBackend = AndroidUsbBackend(context),
    private val onPickerPrompt: (WebHardwarePickerPrompt?) -> Unit = {},
    private val osPermissionRequester: (suspend (Int) -> Boolean)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val appContext = context.applicationContext
    private val sessionId = Uuid.random().toString()
    private val permissionAction = "${appContext.packageName}.WEBSERIAL_PERMISSION.$sessionId"
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private class OpenPort(
        val deviceId: Int,
        val deviceKey: String,
        val driver: WebSerialDriverKind,
        val endpoints: WebSerialEndpoints,
        val handle: WebUsbDeviceHandle,
        var dtr: Boolean = true,
        var rts: Boolean = true,
        var readJob: Job? = null,
    )

    private val openPorts = ConcurrentHashMap<Int, OpenPort>()
    private val pendingOsPermissions = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
    private val lastKnownKeys = ConcurrentHashMap<Int, WebSerialPortInfo>()
    private val requestCodeGen = AtomicInteger(2000)
    private val navigationGeneration = AtomicInteger(0)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var disposed = false

    @Volatile
    private var currentOrigin: String? = null

    @Volatile
    private var eventSender: ((String) -> Unit)? = null

    private var attachedWebView: WeakReference<WebView>? = null
    private var scriptHandle: ScriptHandler? = null
    private var messageListenerInstalled = false
    private var documentStartInstalled = false
    private var receiverRegistered = false

    private data class ActivePicker(
        val origin: String,
        val filters: List<WebSerialPortFilter>,
        val deferred: CompletableDeferred<WebSerialPortInfo?>,
    )

    private var activePicker: ActivePicker? = null

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (disposed) return
            when (intent.action) {
                permissionAction -> handleOsPermissionBroadcast(intent)
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> handleDeviceAttached(intent)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> handleDeviceDetached(intent)
            }
        }
    }

    fun attach(webView: WebView) {
        if (disposed) return
        attachedWebView = WeakReference(webView)
        registerUsbReceiver()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && !messageListenerInstalled) {
            runCatching {
                WebViewCompat.addWebMessageListener(
                    webView,
                    WebSerialJs.CHANNEL_NAME,
                    setOf("*"),
                ) { _, message, sourceOrigin, isMainFrame, replyProxy ->
                    handleWebMessage(message, sourceOrigin.toString(), isMainFrame, replyProxy)
                }
                messageListenerInstalled = true
            }.onFailure { Log.status(TAG, "WebSerial message listener unavailable", it) }
        }
        if (messageListenerInstalled &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            !documentStartInstalled
        ) {
            runCatching {
                scriptHandle?.remove()
                scriptHandle = null
                scriptHandle = WebViewCompat.addDocumentStartJavaScript(webView, WebSerialJs.SCRIPT, setOf("*"))
                documentStartInstalled = true
            }.onFailure { Log.status(TAG, "WebSerial document-start script rejected", it) }
        }
    }

    fun onNavigationStarted(view: WebView?, url: String?) {
        if (disposed) return
        navigationGeneration.incrementAndGet()
        eventSender = null
        val nextOrigin = WebUsbPolicy.normalizeWebUsbOrigin(url)
        currentOrigin = nextOrigin
        cancelActivePicker()
        closeAllPorts()
        if (view != null && messageListenerInstalled && !documentStartInstalled && nextOrigin != null) {
            runCatching { view.evaluateJavascript(WebSerialJs.SCRIPT, null) }
                .onFailure { Log.status(TAG, "WebSerial fallback injection failed", it) }
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        navigationGeneration.incrementAndGet()
        eventSender = null
        cancelActivePicker()
        pendingOsPermissions.values.forEach { it.complete(false) }
        pendingOsPermissions.clear()
        closeAllPorts()
        if (isPrivate) permissionStore.clearPrivateSession(sessionId)
        runCatching { scriptHandle?.remove() }
        scriptHandle = null
        documentStartInstalled = false
        if (messageListenerInstalled) {
            removeWebMessageListenerSafely(attachedWebView?.get(), WebSerialJs.CHANNEL_NAME)
            messageListenerInstalled = false
        }
        attachedWebView = null
        unregisterUsbReceiver()
        scope.cancel()
    }

    internal fun openPortIds(): Set<Int> = openPorts.keys.toSet()

    private fun handleWebMessage(
        message: WebMessageCompat,
        sourceOrigin: String,
        isMainFrame: Boolean,
        replyProxy: JavaScriptReplyProxy,
    ) {
        val raw = message.data ?: return
        handleRawMessageInternal(raw, sourceOrigin, isMainFrame) { gen ->
            { payload ->
                postWebMessageReplyOnMain(
                    mainHandler = mainHandler,
                    replyProxy = replyProxy,
                    isStillValid = { !disposed && navigationGeneration.get() == gen },
                    payload = payload,
                )
            }
        }
    }

    internal fun handleRawMessage(
        rawJson: String,
        sourceOrigin: String,
        isMainFrame: Boolean,
        send: (String) -> Unit,
    ) {
        handleRawMessageInternal(rawJson, sourceOrigin, isMainFrame) { gen ->
            { payload ->
                if (!disposed && navigationGeneration.get() == gen) {
                    send(payload)
                }
            }
        }
    }

    private fun handleRawMessageInternal(
        rawJson: String,
        sourceOrigin: String,
        isMainFrame: Boolean,
        makeSend: (Int) -> (String) -> Unit,
    ) {
        if (disposed) return
        val req = runCatching { json.decodeFromString<WebSerialRpcRequest>(rawJson) }.getOrNull() ?: return
        val initialGen = navigationGeneration.get()
        val initialSend = makeSend(initialGen)
        if (!isMainFrame) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "Web Serial is only available in top-level frames")
            return
        }
        val origin = WebUsbPolicy.normalizeWebUsbOrigin(sourceOrigin)
        if (origin == null) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "Web Serial requires a secure context")
            return
        }
        val gen = if (currentOrigin != null && currentOrigin != origin) {
            val nextGen = navigationGeneration.incrementAndGet()
            eventSender = null
            closeAllPorts()
            cancelActivePicker()
            nextGen
        } else {
            initialGen
        }
        val send = if (gen == initialGen) initialSend else makeSend(gen)
        currentOrigin = origin
        eventSender = send
        if (req.op == "init") return

        scope.launch {
            try {
                val result = dispatchRpc(origin, req)
                send(json.encodeToString(WebSerialRpcResponse(id = req.id, result = result)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: WebUsbException) {
                sendError(send, req.id, e.domName, e.message)
            } catch (e: Throwable) {
                Log.error(TAG, "WebSerial op '${req.op}' failed", e)
                sendError(send, req.id, "NetworkError", e.message ?: "Serial operation failed")
            }
        }
    }

    private suspend fun dispatchRpc(origin: String, req: WebSerialRpcRequest): WebSerialRpcResult = when (req.op) {
        "getPorts" -> WebSerialRpcResult(ports = authorizedPorts(origin))
        "requestPort" -> WebSerialRpcResult(port = handleRequestPort(origin, req.filters))
        "open" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            val opts = req.options ?: throw WebUsbException("TypeError", "SerialOptions is required")
            WebSerialDrivers.validateOpenOptions(opts)?.let { throw WebUsbException("TypeError", it) }
            openPort(req.deviceId, opts)
            WebSerialRpcResult()
        }
        "write" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            val bytes = decodeBase64(req.data)
            writePort(req.deviceId, bytes)
            WebSerialRpcResult()
        }
        "close" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            withContext(ioDispatcher) { closePortSync(req.deviceId) }
            WebSerialRpcResult()
        }
        "forget" -> {
            withContext(ioDispatcher) { closePortSync(req.deviceId) }
            if (req.deviceKey.isNotBlank()) {
                permissionStore.revoke(WebHardwarePermissionStore.NS_SERIAL, origin, req.deviceKey, isPrivate, sessionId)
            }
            backend.findDevice(req.deviceId)?.let { info ->
                permissionStore.revoke(WebHardwarePermissionStore.NS_SERIAL, origin, info.deviceKey, isPrivate, sessionId)
            }
            WebSerialRpcResult()
        }
        "setSignals" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            setSignals(req.deviceId, req.dataTerminalReady, req.requestToSend, req.breakSignal)
            WebSerialRpcResult()
        }
        "getSignals" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            WebSerialRpcResult(signals = getSignals(req.deviceId))
        }
        else -> throw WebUsbException("NotSupportedError", "Unsupported WebSerial op: ${req.op}")
    }

    private suspend fun handleRequestPort(
        origin: String,
        filters: List<WebSerialPortFilter>,
    ): WebSerialPortInfo {
        cancelActivePicker()
        val deferred = CompletableDeferred<WebSerialPortInfo?>()
        val picker = ActivePicker(origin, filters, deferred)
        activePicker = picker
        publishPickerPrompt(picker)

        val chosen = try {
            deferred.await()
        } finally {
            if (activePicker === picker) {
                activePicker = null
                onPickerPrompt(null)
            }
        } ?: throw WebUsbException("NotFoundError", "No port selected.")

        if (!ensureOsPermission(chosen.deviceId)) {
            throw WebUsbException("NotFoundError", "USB serial permission denied.")
        }
        val refreshed = withContext(ioDispatcher) {
            backend.findDevice(chosen.deviceId)?.let(WebSerialDrivers::toPortInfo)
        } ?: chosen
        lastKnownKeys[refreshed.deviceId] = refreshed
        permissionStore.grant(WebHardwarePermissionStore.NS_SERIAL, origin, refreshed.deviceKey, isPrivate, sessionId)
        return refreshed
    }

    private fun publishPickerPrompt(picker: ActivePicker) {
        val matching = backend.listDevices()
            .mapNotNull(WebSerialDrivers::toPortInfo)
            .filter { WebSerialDrivers.matchesFilters(it, picker.filters) }
        val byKey = matching.associateBy { it.deviceKey }
        onPickerPrompt(
            WebHardwarePickerPrompt(
                kind = WebHardwarePickerKind.SERIAL,
                origin = picker.origin,
                host = BrowserUtils.hostFromUrl(picker.origin).ifBlank { picker.origin },
                items = matching.map { port ->
                    val vidPid = WebUsbPolicy.formatVidPid(port.usbVendorId, port.usbProductId)
                    WebHardwarePickerItem(
                        id = port.deviceKey,
                        title = port.productName?.takeIf { it.isNotBlank() } ?: "Serial port ($vidPid)",
                        subtitle = listOfNotNull(
                            port.manufacturerName?.takeIf { it.isNotBlank() },
                            port.driverName.uppercase(),
                            vidPid,
                        ).joinToString(" • "),
                    )
                },
                onSelect = { id -> picker.deferred.complete(byKey[id]) },
                onCancel = { picker.deferred.complete(null) },
            ),
        )
    }

    private suspend fun openPort(deviceId: Int, options: WebSerialOpenOptions) = withContext(ioDispatcher) {
        if (openPorts.containsKey(deviceId)) {
            throw WebUsbException("InvalidStateError", "Serial port is already open")
        }
        val usbInfo = backend.findDevice(deviceId)
            ?: throw WebUsbException("NotFoundError", "Serial device not attached")
        val driver = WebSerialDrivers.detectDriver(usbInfo)
            ?: throw WebUsbException("NotSupportedError", "Unsupported USB serial adapter")
        val endpoints = WebSerialDrivers.findSerialEndpoints(usbInfo, driver)
            ?: throw WebUsbException("NotSupportedError", "Serial bulk endpoints not found")
        if (!backend.hasPermission(deviceId)) {
            throw WebUsbException("SecurityError", "Missing Android USB permission")
        }
        val handle = backend.openDevice(deviceId)
            ?: throw WebUsbException("NetworkError", "Failed to open USB serial device")

        val claimedCtrl = handle.claimInterface(endpoints.controlInterface, 0)
        val claimedData = if (endpoints.dataInterface != endpoints.controlInterface) {
            handle.claimInterface(endpoints.dataInterface, 0)
        } else {
            claimedCtrl
        }
        if (!claimedData) {
            handle.close()
            throw WebUsbException("NetworkError", "Unable to claim serial USB interface")
        }

        val openCmds = WebSerialDrivers.buildOpenCommands(driver, options, endpoints.controlInterface)
        for (cmd in openCmds) {
            val buf = if (cmd.data.isNotEmpty()) cmd.data else null
            handle.controlTransfer(cmd.requestType, cmd.request, cmd.value, cmd.index, buf, cmd.data.size, SERIAL_CONTROL_TIMEOUT_MS)
        }

        val port = OpenPort(
            deviceId = deviceId,
            deviceKey = usbInfo.deviceKey,
            driver = driver,
            endpoints = endpoints,
            handle = handle,
        )
        openPorts[deviceId] = port
        port.readJob = scope.launch(ioDispatcher) { readLoop(port) }
    }

    private fun readLoop(port: OpenPort) {
        val readLen = maxOf(port.endpoints.inPacketSize, 256)
        while (!disposed && openPorts[port.deviceId] === port && !Thread.currentThread().isInterrupted) {
            val res = runCatching { port.handle.bulkTransferIn(port.endpoints.inEndpointNumber, readLen) }
                .getOrNull() ?: break
            if (res.status != "ok") {
                if (backend.findDevice(port.deviceId) == null) break
                if (runCatching { Thread.sleep(10) }.isFailure) break
                continue
            }
            val payload = if (port.driver == WebSerialDriverKind.FTDI) {
                WebSerialDrivers.stripFtdiStatusHeaders(res.data, port.endpoints.inPacketSize)
            } else {
                res.data
            }
            if (payload.isNotEmpty()) {
                val b64 = Base64.encodeToString(payload, Base64.NO_WRAP)
                eventSender?.invoke(json.encodeToString(WebSerialDataEvent(deviceKey = port.deviceKey, data = b64)))
            }
        }
    }

    private suspend fun writePort(deviceId: Int, data: ByteArray) = withContext(ioDispatcher) {
        val port = openPorts[deviceId]
            ?: throw WebUsbException("InvalidStateError", "Serial port is not open")
        val res = port.handle.bulkTransferOut(port.endpoints.outEndpointNumber, data)
        if (res.status != "ok") {
            throw WebUsbException("NetworkError", "Serial write failed")
        }
    }

    private suspend fun setSignals(
        deviceId: Int,
        dtr: Boolean?,
        rts: Boolean?,
        breakSignal: Boolean?,
    ) = withContext(ioDispatcher) {
        val port = openPorts[deviceId]
            ?: throw WebUsbException("InvalidStateError", "Serial port is not open")
        synchronized(port) {
            if (dtr != null) port.dtr = dtr
            if (rts != null) port.rts = rts
            val cmds = WebSerialDrivers.buildSignalCommands(
                driver = port.driver,
                dtr = port.dtr,
                rts = port.rts,
                breakSignal = breakSignal,
                controlInterface = port.endpoints.controlInterface,
            )
            for (cmd in cmds) {
                val buf = if (cmd.data.isNotEmpty()) cmd.data else null
                val n = port.handle.controlTransfer(
                    cmd.requestType, cmd.request, cmd.value, cmd.index, buf, cmd.data.size, SERIAL_CONTROL_TIMEOUT_MS,
                )
                if (n < 0) throw WebUsbException("NetworkError", "Failed to set serial signals")
            }
        }
    }

    private suspend fun getSignals(deviceId: Int): WebSerialInputSignals = withContext(ioDispatcher) {
        val port = openPorts[deviceId]
            ?: throw WebUsbException("InvalidStateError", "Serial port is not open")
        when (port.driver) {
            WebSerialDriverKind.CP210X -> {
                val buf = ByteArray(1)
                val n = port.handle.controlTransfer(0xC1, 0x08, 0, port.endpoints.controlInterface, buf, 1, SERIAL_CONTROL_TIMEOUT_MS)
                if (n > 0) WebSerialDrivers.decodeModemStatus(port.driver, buf) else WebSerialInputSignals()
            }
            WebSerialDriverKind.FTDI -> {
                val buf = ByteArray(2)
                val n = port.handle.controlTransfer(0xC0, 0x05, 0, port.endpoints.controlInterface + 1, buf, 2, SERIAL_CONTROL_TIMEOUT_MS)
                if (n > 0) WebSerialDrivers.decodeModemStatus(port.driver, buf) else WebSerialInputSignals()
            }
            WebSerialDriverKind.CH34X -> {
                val buf = ByteArray(2)
                val n = port.handle.controlTransfer(0xC0, 0x95, 0x0706, 0, buf, 2, SERIAL_CONTROL_TIMEOUT_MS)
                if (n > 0) WebSerialDrivers.decodeModemStatus(port.driver, buf) else WebSerialInputSignals()
            }
            WebSerialDriverKind.CDC_ACM, WebSerialDriverKind.PL2303 -> WebSerialInputSignals()
        }
    }

    private fun closePortSync(deviceId: Int) {
        val port = openPorts.remove(deviceId) ?: return
        port.readJob?.cancel()
        val closeCmds = WebSerialDrivers.buildCloseCommands(port.driver, port.endpoints.controlInterface)
        for (cmd in closeCmds) {
            runCatching {
                port.handle.controlTransfer(cmd.requestType, cmd.request, cmd.value, cmd.index, null, 0, 500)
            }
        }
        port.handle.close()
    }

    private fun closeAllPorts() {
        openPorts.keys.toList().forEach(::closePortSync)
    }

    private fun authorizedPorts(origin: String): List<WebSerialPortInfo> =
        backend.listDevices()
            .mapNotNull(WebSerialDrivers::toPortInfo)
            .onEach { lastKnownKeys[it.deviceId] = it }
            .filter { port ->
                permissionStore.isGranted(WebHardwarePermissionStore.NS_SERIAL, origin, port.deviceKey, isPrivate, sessionId) &&
                    backend.hasPermission(port.deviceId)
            }

    private fun requireAuthorized(origin: String, deviceId: Int, claimedKey: String) {
        val key = backend.findDevice(deviceId)?.deviceKey ?: claimedKey
        if (key.isBlank() ||
            !permissionStore.isGranted(WebHardwarePermissionStore.NS_SERIAL, origin, key, isPrivate, sessionId)
        ) {
            throw WebUsbException("SecurityError", "Access denied for serial port")
        }
    }

    private suspend fun ensureOsPermission(deviceId: Int): Boolean {
        if (backend.hasPermission(deviceId)) return true
        osPermissionRequester?.let { return it(deviceId) }
        val androidBackend = backend as? AndroidUsbBackend ?: return false
        val mgr = androidBackend.usbManager ?: return false
        val rawDevice = androidBackend.rawUsbDevice(deviceId) ?: return false

        val deferred = CompletableDeferred<Boolean>()
        pendingOsPermissions.put(deviceId, deferred)?.complete(false)
        val intent = Intent(permissionAction)
            .setPackage(appContext.packageName)
            .putExtra(EXTRA_SERIAL_DEVICE_ID, deviceId)
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            requestCodeGen.incrementAndGet(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        runCatching { mgr.requestPermission(rawDevice, pendingIntent) }.onFailure { e ->
            Log.error(TAG, "UsbManager.requestPermission failed", e)
            pendingOsPermissions.remove(deviceId)
            deferred.complete(false)
        }
        return deferred.await()
    }

    private fun handleOsPermissionBroadcast(intent: Intent) {
        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
        val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        val deviceId = device?.deviceId ?: intent.getIntExtra(EXTRA_SERIAL_DEVICE_ID, -1)
        if (deviceId != -1) pendingOsPermissions.remove(deviceId)?.complete(granted)
    }

    private fun handleDeviceAttached(intent: Intent) {
        activePicker?.let(::publishPickerPrompt)
        val origin = currentOrigin ?: return
        val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java) ?: return
        val info = backend.findDevice(device.deviceId)?.let(WebSerialDrivers::toPortInfo) ?: return
        if (permissionStore.isGranted(WebHardwarePermissionStore.NS_SERIAL, origin, info.deviceKey, isPrivate, sessionId) &&
            backend.hasPermission(info.deviceId)
        ) {
            eventSender?.invoke(json.encodeToString(WebSerialConnectionEvent(event = "connect", port = info)))
        }
    }

    private fun handleDeviceDetached(intent: Intent) {
        activePicker?.let(::publishPickerPrompt)
        val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java) ?: return
        val wasOpen = openPorts.containsKey(device.deviceId)
        closePortSync(device.deviceId)
        val origin = currentOrigin ?: return
        val known = lastKnownKeys.remove(device.deviceId)
        if (known != null && (wasOpen || permissionStore.isGranted(WebHardwarePermissionStore.NS_SERIAL, origin, known.deviceKey, isPrivate, sessionId))) {
            eventSender?.invoke(json.encodeToString(WebSerialConnectionEvent(event = "disconnect", port = known)))
        }
    }

    private fun cancelActivePicker() {
        val prev = activePicker
        activePicker = null
        if (prev != null) {
            prev.deferred.complete(null)
            onPickerPrompt(null)
        }
    }

    private fun registerUsbReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(permissionAction)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        runCatching {
            ContextCompat.registerReceiver(appContext, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }.onFailure { Log.status(TAG, "failed to register serial USB receiver", it) }
    }

    private fun unregisterUsbReceiver() {
        if (!receiverRegistered) return
        receiverRegistered = false
        runCatching { appContext.unregisterReceiver(usbReceiver) }
    }

    private fun decodeBase64(data: String): ByteArray {
        if (data.isEmpty()) return ByteArray(0)
        return try {
            Base64.decode(data, Base64.DEFAULT)
        } catch (e: IllegalArgumentException) {
            throw WebUsbException("TypeError", "Invalid base64 payload")
        }
    }

    private fun sendError(send: (String) -> Unit, id: Int, name: String, message: String) {
        send(json.encodeToString(WebSerialRpcResponse(id = id, error = WebSerialRpcError(name, message))))
    }
}
