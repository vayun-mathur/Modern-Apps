@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.web.platform

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.vayunmathur.library.log.Log
import com.vayunmathur.web.domain.WebBluetoothCharacteristicInfo
import com.vayunmathur.web.domain.WebBluetoothDeviceInfo
import com.vayunmathur.web.domain.WebBluetoothLeScanFilter
import com.vayunmathur.web.domain.WebBluetoothPolicy
import com.vayunmathur.web.domain.WebBluetoothServiceInfo
import com.vayunmathur.web.domain.WebUsbPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.uuid.Uuid

private const val TAG = "WebBluetoothBridge"

@Serializable
private data class WebBluetoothRpcRequest(
    val id: Int = 0,
    val op: String = "",
    val deviceId: String = "",
    val filters: List<WebBluetoothLeScanFilter> = emptyList(),
    val optionalServices: List<String> = emptyList(),
    val acceptAllDevices: Boolean = false,
    val serviceUuid: String = "",
    val characteristicUuid: String = "",
    val data: String = "",
    val withResponse: Boolean = true,
)

@Serializable
private data class WebBluetoothRpcError(val name: String, val message: String)

@Serializable
private data class WebBluetoothRpcResult(
    val available: Boolean? = null,
    val devices: List<WebBluetoothDeviceInfo>? = null,
    val device: WebBluetoothDeviceInfo? = null,
    val services: List<WebBluetoothServiceInfo>? = null,
    val service: WebBluetoothServiceInfo? = null,
    val characteristics: List<WebBluetoothCharacteristicInfo>? = null,
    val characteristic: WebBluetoothCharacteristicInfo? = null,
    val data: String? = null,
)

@Serializable
private data class WebBluetoothRpcResponse(
    val id: Int,
    val result: WebBluetoothRpcResult? = null,
    val error: WebBluetoothRpcError? = null,
)

@Serializable
private data class WebBluetoothDisconnectedEvent(
    val type: String = "disconnected",
    val deviceId: String,
)

@Serializable
private data class WebBluetoothCharacteristicChangedEvent(
    val type: String = "characteristicvaluechanged",
    val deviceId: String,
    val serviceUuid: String,
    val characteristicUuid: String,
    val data: String,
)

/**
 * Per-WebView W3C Web Bluetooth bridge (`navigator.bluetooth`) backed by Android BLE scanning
 * and GATT connections. Requests runtime Bluetooth permissions ONLY when invoked by a page.
 */
