@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.web.platform

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Build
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
import com.vayunmathur.web.domain.WebMidiPolicy
import com.vayunmathur.web.domain.WebMidiPortInfo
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

private const val TAG = "WebMidiBridge"
private const val MIDI_GRANT_BASIC = "basic"
private const val MIDI_GRANT_SYSEX = "sysex"

/** Abstraction over Android [MidiManager] for testability. */
internal interface WebMidiBackend {
    fun isAvailable(): Boolean
    fun listPorts(): List<WebMidiPortInfo>
    fun registerDeviceListener(onPortChanged: (WebMidiPortInfo) -> Unit): () -> Unit
    suspend fun openPort(portId: String, onMessage: (ByteArray) -> Unit): WebMidiPortInfo
    fun closePort(portId: String)
    fun send(portId: String, data: ByteArray, timestampMs: Double)
    fun closeAll()
}

/** Real Android [MidiManager] backend. */
internal class AndroidMidiBackend(context: Context) : WebMidiBackend {
    private val appContext = context.applicationContext
    private val manager: MidiManager? = runCatching {
        appContext.getSystemService(MidiManager::class.java)
    }.getOrNull()
    private val handler = Handler(Looper.getMainLooper())

    private val openDevices = ConcurrentHashMap<Int, MidiDevice>()
    private val openInputs = ConcurrentHashMap<String, MidiOutputPort>() // Android output port -> JS MIDIInput
    private val openOutputs = ConcurrentHashMap<String, MidiInputPort>() // Android input port -> JS MIDIOutput

    override fun isAvailable(): Boolean = manager != null

