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
import com.vayunmathur.web.domain.WebUsbDeviceFilter
import com.vayunmathur.web.domain.WebUsbDeviceInfo
import com.vayunmathur.web.domain.WebUsbPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.uuid.Uuid

private const val TAG = "WebUsbBridge"
private const val EXTRA_WEBUSB_DEVICE_ID = "com.vayunmathur.web.WEBUSB_DEVICE_ID"

/** Immutable UI state describing an in-flight WebUSB device picker sheet request. */
data class WebUsbPickerPrompt(
    val origin: String,
    val host: String,
    val devices: List<WebUsbDeviceInfo>,
    val onSelect: (WebUsbDeviceInfo) -> Unit,
    val onCancel: () -> Unit,
)

@Serializable
private data class WebUsbRpcRequest(
    val id: Int = 0,
    val op: String = "",
    val deviceId: Int = -1,
    val deviceKey: String = "",
    val filters: List<WebUsbDeviceFilter> = emptyList(),
    val exclusionFilters: List<WebUsbDeviceFilter> = emptyList(),
    val configurationValue: Int = 0,
    val interfaceNumber: Int = 0,
    val alternateSetting: Int = 0,
    val requestType: String = "",
    val recipient: String = "",
    val request: Int = 0,
    val value: Int = 0,
    val index: Int = 0,
    val length: Int = 0,
    val data: String = "",
    val direction: String = "",
    val endpointNumber: Int = 0,
)

@Serializable
private data class WebUsbRpcError(
    val name: String,
    val message: String,
)

@Serializable
private data class WebUsbRpcResult(
    val devices: List<WebUsbDeviceInfo>? = null,
    val device: WebUsbDeviceInfo? = null,
    val status: String? = null,
    val data: String? = null,
    val bytesWritten: Int? = null,
)

@Serializable
private data class WebUsbRpcResponse(
    val id: Int,
    val result: WebUsbRpcResult? = null,
    val error: WebUsbRpcError? = null,
)

@Serializable
private data class WebUsbEventMessage(
    val type: String = "event",
    val event: String,
    val device: WebUsbDeviceInfo,
)

/**
 * Per-WebView WebUSB bridge wiring `navigator.usb` (JS) to Android `UsbManager` / `UsbDeviceConnection`.
 *
 * Security invariants:
 * - Never trusts JS-supplied origin strings: every RPC uses the browser-verified `sourceOrigin`
 *   and `isMainFrame` from `WebViewCompat.addWebMessageListener`.
 * - Enforces secure contexts (`https://`, loopback `http://localhost` / `127.0.0.1` / `[::1]`).
 * - Private tabs keep grants purely in memory and clear them on dispose.
 * - Releases claimed interfaces and closes open connections on navigation, reload, disconnect,
 *   or WebView destruction; unregisters its USB [BroadcastReceiver] on [dispose].
 */