internal class WebBluetoothBridge(
    context: Context,
    private val isPrivate: Boolean,
    private val permissionStore: WebHardwarePermissionStore = WebHardwarePermissionStore.shared(context),
    private val backend: WebBluetoothBackend = AndroidBluetoothBackend(context),
    private val onPickerPrompt: (WebHardwarePickerPrompt?) -> Unit = {},
    private val requestBluetoothPermissions: suspend () -> Boolean = { false },
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val sessionId = Uuid.random().toString()
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private val openGatts = ConcurrentHashMap<String, WebBluetoothGattHandle>()
    private val knownDevices = ConcurrentHashMap<String, WebBluetoothDeviceInfo>()
    private val allowedServicesByDevice = ConcurrentHashMap<String, MutableSet<String>>()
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

    private data class ActiveScanPicker(
        val origin: String,
        val filters: List<WebBluetoothLeScanFilter>,
        val acceptAllDevices: Boolean,
        val discovered: LinkedHashMap<String, WebBluetoothDeviceInfo>,
        val deferred: CompletableDeferred<WebBluetoothDeviceInfo?>,
        var stopScan: () -> Unit = {},
    )

    private var activePicker: ActiveScanPicker? = null

    fun attach(webView: WebView) {
        if (disposed) return
        attachedWebView = WeakReference(webView)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && !messageListenerInstalled) {
            runCatching {
                WebViewCompat.addWebMessageListener(
                    webView,
                    WebBluetoothJs.CHANNEL_NAME,
                    setOf("*"),
                ) { _, message, sourceOrigin, isMainFrame, replyProxy ->
                    handleWebMessage(message, sourceOrigin.toString(), isMainFrame, replyProxy)
                }
                messageListenerInstalled = true
            }.onFailure { Log.status(TAG, "WebBluetooth message listener unavailable", it) }
        }
        if (messageListenerInstalled &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            !documentStartInstalled
        ) {
            runCatching {
                scriptHandle?.remove()
                scriptHandle = null
                scriptHandle = WebViewCompat.addDocumentStartJavaScript(webView, WebBluetoothJs.SCRIPT, setOf("*"))
                documentStartInstalled = true
            }.onFailure { Log.status(TAG, "WebBluetooth document-start script rejected", it) }
        }
    }

    fun onNavigationStarted(view: WebView?, url: String?) {
        if (disposed) return
        navigationGeneration.incrementAndGet()
        eventSender = null
        val nextOrigin = WebUsbPolicy.normalizeWebUsbOrigin(url)
        currentOrigin = nextOrigin
        cancelActivePicker()
        disconnectAll()
        if (view != null && messageListenerInstalled && !documentStartInstalled && nextOrigin != null) {
            runCatching { view.evaluateJavascript(WebBluetoothJs.SCRIPT, null) }
                .onFailure { Log.status(TAG, "WebBluetooth fallback injection failed", it) }
        }
    }

    fun onPause() {
        cancelActivePicker()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        navigationGeneration.incrementAndGet()
        eventSender = null
        cancelActivePicker()
        disconnectAll()
        if (isPrivate) permissionStore.clearPrivateSession(sessionId)
        runCatching { scriptHandle?.remove() }
        scriptHandle = null
        documentStartInstalled = false
        if (messageListenerInstalled) {
            removeWebMessageListenerSafely(attachedWebView?.get(), WebBluetoothJs.CHANNEL_NAME)
            messageListenerInstalled = false
        }
        attachedWebView = null
        scope.cancel()
    }

    internal fun connectedDeviceIds(): Set<String> = openGatts.keys.toSet()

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
        val req = runCatching { json.decodeFromString<WebBluetoothRpcRequest>(rawJson) }.getOrNull() ?: return
        val initialGen = navigationGeneration.get()
        val initialSend = makeSend(initialGen)
        if (!isMainFrame) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "Web Bluetooth is only available in top-level frames")
            return
        }
        val origin = WebUsbPolicy.normalizeWebUsbOrigin(sourceOrigin)
        if (origin == null) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "Web Bluetooth requires a secure context")
            return
        }
        val gen = if (currentOrigin != null && currentOrigin != origin) {
            val nextGen = navigationGeneration.incrementAndGet()
            eventSender = null
            cancelActivePicker()
            disconnectAll()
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
                send(json.encodeToString(WebBluetoothRpcResponse(id = req.id, result = result)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: WebUsbException) {
                sendError(send, req.id, e.domName, e.message)
            } catch (e: Throwable) {
                Log.error(TAG, "WebBluetooth op '${req.op}' failed", e)
                sendError(send, req.id, "NetworkError", e.message ?: "Bluetooth operation failed")
            }
        }
    }

    private suspend fun dispatchRpc(origin: String, req: WebBluetoothRpcRequest): WebBluetoothRpcResult =
        when (req.op) {
            "getAvailability" -> WebBluetoothRpcResult(available = backend.isAvailable())
            "getDevices" -> {
                val grantedIds = permissionStore.grantedKeys(
                    WebHardwarePermissionStore.NS_BLUETOOTH, origin, isPrivate, sessionId,
                )
                val devices = grantedIds.map { id -> knownDevices[id] ?: WebBluetoothDeviceInfo(id = id) }
                WebBluetoothRpcResult(devices = devices)
            }
            "requestDevice" -> WebBluetoothRpcResult(
                device = handleRequestDevice(origin, req.filters, req.optionalServices, req.acceptAllDevices),
            )
            "forget" -> {
                disconnectDevice(req.deviceId)
                allowedServicesByDevice.remove(req.deviceId)
                permissionStore.revoke(
                    WebHardwarePermissionStore.NS_BLUETOOTH, origin, req.deviceId, isPrivate, sessionId,
                )
                WebBluetoothRpcResult()
            }
            "connect" -> {
                requireAuthorized(origin, req.deviceId)
                if (!openGatts.containsKey(req.deviceId)) {
                    val handle = backend.connectGatt(
                        deviceId = req.deviceId,
                        onDisconnected = {
                            openGatts.remove(req.deviceId)
                            eventSender?.invoke(
                                json.encodeToString(WebBluetoothDisconnectedEvent(deviceId = req.deviceId)),
                            )
                        },
                        onCharacteristicChanged = { svcUuid, charUuid, value ->
                            val b64 = Base64.encodeToString(value, Base64.NO_WRAP)
                            eventSender?.invoke(
                                json.encodeToString(
                                    WebBluetoothCharacteristicChangedEvent(
                                        deviceId = req.deviceId,
                                        serviceUuid = svcUuid,
                                        characteristicUuid = charUuid,
                                        data = b64,
                                    ),
                                ),
                            )
                        },
                    )
                    openGatts[req.deviceId] = handle
                }
                WebBluetoothRpcResult()
            }
            "disconnect" -> {
                disconnectDevice(req.deviceId)
                WebBluetoothRpcResult()
            }
            "getPrimaryService" -> {
                requireAuthorized(origin, req.deviceId)
                val canonical = WebBluetoothPolicy.canonicalizeUuid(req.serviceUuid)
                    ?: throw WebUsbException("TypeError", "Invalid Bluetooth service UUID: ${req.serviceUuid}")
                requireServiceAllowed(req.deviceId, canonical)
                val svc = requireConnected(req.deviceId).getPrimaryServices()
                    .firstOrNull { it.uuid == canonical }
                    ?: throw WebUsbException("NotFoundError", "No service matching $canonical")
                WebBluetoothRpcResult(service = svc)
            }
            "getPrimaryServices" -> {
                requireAuthorized(origin, req.deviceId)
                val filterUuid = req.serviceUuid.takeIf { it.isNotBlank() }?.let { raw ->
                    WebBluetoothPolicy.canonicalizeUuid(raw)
                        ?: throw WebUsbException("TypeError", "Invalid Bluetooth service UUID: $raw")
                }
                val allowed = allowedServicesByDevice[req.deviceId].orEmpty()
                val services = requireConnected(req.deviceId).getPrimaryServices().filter { svc ->
                    (allowed.isEmpty() || svc.uuid in allowed) && (filterUuid == null || svc.uuid == filterUuid)
                }
                WebBluetoothRpcResult(services = services)
            }
            "getCharacteristic" -> {
                requireAuthorized(origin, req.deviceId)
                val svcUuid = WebBluetoothPolicy.canonicalizeUuid(req.serviceUuid)
                    ?: throw WebUsbException("TypeError", "Invalid service UUID")
                val charUuid = WebBluetoothPolicy.canonicalizeUuid(req.characteristicUuid)
                    ?: throw WebUsbException("TypeError", "Invalid characteristic UUID")
                requireServiceAllowed(req.deviceId, svcUuid)
                val ch = requireConnected(req.deviceId).getCharacteristics(svcUuid)
                    .firstOrNull { it.uuid == charUuid }
                    ?: throw WebUsbException("NotFoundError", "Characteristic $charUuid not found")
                WebBluetoothRpcResult(characteristic = ch)
            }
            "getCharacteristics" -> {
                requireAuthorized(origin, req.deviceId)
                val svcUuid = WebBluetoothPolicy.canonicalizeUuid(req.serviceUuid)
                    ?: throw WebUsbException("TypeError", "Invalid service UUID")
                requireServiceAllowed(req.deviceId, svcUuid)
                val filterChar = req.characteristicUuid.takeIf { it.isNotBlank() }?.let { raw ->
                    WebBluetoothPolicy.canonicalizeUuid(raw)
                        ?: throw WebUsbException("TypeError", "Invalid characteristic UUID")
                }
                val chars = requireConnected(req.deviceId).getCharacteristics(svcUuid)
                    .filter { filterChar == null || it.uuid == filterChar }
                WebBluetoothRpcResult(characteristics = chars)
            }
            "readCharacteristic" -> {
                requireAuthorized(origin, req.deviceId)
                val svcUuid = requireCanonicalUuid(req.serviceUuid)
                val charUuid = requireCanonicalUuid(req.characteristicUuid)
                requireServiceAllowed(req.deviceId, svcUuid)
                val bytes = requireConnected(req.deviceId).readCharacteristic(svcUuid, charUuid)
                WebBluetoothRpcResult(data = Base64.encodeToString(bytes, Base64.NO_WRAP))
            }
            "writeCharacteristic" -> {
                requireAuthorized(origin, req.deviceId)
                val svcUuid = requireCanonicalUuid(req.serviceUuid)
                val charUuid = requireCanonicalUuid(req.characteristicUuid)
                requireServiceAllowed(req.deviceId, svcUuid)
                val bytes = decodeBase64(req.data)
                requireConnected(req.deviceId).writeCharacteristic(svcUuid, charUuid, bytes, req.withResponse)
                WebBluetoothRpcResult()
            }
            "startNotifications" -> {
                requireAuthorized(origin, req.deviceId)
                val svcUuid = requireCanonicalUuid(req.serviceUuid)
                val charUuid = requireCanonicalUuid(req.characteristicUuid)
                requireServiceAllowed(req.deviceId, svcUuid)
                requireConnected(req.deviceId).setNotifications(svcUuid, charUuid, enabled = true)
                WebBluetoothRpcResult()
            }
            "stopNotifications" -> {
                requireAuthorized(origin, req.deviceId)
                val svcUuid = requireCanonicalUuid(req.serviceUuid)
                val charUuid = requireCanonicalUuid(req.characteristicUuid)
                requireServiceAllowed(req.deviceId, svcUuid)
                requireConnected(req.deviceId).setNotifications(svcUuid, charUuid, enabled = false)
                WebBluetoothRpcResult()
            }
            else -> throw WebUsbException("NotSupportedError", "Unsupported WebBluetooth op: ${req.op}")
        }

    private suspend fun handleRequestDevice(
        origin: String,
        filters: List<WebBluetoothLeScanFilter>,
        optionalServices: List<String>,
        acceptAllDevices: Boolean,
    ): WebBluetoothDeviceInfo {
        if (!backend.isAvailable()) {
            throw WebUsbException("NotFoundError", "Bluetooth Low Energy is not available on this device.")
        }
        if (!backend.hasScanAndConnectPermissions()) {
            val granted = requestBluetoothPermissions()
            if (!granted) {
                throw WebUsbException("NotAllowedError", "Bluetooth permissions were denied.")
            }
        }
        cancelActivePicker()
        val deferred = CompletableDeferred<WebBluetoothDeviceInfo?>()
        val picker = ActiveScanPicker(
            origin = origin,
            filters = filters,
            acceptAllDevices = acceptAllDevices,
            discovered = LinkedHashMap(),
            deferred = deferred,
        )
        activePicker = picker
        publishPickerPrompt(picker)
        picker.stopScan = backend.startScan { found ->
            if (activePicker !== picker || disposed) return@startScan
            if (!WebBluetoothPolicy.matchesRequest(found, filters, acceptAllDevices)) return@startScan
            scope.launch(mainDispatcher) {
                if (activePicker !== picker) return@launch
                val prev = picker.discovered[found.id]
                val merged = if (prev != null && found.name == null) found.copy(name = prev.name) else found
                picker.discovered[merged.id] = merged
                publishPickerPrompt(picker)
            }
        }

        val chosen = try {
            deferred.await()
        } finally {
            picker.stopScan()
            if (activePicker === picker) {
                activePicker = null
                onPickerPrompt(null)
            }
        } ?: throw WebUsbException("NotFoundError", "User cancelled the requestDevice() chooser.")

        knownDevices[chosen.id] = chosen
        val allowed = WebBluetoothPolicy.allowedServiceUuids(filters, optionalServices)
        if (allowed.isNotEmpty()) {
            allowedServicesByDevice.computeIfAbsent(chosen.id) { mutableSetOf() }.addAll(allowed)
        }
        permissionStore.grant(WebHardwarePermissionStore.NS_BLUETOOTH, origin, chosen.id, isPrivate, sessionId)
        return chosen
    }

    private fun publishPickerPrompt(picker: ActiveScanPicker) {
        val snapshot = picker.discovered.values.toList()
        val byId = snapshot.associateBy { it.id }
        onPickerPrompt(
            WebHardwarePickerPrompt(
                kind = WebHardwarePickerKind.BLUETOOTH,
                origin = picker.origin,
                host = BrowserUtils.hostFromUrl(picker.origin).ifBlank { picker.origin },
                isScanning = true,
                items = snapshot.map { dev ->
                    WebHardwarePickerItem(
                        id = dev.id,
                        title = dev.name?.takeIf { it.isNotBlank() } ?: dev.id,
                        subtitle = if (dev.rssi != 0) "${dev.id} • ${dev.rssi} dBm" else dev.id,
                    )
                },
                onSelect = { id -> picker.deferred.complete(byId[id]) },
                onCancel = { picker.deferred.complete(null) },
            ),
        )
    }

    private fun cancelActivePicker() {
        val prev = activePicker
        activePicker = null
        if (prev != null) {
            runCatching { prev.stopScan() }
            prev.deferred.complete(null)
            onPickerPrompt(null)
        }
    }

    private fun disconnectDevice(deviceId: String) {
        openGatts.remove(deviceId)?.disconnectAndClose()
    }

    private fun disconnectAll() {
        openGatts.keys.toList().forEach(::disconnectDevice)
    }

    private fun requireAuthorized(origin: String, deviceId: String) {
        if (deviceId.isBlank() ||
            !permissionStore.isGranted(WebHardwarePermissionStore.NS_BLUETOOTH, origin, deviceId, isPrivate, sessionId)
        ) {
            throw WebUsbException("SecurityError", "Access denied for Bluetooth device")
        }
    }

    private fun requireServiceAllowed(deviceId: String, serviceUuid: String) {
        val allowed = allowedServicesByDevice[deviceId]
        if (allowed != null && allowed.isNotEmpty() && serviceUuid !in allowed) {
            throw WebUsbException(
                "SecurityError",
                "Origin is not allowed to access service $serviceUuid. Add it to optionalServices.",
            )
        }
    }

    private fun requireConnected(deviceId: String): WebBluetoothGattHandle =
        openGatts[deviceId] ?: throw WebUsbException("NetworkError", "GATT Server is disconnected")

    private fun requireCanonicalUuid(raw: String): String =
        WebBluetoothPolicy.canonicalizeUuid(raw)
            ?: throw WebUsbException("TypeError", "Invalid Bluetooth UUID: $raw")

    private fun decodeBase64(data: String): ByteArray {
        if (data.isEmpty()) return ByteArray(0)
        return try {
            Base64.decode(data, Base64.DEFAULT)
        } catch (e: IllegalArgumentException) {
            throw WebUsbException("TypeError", "Invalid base64 payload")
        }
    }

    private fun sendError(send: (String) -> Unit, id: Int, name: String, message: String) {
        send(json.encodeToString(WebBluetoothRpcResponse(id = id, error = WebBluetoothRpcError(name, message))))
    }
}