    @Suppress("DEPRECATION")
    private fun allDeviceInfos(): List<MidiDeviceInfo> {
        val mgr = manager ?: return emptyList()
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                mgr.getDevicesForTransport(MidiManager.TRANSPORT_MIDI_BYTE_STREAM).toList()
            } else {
                mgr.devices.toList()
            }
        }.getOrDefault(emptyList())
    }

    override fun listPorts(): List<WebMidiPortInfo> = allDeviceInfos().flatMap(::portsForDevice)

    @Suppress("DEPRECATION")
    override fun registerDeviceListener(onPortChanged: (WebMidiPortInfo) -> Unit): () -> Unit {
        val mgr = manager ?: return {}
        val callback = object : MidiManager.DeviceCallback() {
            override fun onDeviceAdded(device: MidiDeviceInfo) {
                portsForDevice(device).forEach(onPortChanged)
            }

            override fun onDeviceRemoved(device: MidiDeviceInfo) {
                portsForDevice(device).forEach { p ->
                    closePort(p.id)
                    onPortChanged(p.copy(state = "disconnected", connection = "closed"))
                }
                openDevices.remove(device.id)?.let { runCatching { it.close() } }
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                mgr.registerDeviceCallback(MidiManager.TRANSPORT_MIDI_BYTE_STREAM, { r -> handler.post(r) }, callback)
            } else {
                mgr.registerDeviceCallback(callback, handler)
            }
        }.onFailure { Log.status(TAG, "registerDeviceCallback failed", it) }
        return { runCatching { mgr.unregisterDeviceCallback(callback) } }
    }

    override suspend fun openPort(portId: String, onMessage: (ByteArray) -> Unit): WebMidiPortInfo {
        val mgr = manager ?: throw WebUsbException("NotSupportedError", "MIDI is unavailable")
        val parts = portId.split(':')
        if (parts.size != 3) throw WebUsbException("NotFoundError", "Invalid MIDI port id: $portId")
        val type = parts[0]
        val deviceId = parts[1].toIntOrNull() ?: throw WebUsbException("NotFoundError", "Invalid MIDI device id")
        val portNum = parts[2].toIntOrNull() ?: throw WebUsbException("NotFoundError", "Invalid MIDI port number")
        val info = allDeviceInfos().firstOrNull { it.id == deviceId }
            ?: throw WebUsbException("NotFoundError", "MIDI device $deviceId not found")

        val midiDevice = openDevices[deviceId] ?: openMidiDevice(mgr, info).also { openDevices[deviceId] = it }

        // Note Android's naming is inverted relative to Web MIDI host:
        // - Web MIDIInput reads FROM device's OutputPort.
        // - Web MIDIOutput writes TO device's InputPort.
        if (type == "input") {
            if (!openInputs.containsKey(portId)) {
                val outPort = midiDevice.openOutputPort(portNum)
                    ?: throw WebUsbException("NetworkError", "Unable to open MIDI input port $portId")
                outPort.connect(
                    object : MidiReceiver() {
                        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
                            if (count > 0) onMessage(msg.copyOfRange(offset, offset + count))
                        }
                    },
                )
                openInputs[portId] = outPort
            }
        } else if (type == "output") {
            if (!openOutputs.containsKey(portId)) {
                val inPort = midiDevice.openInputPort(portNum)
                    ?: throw WebUsbException("NetworkError", "Unable to open MIDI output port $portId")
                openOutputs[portId] = inPort
            }
        } else {
            throw WebUsbException("NotFoundError", "Unknown MIDI port type: $type")
        }

        val base = portsForDevice(info).firstOrNull { it.id == portId }
            ?: WebMidiPortInfo(id = portId, type = type)
        return base.copy(connection = "open")
    }

    override fun closePort(portId: String) {
        openInputs.remove(portId)?.let { runCatching { it.close() } }
        openOutputs.remove(portId)?.let { runCatching { it.close() } }
    }

    override fun send(portId: String, data: ByteArray, timestampMs: Double) {
        val port = openOutputs[portId]
            ?: throw WebUsbException("InvalidStateError", "MIDI output port is not open")
        val tsNanos = if (timestampMs > 0.0) (timestampMs * 1_000_000.0).toLong() else 0L
        runCatching { port.send(data, 0, data.size, tsNanos) }
            .onFailure { throw WebUsbException("NetworkError", it.message ?: "MIDI send failed") }
    }

    override fun closeAll() {
        openInputs.values.forEach { runCatching { it.close() } }
        openInputs.clear()
        openOutputs.values.forEach { runCatching { it.close() } }
        openOutputs.clear()
        openDevices.values.forEach { runCatching { it.close() } }
        openDevices.clear()
    }

    private suspend fun openMidiDevice(mgr: MidiManager, info: MidiDeviceInfo): MidiDevice {
        val def = CompletableDeferred<MidiDevice?>()
        mgr.openDevice(info, { device -> def.complete(device) }, handler)
        return def.await() ?: throw WebUsbException("NetworkError", "Failed to open MIDI device ${info.id}")
    }

    private fun portsForDevice(device: MidiDeviceInfo): List<WebMidiPortInfo> {
        val props = device.properties
        val manufacturer = props.getString(MidiDeviceInfo.PROPERTY_MANUFACTURER).orEmpty()
        val devName = props.getString(MidiDeviceInfo.PROPERTY_NAME)
            ?: props.getString(MidiDeviceInfo.PROPERTY_PRODUCT)
            ?: "MIDI Device"
        val version = props.getString(MidiDeviceInfo.PROPERTY_VERSION).orEmpty()
        return device.ports.map { port ->
            // Device OUTPUT port is a Web MIDI "input"; device INPUT port is a Web MIDI "output".
            val webType = if (port.type == MidiDeviceInfo.PortInfo.TYPE_OUTPUT) "input" else "output"
            val id = WebMidiPolicy.buildPortId(device.id, webType, port.portNumber)
            val isOpen = openInputs.containsKey(id) || openOutputs.containsKey(id)
            WebMidiPortInfo(
                id = id,
                manufacturer = manufacturer,
                name = port.name?.takeIf { it.isNotBlank() } ?: devName,
                version = version,
                type = webType,
                state = "connected",
                connection = if (isOpen) "open" else "closed",
            )
        }
    }
}

@Serializable
private data class WebMidiRpcRequest(
    val id: Int = 0,
    val op: String = "",
    val sysex: Boolean = false,
    val portId: String = "",
    val data: String = "",
    val timestamp: Double = 0.0,
)

@Serializable
private data class WebMidiRpcError(val name: String, val message: String)

@Serializable
private data class WebMidiRpcResult(
    val sysexEnabled: Boolean? = null,
    val inputs: List<WebMidiPortInfo>? = null,
    val outputs: List<WebMidiPortInfo>? = null,
    val port: WebMidiPortInfo? = null,
)

@Serializable
private data class WebMidiRpcResponse(
    val id: Int,
    val result: WebMidiRpcResult? = null,
    val error: WebMidiRpcError? = null,
)

@Serializable
private data class WebMidiMessagePush(
    val type: String = "midimessage",
    val portId: String,
    val data: String,
)

@Serializable
private data class WebMidiStateChangePush(
    val type: String = "statechange",
    val port: WebMidiPortInfo,
)

/**
 * Per-WebView W3C Web MIDI bridge (`navigator.requestMIDIAccess`) backed by Android [MidiManager].
 * Enforces per-origin consent (with a stricter prompt for `sysex: true`) and filters SysEx messages
 * unless `sysexEnabled == true`.
 */