internal class WebUsbBridge(
    context: Context,
    private val isPrivate: Boolean,
    private val permissionStore: WebUsbPermissionStore = WebUsbPermissionStore.shared(context),
    private val backend: WebUsbBackend = AndroidUsbBackend(context),
    private val onPromptChange: (WebUsbPickerPrompt?) -> Unit = {},
    private val osPermissionRequester: (suspend (Int) -> Boolean)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val appContext = context.applicationContext
    private val sessionId = Uuid.random().toString()
    private val permissionAction = "${appContext.packageName}.WEBUSB_PERMISSION.$sessionId"
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val session = WebUsbSession(backend, ioDispatcher)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val pendingOsPermissions = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
    private val lastKnownDeviceKeys = ConcurrentHashMap<Int, String>()
    private val requestCodeGen = AtomicInteger(1000)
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
        val filters: List<WebUsbDeviceFilter>,
        val exclusionFilters: List<WebUsbDeviceFilter>,
        val deferred: CompletableDeferred<WebUsbDeviceInfo?>,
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

    /** Attaches the document-start JS polyfill, WebMessageListener, and USB receiver to [webView]. */
    fun attach(webView: WebView) {
        if (disposed) return
        attachedWebView = WeakReference(webView)
        registerUsbReceiver()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && !messageListenerInstalled) {
            runCatching {
                WebViewCompat.addWebMessageListener(
                    webView,
                    WebUsbJs.CHANNEL_NAME,
                    setOf("*"),
                ) { _, message, sourceOrigin, isMainFrame, replyProxy ->
                    handleWebMessage(message, sourceOrigin.toString(), isMainFrame, replyProxy)
                }
                messageListenerInstalled = true
            }.onFailure { Log.status(TAG, "WebUSB message listener unavailable", it) }
        }
        if (messageListenerInstalled &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            !documentStartInstalled
        ) {
            runCatching {
                scriptHandle?.remove()
                scriptHandle = null
                scriptHandle = WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    WebUsbJs.SCRIPT,
                    setOf("*"),
                )
                documentStartInstalled = true
            }.onFailure { Log.status(TAG, "WebUSB document-start script rejected", it) }
        }
    }

    /**
     * Called on every main-frame navigation or reload (`onPageStarted`).
     * Invalidates all previous-document reply proxies (including on same-origin navigation),
     * closes open USB connections, cancels any pending picker for the previous document,
     * and injects the polyfill fallback if `DOCUMENT_START_SCRIPT` was unavailable.
     */
    fun onNavigationStarted(view: WebView?, url: String?) {
        if (disposed) return
        navigationGeneration.incrementAndGet()
        eventSender = null
        val nextOrigin = WebUsbPolicy.normalizeWebUsbOrigin(url)
        currentOrigin = nextOrigin
        cancelActivePicker()
        session.closeAll()
        if (view != null && messageListenerInstalled && !documentStartInstalled && nextOrigin != null) {
            runCatching { view.evaluateJavascript(WebUsbJs.SCRIPT, null) }
                .onFailure { Log.status(TAG, "WebUSB fallback injection failed", it) }
        }
    }

    /** Releases all USB handles, cancels pending prompts, and unregisters the receiver. */
    fun dispose() {
        if (disposed) return
        disposed = true
        navigationGeneration.incrementAndGet()
        eventSender = null
        cancelActivePicker()
        pendingOsPermissions.values.forEach { it.complete(false) }
        pendingOsPermissions.clear()
        session.closeAll()
        if (isPrivate) {
            permissionStore.clearPrivateSession(sessionId)
        }
        runCatching { scriptHandle?.remove() }
        scriptHandle = null
        documentStartInstalled = false
        if (messageListenerInstalled) {
            removeWebMessageListenerSafely(attachedWebView?.get(), WebUsbJs.CHANNEL_NAME)
            messageListenerInstalled = false
        }
        attachedWebView = null
        unregisterUsbReceiver()
        scope.cancel()
    }

    internal fun openDeviceIds(): Set<Int> = session.openDeviceIds()

    private fun registerUsbReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(permissionAction)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                usbReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }.onFailure { Log.status(TAG, "failed to register USB receiver", it) }
    }

    private fun unregisterUsbReceiver() {
        if (!receiverRegistered) return
        receiverRegistered = false
        runCatching { appContext.unregisterReceiver(usbReceiver) }
            .onFailure { Log.status(TAG, "failed to unregister USB receiver", it) }
    }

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

    /** Entry point for RPC messages; also directly testable without a live WebView. */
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
        val req = runCatching { json.decodeFromString<WebUsbRpcRequest>(rawJson) }.getOrNull() ?: return
        val initialGen = navigationGeneration.get()
        val initialSend = makeSend(initialGen)
        if (!isMainFrame) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "WebUSB is only available in top-level frames")
            return
        }
        val origin = WebUsbPolicy.normalizeWebUsbOrigin(sourceOrigin)
        if (origin == null) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "WebUSB requires a secure context")
            return
        }

        val gen = if (currentOrigin != null && currentOrigin != origin) {
            val nextGen = navigationGeneration.incrementAndGet()
            eventSender = null
            session.closeAll()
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
                sendResult(send, req.id, result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: WebUsbException) {
                sendError(send, req.id, e.domName, e.message)
            } catch (e: Throwable) {
                Log.error(TAG, "WebUSB op '${req.op}' failed", e)
                sendError(send, req.id, "NetworkError", e.message ?: "USB operation failed")
            }
        }
    }

    private suspend fun dispatchRpc(origin: String, req: WebUsbRpcRequest): WebUsbRpcResult = when (req.op) {
        "getDevices" -> {
            val authorized = authorizedDevicesForOrigin(origin)
            WebUsbRpcResult(devices = authorized)
        }
        "requestDevice" -> {
            val device = handleRequestDevice(origin, req.filters, req.exclusionFilters)
            WebUsbRpcResult(device = device)
        }
        "open" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            val snap = session.open(req.deviceId)
            WebUsbRpcResult(device = snap)
        }
        "close" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            session.close(req.deviceId)
            WebUsbRpcResult()
        }
        "forget" -> {
            session.close(req.deviceId)
            if (req.deviceKey.isNotBlank()) {
                permissionStore.revoke(origin, req.deviceKey, isPrivate, sessionId)
            }
            backend.findDevice(req.deviceId)?.let { info ->
                permissionStore.revoke(origin, info.deviceKey, isPrivate, sessionId)
            }
            WebUsbRpcResult()
        }
        "selectConfiguration" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            WebUsbRpcResult(device = session.selectConfiguration(req.deviceId, req.configurationValue))
        }
        "claimInterface" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            WebUsbRpcResult(device = session.claimInterface(req.deviceId, req.interfaceNumber))
        }
        "releaseInterface" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            WebUsbRpcResult(device = session.releaseInterface(req.deviceId, req.interfaceNumber))
        }
        "selectAlternateInterface" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            WebUsbRpcResult(
                device = session.selectAlternateInterface(
                    req.deviceId,
                    req.interfaceNumber,
                    req.alternateSetting,
                ),
            )
        }
        "controlTransferIn" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            val res = session.controlTransferIn(
                deviceId = req.deviceId,
                requestType = req.requestType,
                recipient = req.recipient,
                request = req.request,
                value = req.value,
                index = req.index,
                length = req.length,
            )
            WebUsbRpcResult(
                status = res.status,
                data = Base64.encodeToString(res.data, Base64.NO_WRAP),
            )
        }
        "controlTransferOut" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            val bytes = decodeBase64(req.data)
            val res = session.controlTransferOut(
                deviceId = req.deviceId,
                requestType = req.requestType,
                recipient = req.recipient,
                request = req.request,
                value = req.value,
                index = req.index,
                data = bytes,
            )
            WebUsbRpcResult(status = res.status, bytesWritten = res.bytesWritten)
        }
        "transferIn" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            val res = session.transferIn(req.deviceId, req.endpointNumber, req.length)
            WebUsbRpcResult(
                status = res.status,
                data = Base64.encodeToString(res.data, Base64.NO_WRAP),
            )
        }
        "transferOut" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            val bytes = decodeBase64(req.data)
            val res = session.transferOut(req.deviceId, req.endpointNumber, bytes)
            WebUsbRpcResult(status = res.status, bytesWritten = res.bytesWritten)
        }
        "clearHalt" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            session.clearHalt(req.deviceId, req.direction, req.endpointNumber)
            WebUsbRpcResult()
        }
        "reset" -> {
            requireAuthorized(origin, req.deviceId, req.deviceKey)
            WebUsbRpcResult(device = session.reset(req.deviceId))
        }
        else -> throw WebUsbException("NotSupportedError", "Unsupported WebUSB operation: ${req.op}")
    }

    private suspend fun handleRequestDevice(
        origin: String,
        filters: List<WebUsbDeviceFilter>,
        exclusionFilters: List<WebUsbDeviceFilter>,
    ): WebUsbDeviceInfo {
        cancelActivePicker()
        val deferred = CompletableDeferred<WebUsbDeviceInfo?>()
        val picker = ActivePicker(origin, filters, exclusionFilters, deferred)
        activePicker = picker
        publishPickerPrompt(picker)

        val chosen = try {
            deferred.await()
        } finally {
            if (activePicker === picker) {
                activePicker = null
                onPromptChange(null)
            }
        } ?: throw WebUsbException("NotFoundError", "No device selected.")

        val osGranted = ensureOsPermission(chosen.deviceId)
        if (!osGranted) {
            throw WebUsbException("NotFoundError", "USB device permission denied.")
        }

        // Refresh device info after OS permission grant so serialNumber (guarded on API 29+) is populated.
        val refreshed = withContext(ioDispatcher) { backend.findDevice(chosen.deviceId) } ?: chosen
        lastKnownDeviceKeys[refreshed.deviceId] = refreshed.deviceKey
        permissionStore.grant(origin, refreshed.deviceKey, isPrivate, sessionId)
        return session.snapshotFor(refreshed)
    }

    private fun publishPickerPrompt(picker: ActivePicker) {
        val matching = backend.listDevices().filter { dev ->
            WebUsbPolicy.matchesWebUsbRequest(dev, picker.filters, picker.exclusionFilters)
        }
        onPromptChange(
            WebUsbPickerPrompt(
                origin = picker.origin,
                host = BrowserUtils.hostFromUrl(picker.origin).ifBlank { picker.origin },
                devices = matching,
                onSelect = { selected ->
                    picker.deferred.complete(selected)
                },
                onCancel = {
                    picker.deferred.complete(null)
                },
            ),
        )
    }

    private fun cancelActivePicker() {
        val prev = activePicker
        activePicker = null
        if (prev != null) {
            prev.deferred.complete(null)
            onPromptChange(null)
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
            .putExtra(EXTRA_WEBUSB_DEVICE_ID, deviceId)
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
        val deviceId = device?.deviceId ?: intent.getIntExtra(EXTRA_WEBUSB_DEVICE_ID, -1)
        if (deviceId != -1) {
            pendingOsPermissions.remove(deviceId)?.complete(granted)
        }
    }

    private fun handleDeviceAttached(intent: Intent) {
        activePicker?.let(::publishPickerPrompt)
        val origin = currentOrigin ?: return
        val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            ?: return
        val info = backend.findDevice(device.deviceId) ?: return
        if (permissionStore.isGranted(origin, info.deviceKey, isPrivate, sessionId) &&
            backend.hasPermission(info.deviceId)
        ) {
            emitConnectionEvent("connect", session.snapshotFor(info))
        }
    }

    private fun handleDeviceDetached(intent: Intent) {
        activePicker?.let(::publishPickerPrompt)
        val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            ?: return
        val deviceId = device.deviceId
        val wasOpen = session.isOpen(deviceId)
        session.closeDeviceSync(deviceId)
        val origin = currentOrigin ?: return
        val keyByPath = WebUsbPolicy.buildDeviceKey(
            vendorId = device.vendorId,
            productId = device.productId,
            serialNumber = null,
            deviceName = device.deviceName,
        )
        val grantedKeys = permissionStore.grantedKeys(origin, isPrivate, sessionId)
        val knownKey = lastKnownDeviceKeys.remove(deviceId)
        val vidPidPrefix = "${device.vendorId and 0xFFFF}:${device.productId and 0xFFFF}:"
        val matchedKey = when {
            knownKey != null && knownKey in grantedKeys -> knownKey
            keyByPath in grantedKeys -> keyByPath
            else -> grantedKeys.firstOrNull { it.startsWith(vidPidPrefix) }
        }
        if (matchedKey != null || wasOpen) {
            val detachedInfo = WebUsbDeviceInfo(
                deviceKey = matchedKey ?: keyByPath,
                deviceId = deviceId,
                deviceName = device.deviceName,
                vendorId = device.vendorId and 0xFFFF,
                productId = device.productId and 0xFFFF,
                deviceClass = device.deviceClass and 0xFF,
                deviceSubclass = device.deviceSubclass and 0xFF,
                deviceProtocol = device.deviceProtocol and 0xFF,
                manufacturerName = runCatching { device.manufacturerName }.getOrNull(),
                productName = runCatching { device.productName }.getOrNull(),
                opened = false,
            )
            emitConnectionEvent("disconnect", detachedInfo)
        }
    }

    internal fun notifyDeviceAttachedForTest(device: WebUsbDeviceInfo) {
        activePicker?.let(::publishPickerPrompt)
        val origin = currentOrigin ?: return
        if (permissionStore.isGranted(origin, device.deviceKey, isPrivate, sessionId) &&
            backend.hasPermission(device.deviceId)
        ) {
            emitConnectionEvent("connect", session.snapshotFor(device))
        }
    }

    internal fun notifyDeviceDetachedForTest(device: WebUsbDeviceInfo) {
        activePicker?.let(::publishPickerPrompt)
        val wasOpen = session.isOpen(device.deviceId)
        session.closeDeviceSync(device.deviceId)
        val origin = currentOrigin ?: return
        if (permissionStore.isGranted(origin, device.deviceKey, isPrivate, sessionId) || wasOpen) {
            emitConnectionEvent("disconnect", device.copy(opened = false))
        }
    }

    private fun emitConnectionEvent(event: String, device: WebUsbDeviceInfo) {
        val sender = eventSender ?: return
        val payload = json.encodeToString(WebUsbEventMessage(event = event, device = device))
        sender(payload)
    }

    private fun authorizedDevicesForOrigin(origin: String): List<WebUsbDeviceInfo> =
        backend.listDevices()
            .onEach { lastKnownDeviceKeys[it.deviceId] = it.deviceKey }
            .filter { dev ->
                permissionStore.isGranted(origin, dev.deviceKey, isPrivate, sessionId) &&
                    backend.hasPermission(dev.deviceId)
            }
            .map { session.snapshotFor(it) }

    private fun requireAuthorized(origin: String, deviceId: Int, claimedKey: String) {
        val info = backend.findDevice(deviceId)
        val key = info?.deviceKey ?: claimedKey
        if (key.isBlank() || !permissionStore.isGranted(origin, key, isPrivate, sessionId)) {
            throw WebUsbException("SecurityError", "Access denied for USB device")
        }
    }

    private fun decodeBase64(data: String): ByteArray {
        if (data.isEmpty()) return ByteArray(0)
        return try {
            Base64.decode(data, Base64.DEFAULT)
        } catch (e: IllegalArgumentException) {
            throw WebUsbException("TypeError", "Invalid base64 payload")
        }
    }

    private fun sendResult(send: (String) -> Unit, id: Int, result: WebUsbRpcResult) {
        send(json.encodeToString(WebUsbRpcResponse(id = id, result = result)))
    }

    private fun sendError(send: (String) -> Unit, id: Int, name: String, message: String) {
        send(json.encodeToString(WebUsbRpcResponse(id = id, error = WebUsbRpcError(name, message))))
    }
}
