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
import com.vayunmathur.web.domain.WebHidCollectionInfo
import com.vayunmathur.web.domain.WebHidDeviceFilter
import com.vayunmathur.web.domain.WebHidDeviceInfo
import com.vayunmathur.web.domain.WebHidPolicy
import com.vayunmathur.web.domain.WebUsbPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

private const val TAG = "WebHidBridge"
private const val HID_CONTROL_TIMEOUT_MS = 2_000
private const val MAX_FEATURE_REPORT_BYTES = 1024
private const val MAX_REPORT_DESCRIPTOR_BYTES = 4096
private const val EXTRA_HID_DEVICE_ID = "com.vayunmathur.web.WEBHID_DEVICE_ID"

@Serializable
private data class WebHidRpcRequest(
    val id: Int = 0,
    val op: String = "",
    val deviceId: Int = -1,
    val deviceKey: String = "",
    val interfaceNumber: Int = 0,
    val filters: List<WebHidDeviceFilter> = emptyList(),
    val exclusionFilters: List<WebHidDeviceFilter> = emptyList(),
    val reportId: Int = 0,
    val data: String = "",
)

@Serializable
private data class WebHidRpcError(val name: String, val message: String)

@Serializable
private data class WebHidRpcResult(
    val devices: List<WebHidDeviceInfo>? = null,
    val device: WebHidDeviceInfo? = null,
    val data: String? = null,
)

@Serializable
private data class WebHidRpcResponse(
    val id: Int,
    val result: WebHidRpcResult? = null,
    val error: WebHidRpcError? = null,
)

@Serializable
private data class WebHidInputReportMessage(
    val type: String = "inputreport",
    val deviceKey: String,
    val reportId: Int,
    val data: String,
)

@Serializable
private data class WebHidConnectionMessage(
    val type: String = "event",
    val event: String,
    val device: WebHidDeviceInfo,
)

/**
 * Per-WebView W3C WebHID bridge (`navigator.hid`) backed by Android [UsbManager]
 * for USB HID-class (`USB_CLASS_HID`) interfaces, including background interrupt-IN
 * inputreport polling on [Dispatchers.IO].
 */