internal class WebMidiBridge(
    context: Context,
    private val isPrivate: Boolean,
    private val permissionStore: WebHardwarePermissionStore = WebHardwarePermissionStore.shared(context),
    private val backend: WebMidiBackend = AndroidMidiBackend(context),
    private val onConsentPrompt: (WebApiConsentPrompt?) -> Unit = {},
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val sessionId = Uuid.random().toString()
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private val navigationGeneration = AtomicInteger(0)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var disposed = false

    @Volatile
    private var currentOrigin: String? = null

    @Volatile
    private var eventSender: ((String) -> Unit)? = null

    @Volatile
    private var grantedSysexForPage = false

    private var unregisterListener: (() -> Unit)? = null
    private var activeConsent: CompletableDeferred<Boolean>? = null
    private var attachedWebView: WeakReference<WebView>? = null
    private var scriptHandle: ScriptHandler? = null
    private var messageListenerInstalled = false
    private var documentStartInstalled = false

    fun attach(webView: WebView) {
        if (disposed) return
        attachedWebView = WeakReference(webView)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && !messageListenerInstalled) {
            runCatching {
                WebViewCompat.addWebMessageListener(
                    webView,
                    WebMidiJs.CHANNEL_NAME,
                    setOf("*"),
                ) { _, message, sourceOrigin, isMainFrame, replyProxy ->
                    handleWebMessage(message, sourceOrigin.toString(), isMainFrame, replyProxy)
                }
                messageListenerInstalled = true
            }.onFailure { Log.status(TAG, "WebMIDI message listener unavailable", it) }
        }
        if (messageListenerInstalled &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            !documentStartInstalled
        ) {
            runCatching {
                scriptHandle?.remove()
                scriptHandle = null
                scriptHandle = WebViewCompat.addDocumentStartJavaScript(webView, WebMidiJs.SCRIPT, setOf("*"))
                documentStartInstalled = true
            }.onFailure { Log.status(TAG, "WebMIDI document-start script rejected", it) }
        }
    }

    fun onNavigationStarted(view: WebView?, url: String?) {
        if (disposed) return
        navigationGeneration.incrementAndGet()
        eventSender = null
        val nextOrigin = WebUsbPolicy.normalizeWebUsbOrigin(url)
        currentOrigin = nextOrigin
        releaseMidiSession()
        if (view != null && messageListenerInstalled && !documentStartInstalled && nextOrigin != null) {
            runCatching { view.evaluateJavascript(WebMidiJs.SCRIPT, null) }
                .onFailure { Log.status(TAG, "WebMIDI fallback injection failed", it) }
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        navigationGeneration.incrementAndGet()
        eventSender = null
        releaseMidiSession()
        if (isPrivate) permissionStore.clearPrivateSession(sessionId)
        runCatching { scriptHandle?.remove() }
        scriptHandle = null
        documentStartInstalled = false
        if (messageListenerInstalled) {
            removeWebMessageListenerSafely(attachedWebView?.get(), WebMidiJs.CHANNEL_NAME)
            messageListenerInstalled = false
        }
        attachedWebView = null
        scope.cancel()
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
        val req = runCatching { json.decodeFromString<WebMidiRpcRequest>(rawJson) }.getOrNull() ?: return
        val initialGen = navigationGeneration.get()
        val initialSend = makeSend(initialGen)
        if (!isMainFrame) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "Web MIDI is only available in top-level frames")
            return
        }
        val origin = WebUsbPolicy.normalizeWebUsbOrigin(sourceOrigin)
        if (origin == null) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "Web MIDI requires a secure context")
            return
        }
        val gen = if (currentOrigin != null && currentOrigin != origin) {
            val nextGen = navigationGeneration.incrementAndGet()
            eventSender = null
            releaseMidiSession()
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
                send(json.encodeToString(WebMidiRpcResponse(id = req.id, result = result)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: WebUsbException) {
                sendError(send, req.id, e.domName, e.message)
            } catch (e: Throwable) {
                Log.error(TAG, "WebMIDI op '${req.op}' failed", e)
                sendError(send, req.id, "SecurityError", e.message ?: "MIDI operation failed")
            }
        }
    }

    private suspend fun dispatchRpc(origin: String, req: WebMidiRpcRequest): WebMidiRpcResult = when (req.op) {
        "requestMIDIAccess" -> {
            ensureMidiAuthorized(origin, req.sysex)
            if (req.sysex) grantedSysexForPage = true
            ensureDeviceListener()
            val ports = withContext(ioDispatcher) { backend.listPorts() }
            WebMidiRpcResult(
                sysexEnabled = req.sysex,
                inputs = ports.filter { it.type == "input" },
                outputs = ports.filter { it.type == "output" },
            )
        }
        "openPort" -> {
            requireMidiGranted(origin, requireSysex = false)
            val opened = withContext(ioDispatcher) {
                backend.openPort(req.portId) { msgBytes ->
                    if (!grantedSysexForPage && WebMidiPolicy.isSysExMessage(msgBytes)) return@openPort
                    val b64 = Base64.encodeToString(msgBytes, Base64.NO_WRAP)
                    eventSender?.invoke(
                        json.encodeToString(WebMidiMessagePush(portId = req.portId, data = b64)),
                    )
                }
            }
            WebMidiRpcResult(port = opened)
        }
        "closePort" -> {
            requireMidiGranted(origin, requireSysex = false)
            withContext(ioDispatcher) { backend.closePort(req.portId) }
            WebMidiRpcResult()
        }
        "send" -> {
            requireMidiGranted(origin, requireSysex = false)
            val bytes = decodeBase64(req.data)
            val sysexOk = grantedSysexForPage &&
                permissionStore.isGranted(WebHardwarePermissionStore.NS_MIDI, origin, MIDI_GRANT_SYSEX, isPrivate, sessionId)
            val err = WebMidiPolicy.validateOutgoingMessage(bytes, sysexOk)
            if (err != null) {
                throw WebUsbException(err, if (err == "InvalidAccessError") "System exclusive MIDI messages are not allowed" else "Invalid MIDI message")
            }
            withContext(ioDispatcher) {
                // Lazily open output port if send() was called before explicit open(), per W3C Web MIDI.
                runCatching { backend.send(req.portId, bytes, req.timestamp) }.getOrElse {
                    backend.openPort(req.portId) {}
                    backend.send(req.portId, bytes, req.timestamp)
                }
            }
            WebMidiRpcResult()
        }
        else -> throw WebUsbException("NotSupportedError", "Unsupported WebMIDI op: ${req.op}")
    }

    private suspend fun ensureMidiAuthorized(origin: String, sysex: Boolean) {
        if (!backend.isAvailable()) {
            throw WebUsbException("NotSupportedError", "MIDI is not supported on this device.")
        }
        val key = if (sysex) MIDI_GRANT_SYSEX else MIDI_GRANT_BASIC
        if (permissionStore.isGranted(WebHardwarePermissionStore.NS_MIDI, origin, key, isPrivate, sessionId)) {
            return
        }
        if (!sysex &&
            permissionStore.isGranted(WebHardwarePermissionStore.NS_MIDI, origin, MIDI_GRANT_SYSEX, isPrivate, sessionId)
        ) {
            return
        }
        activeConsent?.complete(false)
        val def = CompletableDeferred<Boolean>()
        activeConsent = def
        onConsentPrompt(
            WebApiConsentPrompt(
                kind = if (sysex) WebApiConsentKind.MIDI_SYSEX else WebApiConsentKind.MIDI,
                origin = origin,
                host = BrowserUtils.hostFromUrl(origin).ifBlank { origin },
                onAllow = { def.complete(true) },
                onDeny = { def.complete(false) },
            ),
        )
        val allowed = try {
            def.await()
        } finally {
            if (activeConsent === def) {
                activeConsent = null
                onConsentPrompt(null)
            }
        }
        if (!allowed) {
            throw WebUsbException("SecurityError", "MIDI access denied by user.")
        }
        permissionStore.grant(WebHardwarePermissionStore.NS_MIDI, origin, key, isPrivate, sessionId)
    }

    private fun requireMidiGranted(origin: String, requireSysex: Boolean) {
        val hasSysex = permissionStore.isGranted(
            WebHardwarePermissionStore.NS_MIDI, origin, MIDI_GRANT_SYSEX, isPrivate, sessionId,
        )
        val hasBasic = hasSysex || permissionStore.isGranted(
            WebHardwarePermissionStore.NS_MIDI, origin, MIDI_GRANT_BASIC, isPrivate, sessionId,
        )
        if ((requireSysex && !hasSysex) || !hasBasic) {
            throw WebUsbException("SecurityError", "MIDI access not granted for origin")
        }
    }

    private fun ensureDeviceListener() {
        if (unregisterListener != null) return
        unregisterListener = backend.registerDeviceListener { port ->
            eventSender?.invoke(json.encodeToString(WebMidiStateChangePush(port = port)))
        }
    }

    private fun releaseMidiSession() {
        activeConsent?.complete(false)
        activeConsent = null
        onConsentPrompt(null)
        grantedSysexForPage = false
        unregisterListener?.invoke()
        unregisterListener = null
        backend.closeAll()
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
        send(json.encodeToString(WebMidiRpcResponse(id = id, error = WebMidiRpcError(name, message))))
    }
}