internal class WebHidBridge(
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
    private val permissionAction = "${appContext.packageName}.WEBHID_PERMISSION.$sessionId"
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private class OpenHidSession(
        val info: WebHidDeviceInfo,
        val handle: WebUsbDeviceHandle,
        val collections: List<WebHidCollectionInfo>,
        val hasReportIds: Boolean,
        var pollJob: Job? = null,
    )

    private val openSessions = ConcurrentHashMap<String, OpenHidSession>()
    private val pendingOsPermissions = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
    private val knownDevices = ConcurrentHashMap<String, WebHidDeviceInfo>()
    private val requestCodeGen = AtomicInteger(3000)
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
        val filters: List<WebHidDeviceFilter>,
        val exclusionFilters: List<WebHidDeviceFilter>,
        val deferred: CompletableDeferred<WebHidDeviceInfo?>,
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
                    WebHidJs.CHANNEL_NAME,
                    setOf("*"),
                ) { _, message, sourceOrigin, isMainFrame, replyProxy ->
                    handleWebMessage(message, sourceOrigin.toString(), isMainFrame, replyProxy)
                }
                messageListenerInstalled = true
            }.onFailure { Log.status(TAG, "WebHID message listener unavailable", it) }
        }
        if (messageListenerInstalled &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            !documentStartInstalled
        ) {
            runCatching {
                scriptHandle?.remove()
                scriptHandle = null
                scriptHandle = WebViewCompat.addDocumentStartJavaScript(webView, WebHidJs.SCRIPT, setOf("*"))
                documentStartInstalled = true
            }.onFailure { Log.status(TAG, "WebHID document-start script rejected", it) }
        }
    }

    fun onNavigationStarted(view: WebView?, url: String?) {
        if (disposed) return
        navigationGeneration.incrementAndGet()
        eventSender = null
        val nextOrigin = WebUsbPolicy.normalizeWebUsbOrigin(url)
        currentOrigin = nextOrigin
        cancelActivePicker()
        closeAllSessions()
        if (view != null && messageListenerInstalled && !documentStartInstalled && nextOrigin != null) {
            runCatching { view.evaluateJavascript(WebHidJs.SCRIPT, null) }
                .onFailure { Log.status(TAG, "WebHID fallback injection failed", it) }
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
        closeAllSessions()
        if (isPrivate) permissionStore.clearPrivateSession(sessionId)
        runCatching { scriptHandle?.remove() }
        scriptHandle = null
        documentStartInstalled = false
        if (messageListenerInstalled) {
            removeWebMessageListenerSafely(attachedWebView?.get(), WebHidJs.CHANNEL_NAME)
            messageListenerInstalled = false
        }
        attachedWebView = null
        unregisterUsbReceiver()
        scope.cancel()
    }

    internal fun openDeviceKeys(): Set<String> = openSessions.keys.toSet()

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
        val req = runCatching { json.decodeFromString<WebHidRpcRequest>(rawJson) }.getOrNull() ?: return
        val initialGen = navigationGeneration.get()
        val initialSend = makeSend(initialGen)
        if (!isMainFrame) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "WebHID is only available in top-level frames")
            return
        }
        val origin = WebUsbPolicy.normalizeWebUsbOrigin(sourceOrigin)
        if (origin == null) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "WebHID requires a secure context")
            return
        }
        val gen = if (currentOrigin != null && currentOrigin != origin) {
            val nextGen = navigationGeneration.incrementAndGet()
            eventSender = null
            closeAllSessions()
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
                send(json.encodeToString(WebHidRpcResponse(id = req.id, result = result)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: WebUsbException) {
                sendError(send, req.id, e.domName, e.message)
            } catch (e: Throwable) {
                Log.error(TAG, "WebHID op '${req.op}' failed", e)
                sendError(send, req.id, "NotAllowedError", e.message ?: "HID operation failed")
            }
        }
    }

    private suspend fun dispatchRpc(origin: String, req: WebHidRpcRequest): WebHidRpcResult = when (req.op) {
        "getDevices" -> WebHidRpcResult(devices = authorizedDevices(origin))
        "requestDevice" -> WebHidRpcResult(device = handleRequestDevice(origin, req.filters, req.exclusionFilters))
        "open" -> {
            requireAuthorized(origin, req.deviceKey)
            WebHidRpcResult(device = openDevice(req.deviceId, req.deviceKey, req.interfaceNumber))
        }
        "close" -> {
            requireAuthorized(origin, req.deviceKey)
            withContext(ioDispatcher) { closeSessionSync(req.deviceKey) }
            WebHidRpcResult()
        }
        "forget" -> {
            withContext(ioDispatcher) { closeSessionSync(req.deviceKey) }
            if (req.deviceKey.isNotBlank()) {
                permissionStore.revoke(WebHardwarePermissionStore.NS_HID, origin, req.deviceKey, isPrivate, sessionId)
            }
            WebHidRpcResult()
        }
        "sendReport" -> {
            requireAuthorized(origin, req.deviceKey)
            sendReport(req.deviceKey, req.reportId, decodeBase64(req.data))
            WebHidRpcResult()
        }
        "sendFeatureReport" -> {
            requireAuthorized(origin, req.deviceKey)
            sendFeatureReport(req.deviceKey, req.reportId, decodeBase64(req.data))
            WebHidRpcResult()
        }
        "receiveFeatureReport" -> {
            requireAuthorized(origin, req.deviceKey)
            val bytes = receiveFeatureReport(req.deviceKey, req.reportId)
            WebHidRpcResult(data = Base64.encodeToString(bytes, Base64.NO_WRAP))
        }
        else -> throw WebUsbException("NotSupportedError", "Unsupported WebHID op: ${req.op}")
    }

    private suspend fun handleRequestDevice(
        origin: String,
        filters: List<WebHidDeviceFilter>,
        exclusionFilters: List<WebHidDeviceFilter>,
    ): WebHidDeviceInfo {
        cancelActivePicker()
        val deferred = CompletableDeferred<WebHidDeviceInfo?>()
        val picker = ActivePicker(origin, filters, exclusionFilters, deferred)
        activePicker = picker
        publishPickerPrompt(picker)

        val chosen = try {
            deferred.await()
        } finally {
            if (activePicker === picker) {
                activePicker = null
                onPickerPrompt(null)
            }
        } ?: throw WebUsbException("NotFoundError", "No HID device selected.")

        if (!ensureOsPermission(chosen.deviceId)) {
            throw WebUsbException("NotAllowedError", "USB HID permission denied.")
        }
        val refreshed = withContext(ioDispatcher) {
            backend.findDevice(chosen.deviceId)?.let(WebHidPolicy::extractHidDevices)
                ?.firstOrNull { it.interfaceNumber == chosen.interfaceNumber }
        } ?: chosen
        knownDevices[refreshed.deviceKey] = refreshed
        permissionStore.grant(WebHardwarePermissionStore.NS_HID, origin, refreshed.deviceKey, isPrivate, sessionId)
        return snapshotFor(refreshed)
    }

    private fun publishPickerPrompt(picker: ActivePicker) {
        val matching = allHidDevices().filter { dev ->
            WebHidPolicy.matchesRequest(dev, picker.filters, picker.exclusionFilters)
        }
        val byKey = matching.associateBy { it.deviceKey }
        onPickerPrompt(
            WebHardwarePickerPrompt(
                kind = WebHardwarePickerKind.HID,
                origin = picker.origin,
                host = BrowserUtils.hostFromUrl(picker.origin).ifBlank { picker.origin },
                items = matching.map { dev ->
                    val vidPid = WebUsbPolicy.formatVidPid(dev.vendorId, dev.productId)
                    WebHardwarePickerItem(
                        id = dev.deviceKey,
                        title = dev.productName.takeIf { it.isNotBlank() } ?: "HID device ($vidPid)",
                        subtitle = listOfNotNull(
                            dev.manufacturerName?.takeIf { it.isNotBlank() },
                            vidPid,
                        ).joinToString(" • "),
                    )
                },
                onSelect = { id -> picker.deferred.complete(byKey[id]) },
                onCancel = { picker.deferred.complete(null) },
            ),
        )
    }

    private suspend fun openDevice(
        deviceId: Int,
        deviceKey: String,
        interfaceNumber: Int,
    ): WebHidDeviceInfo = withContext(ioDispatcher) {
        openSessions[deviceKey]?.let { return@withContext snapshotFor(it.info) }
        val usbInfo = backend.findDevice(deviceId)
            ?: throw WebUsbException("NotFoundError", "HID device is not attached")
        val hidInfo = WebHidPolicy.extractHidDevices(usbInfo)
            .firstOrNull { it.interfaceNumber == interfaceNumber }
            ?: throw WebUsbException("NotFoundError", "HID interface $interfaceNumber not found")
        if (!backend.hasPermission(deviceId)) {
            throw WebUsbException("SecurityError", "Missing Android USB permission")
        }
        val handle = backend.openDevice(deviceId)
            ?: throw WebUsbException("NotAllowedError", "Failed to open USB HID device")
        if (!handle.claimInterface(hidInfo.interfaceNumber, 0)) {
            handle.close()
            throw WebUsbException("NotAllowedError", "Unable to claim HID interface ${hidInfo.interfaceNumber}")
        }

        // Fetch the HID Report Descriptor (GET_DESCRIPTOR, type 0x22) to populate collections.
        val descBuf = ByteArray(MAX_REPORT_DESCRIPTOR_BYTES)
        val descLen = runCatching {
            handle.controlTransfer(
                requestType = 0x81,
                request = WebHidPolicy.HID_REQ_GET_DESCRIPTOR,
                value = WebHidPolicy.HID_DESC_REPORT,
                index = hidInfo.interfaceNumber,
                buffer = descBuf,
                length = descBuf.size,
                timeoutMs = HID_CONTROL_TIMEOUT_MS,
            )
        }.getOrDefault(-1)
        val collections = if (descLen > 0) {
            WebHidPolicy.parseReportDescriptor(descBuf.copyOf(descLen))
        } else {
            emptyList()
        }
        val updatedInfo = hidInfo.copy(opened = true, collections = collections)
        val session = OpenHidSession(
            info = updatedInfo,
            handle = handle,
            collections = collections,
            hasReportIds = WebHidPolicy.usesNumberedReports(collections),
        )
        openSessions[deviceKey] = session
        if (hidInfo.inEndpointNumber != null) {
            session.pollJob = scope.launch(ioDispatcher) { pollInputReports(deviceKey, session) }
        }
        updatedInfo
    }

    private fun pollInputReports(deviceKey: String, session: OpenHidSession) {
        val inEp = session.info.inEndpointNumber ?: return
        val pktLen = session.info.inPacketSize.coerceAtLeast(1)
        while (!disposed && openSessions[deviceKey] === session && !Thread.currentThread().isInterrupted) {
            val res = runCatching { session.handle.bulkTransferIn(inEp, pktLen) }.getOrNull() ?: break
            if (res.status != "ok") {
                if (backend.findDevice(session.info.deviceId) == null) break
                if (runCatching { Thread.sleep(10) }.isFailure) break
                continue
            }
            if (res.data.isEmpty()) continue
            val (reportId, payload) = WebHidPolicy.splitInputReport(res.data, session.hasReportIds)
            val b64 = Base64.encodeToString(payload, Base64.NO_WRAP)
            eventSender?.invoke(
                json.encodeToString(WebHidInputReportMessage(deviceKey = deviceKey, reportId = reportId, data = b64)),
            )
        }
    }

    private suspend fun sendReport(deviceKey: String, reportId: Int, data: ByteArray) = withContext(ioDispatcher) {
        val session = openSessions[deviceKey]
            ?: throw WebUsbException("InvalidStateError", "HID device is not open")
        val framed = WebHidPolicy.frameReportPayload(reportId, data)
        val outEp = session.info.outEndpointNumber
        if (outEp != null) {
            val res = session.handle.bulkTransferOut(outEp, framed)
            if (res.status != "ok") throw WebUsbException("NotAllowedError", "Failed to send HID output report")
        } else {
            val n = session.handle.controlTransfer(
                requestType = 0x21,
                request = WebHidPolicy.HID_REQ_SET_REPORT,
                value = WebHidPolicy.packReportValue(WebHidPolicy.REPORT_TYPE_OUTPUT, reportId),
                index = session.info.interfaceNumber,
                buffer = framed,
                length = framed.size,
                timeoutMs = HID_CONTROL_TIMEOUT_MS,
            )
            if (n < 0) throw WebUsbException("NotAllowedError", "HID SET_REPORT (output) failed")
        }
    }

    private suspend fun sendFeatureReport(deviceKey: String, reportId: Int, data: ByteArray) =
        withContext(ioDispatcher) {
            val session = openSessions[deviceKey]
                ?: throw WebUsbException("InvalidStateError", "HID device is not open")
            val framed = WebHidPolicy.frameReportPayload(reportId, data)
            val n = session.handle.controlTransfer(
                requestType = 0x21,
                request = WebHidPolicy.HID_REQ_SET_REPORT,
                value = WebHidPolicy.packReportValue(WebHidPolicy.REPORT_TYPE_FEATURE, reportId),
                index = session.info.interfaceNumber,
                buffer = framed,
                length = framed.size,
                timeoutMs = HID_CONTROL_TIMEOUT_MS,
            )
            if (n < 0) throw WebUsbException("NotAllowedError", "HID SET_REPORT (feature) failed")
        }

    private suspend fun receiveFeatureReport(deviceKey: String, reportId: Int): ByteArray =
        withContext(ioDispatcher) {
            val session = openSessions[deviceKey]
                ?: throw WebUsbException("InvalidStateError", "HID device is not open")
            val buf = ByteArray(MAX_FEATURE_REPORT_BYTES)
            val n = session.handle.controlTransfer(
                requestType = 0xA1,
                request = WebHidPolicy.HID_REQ_GET_REPORT,
                value = WebHidPolicy.packReportValue(WebHidPolicy.REPORT_TYPE_FEATURE, reportId),
                index = session.info.interfaceNumber,
                buffer = buf,
                length = buf.size,
                timeoutMs = HID_CONTROL_TIMEOUT_MS,
            )
            if (n < 0) throw WebUsbException("NotAllowedError", "HID GET_REPORT (feature) failed")
            buf.copyOf(n)
        }

    private fun closeSessionSync(deviceKey: String) {
        val session = openSessions.remove(deviceKey) ?: return
        session.pollJob?.cancel()
        session.handle.close()
    }

    private fun closeAllSessions() {
        openSessions.keys.toList().forEach(::closeSessionSync)
    }

    private fun snapshotFor(info: WebHidDeviceInfo): WebHidDeviceInfo {
        val open = openSessions[info.deviceKey] ?: return info
        return info.copy(opened = true, collections = open.collections)
    }

    private fun allHidDevices(): List<WebHidDeviceInfo> =
        backend.listDevices().flatMap(WebHidPolicy::extractHidDevices)

    private fun authorizedDevices(origin: String): List<WebHidDeviceInfo> =
        allHidDevices()
            .onEach { knownDevices[it.deviceKey] = it }
            .filter { dev ->
                permissionStore.isGranted(WebHardwarePermissionStore.NS_HID, origin, dev.deviceKey, isPrivate, sessionId) &&
                    backend.hasPermission(dev.deviceId)
            }
            .map(::snapshotFor)

    private fun requireAuthorized(origin: String, deviceKey: String) {
        if (deviceKey.isBlank() ||
            !permissionStore.isGranted(WebHardwarePermissionStore.NS_HID, origin, deviceKey, isPrivate, sessionId)
        ) {
            throw WebUsbException("SecurityError", "Access denied for HID device")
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
            .putExtra(EXTRA_HID_DEVICE_ID, deviceId)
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
        val deviceId = device?.deviceId ?: intent.getIntExtra(EXTRA_HID_DEVICE_ID, -1)
        if (deviceId != -1) pendingOsPermissions.remove(deviceId)?.complete(granted)
    }

    private fun handleDeviceAttached(intent: Intent) {
        activePicker?.let(::publishPickerPrompt)
        val origin = currentOrigin ?: return
        val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java) ?: return
        val hids = backend.findDevice(device.deviceId)?.let(WebHidPolicy::extractHidDevices).orEmpty()
        hids.forEach { info ->
            knownDevices[info.deviceKey] = info
            if (permissionStore.isGranted(WebHardwarePermissionStore.NS_HID, origin, info.deviceKey, isPrivate, sessionId) &&
                backend.hasPermission(info.deviceId)
            ) {
                eventSender?.invoke(json.encodeToString(WebHidConnectionMessage(event = "connect", device = snapshotFor(info))))
            }
        }
    }

    private fun handleDeviceDetached(intent: Intent) {
        activePicker?.let(::publishPickerPrompt)
        val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java) ?: return
        val matchingKeys = knownDevices.values.filter { it.deviceId == device.deviceId }.map { it.deviceKey } +
            openSessions.values.filter { it.info.deviceId == device.deviceId }.map { it.info.deviceKey }
        val origin = currentOrigin
        matchingKeys.distinct().forEach { key ->
            val wasOpen = openSessions.containsKey(key)
            closeSessionSync(key)
            val info = knownDevices.remove(key)
            if (origin != null && info != null &&
                (wasOpen || permissionStore.isGranted(WebHardwarePermissionStore.NS_HID, origin, key, isPrivate, sessionId))
            ) {
                eventSender?.invoke(
                    json.encodeToString(WebHidConnectionMessage(event = "disconnect", device = info.copy(opened = false))),
                )
            }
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
        }.onFailure { Log.status(TAG, "failed to register HID USB receiver", it) }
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
        send(json.encodeToString(WebHidRpcResponse(id = id, error = WebHidRpcError(name, message))))
    }
}
