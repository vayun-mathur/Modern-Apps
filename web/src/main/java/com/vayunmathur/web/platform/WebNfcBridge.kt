@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.web.platform

import android.app.Activity
import android.content.Context
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.findActivity
import com.vayunmathur.web.domain.WebNfcCodec
import com.vayunmathur.web.domain.WebNfcMessage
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.uuid.Uuid

private const val TAG = "WebNfcBridge"
private const val NFC_GRANT_KEY = "*"

/** Abstraction over Android [NfcAdapter] reader mode for testability. */
internal interface WebNfcBackend {
    fun isAvailable(): Boolean
    fun enableReaderMode(onTagDiscovered: (WebNfcDiscoveredTag) -> Unit): Boolean
    fun disableReaderMode()
}

/** Abstraction over an Android NFC [Tag] for pure unit testing. */
internal interface WebNfcDiscoveredTag {
    val serialNumber: String
    fun readNdefBytes(): ByteArray?
    fun writeNdefBytes(bytes: ByteArray, overwrite: Boolean): Boolean
    fun makeReadOnly(): Boolean
}

/** Real Android [NfcAdapter] reader-mode backend. */
internal class AndroidNfcBackend(private val context: Context) : WebNfcBackend {
    private val adapter: NfcAdapter? get() = runCatching { NfcAdapter.getDefaultAdapter(context) }.getOrNull()
    private var readerActivity: Activity? = null

    override fun isAvailable(): Boolean = adapter != null

    override fun enableReaderMode(onTagDiscovered: (WebNfcDiscoveredTag) -> Unit): Boolean {
        val nfc = adapter ?: return false
        val activity = context.findActivity() ?: return false
        val flags = NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NFC_V or
            NfcAdapter.FLAG_READER_NFC_BARCODE
        return runCatching {
            nfc.enableReaderMode(
                activity,
                { tag -> onTagDiscovered(AndroidDiscoveredTag(tag)) },
                flags,
                null,
            )
            readerActivity = activity
            true
        }.getOrElse { e ->
            Log.status(TAG, "NfcAdapter.enableReaderMode failed", e)
            false
        }
    }

    override fun disableReaderMode() {
        val act = readerActivity ?: context.findActivity()
        readerActivity = null
        if (act != null) {
            runCatching { adapter?.disableReaderMode(act) }
                .onFailure { Log.status(TAG, "NfcAdapter.disableReaderMode failed", it) }
        }
    }
}

private class AndroidDiscoveredTag(private val tag: Tag) : WebNfcDiscoveredTag {
    override val serialNumber: String = WebNfcCodec.formatSerialNumber(tag.id)

    override fun readNdefBytes(): ByteArray? {
        val ndef = Ndef.get(tag) ?: return null
        return runCatching {
            ndef.connect()
            try {
                (ndef.ndefMessage ?: ndef.cachedNdefMessage)?.toByteArray() ?: ByteArray(0)
            } finally {
                runCatching { ndef.close() }
            }
        }.getOrNull()
    }

    override fun writeNdefBytes(bytes: ByteArray, overwrite: Boolean): Boolean {
        val msg = NdefMessage(bytes)
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            return runCatching {
                ndef.connect()
                try {
                    if (!ndef.isWritable) return false
                    if (!overwrite) {
                        val existing = ndef.ndefMessage ?: ndef.cachedNdefMessage
                        if (existing != null && existing.records.isNotEmpty()) return false
                    }
                    if (ndef.maxSize < bytes.size) return false
                    ndef.writeNdefMessage(msg)
                    true
                } finally {
                    runCatching { ndef.close() }
                }
            }.getOrDefault(false)
        }
        val formatable = NdefFormatable.get(tag) ?: return false
        return runCatching {
            formatable.connect()
            try {
                formatable.format(msg)
                true
            } finally {
                runCatching { formatable.close() }
            }
        }.getOrDefault(false)
    }

    override fun makeReadOnly(): Boolean {
        val ndef = Ndef.get(tag) ?: return false
        return runCatching {
            ndef.connect()
            try {
                if (!ndef.canMakeReadOnly()) return false
                ndef.makeReadOnly()
            } finally {
                runCatching { ndef.close() }
            }
        }.getOrDefault(false)
    }
}

@Serializable
private data class WebNfcRpcRequest(
    val id: Int = 0,
    val op: String = "",
    val message: WebNfcMessage? = null,
    val overwrite: Boolean = true,
)

@Serializable
private data class WebNfcRpcError(val name: String, val message: String)

@Serializable
private data class WebNfcRpcResponse(
    val id: Int,
    val result: Map<String, Boolean>? = null,
    val error: WebNfcRpcError? = null,
)

@Serializable
private data class WebNfcReadingEvent(
    val type: String = "reading",
    val serialNumber: String,
    val message: WebNfcMessage,
)

@Serializable
private data class WebNfcReadingErrorEvent(
    val type: String = "readingerror",
)

/**
 * Per-WebView W3C Web NFC bridge (`window.NDEFReader`) backed by Android
 * [NfcAdapter.enableReaderMode]. Prompts per origin before enabling NFC reader mode and
 * always disables reader mode on pause, navigation, or disposal.
 */
internal class WebNfcBridge(
    context: Context,
    private val isPrivate: Boolean,
    private val permissionStore: WebHardwarePermissionStore = WebHardwarePermissionStore.shared(context),
    private val backend: WebNfcBackend = AndroidNfcBackend(context),
    private val onConsentPrompt: (WebApiConsentPrompt?) -> Unit = {},
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val sessionId = Uuid.random().toString()
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private sealed class PendingTagOp {
        abstract val deferred: CompletableDeferred<Unit>

        data class Write(
            val bytes: ByteArray,
            val overwrite: Boolean,
            override val deferred: CompletableDeferred<Unit>,
        ) : PendingTagOp()

        data class MakeReadOnly(
            override val deferred: CompletableDeferred<Unit>,
        ) : PendingTagOp()
    }

    private val navigationGeneration = AtomicInteger(0)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var disposed = false

    @Volatile
    private var currentOrigin: String? = null

    @Volatile
    private var eventSender: ((String) -> Unit)? = null

    @Volatile
    private var scanning = false

    @Volatile
    private var readerEnabled = false

    @Volatile
    private var pendingTagOp: PendingTagOp? = null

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
                    WebNfcJs.CHANNEL_NAME,
                    setOf("*"),
                ) { _, message, sourceOrigin, isMainFrame, replyProxy ->
                    handleWebMessage(message, sourceOrigin.toString(), isMainFrame, replyProxy)
                }
                messageListenerInstalled = true
            }.onFailure { Log.status(TAG, "WebNFC message listener unavailable", it) }
        }
        if (messageListenerInstalled &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            !documentStartInstalled
        ) {
            runCatching {
                scriptHandle?.remove()
                scriptHandle = null
                scriptHandle = WebViewCompat.addDocumentStartJavaScript(webView, WebNfcJs.SCRIPT, setOf("*"))
                documentStartInstalled = true
            }.onFailure { Log.status(TAG, "WebNFC document-start script rejected", it) }
        }
    }

    fun onNavigationStarted(view: WebView?, url: String?) {
        if (disposed) return
        navigationGeneration.incrementAndGet()
        eventSender = null
        val nextOrigin = WebUsbPolicy.normalizeWebUsbOrigin(url)
        currentOrigin = nextOrigin
        stopAllNfcActivity()
        if (view != null && messageListenerInstalled && !documentStartInstalled && nextOrigin != null) {
            runCatching { view.evaluateJavascript(WebNfcJs.SCRIPT, null) }
                .onFailure { Log.status(TAG, "WebNFC fallback injection failed", it) }
        }
    }

    fun onPause() {
        if (readerEnabled) {
            backend.disableReaderMode()
            readerEnabled = false
        }
    }

    fun onResume() {
        if (!disposed && (scanning || pendingTagOp != null) && !readerEnabled) {
            readerEnabled = backend.enableReaderMode(::handleTagDiscovered)
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        navigationGeneration.incrementAndGet()
        eventSender = null
        stopAllNfcActivity()
        if (isPrivate) permissionStore.clearPrivateSession(sessionId)
        runCatching { scriptHandle?.remove() }
        scriptHandle = null
        documentStartInstalled = false
        if (messageListenerInstalled) {
            removeWebMessageListenerSafely(attachedWebView?.get(), WebNfcJs.CHANNEL_NAME)
            messageListenerInstalled = false
        }
        attachedWebView = null
        scope.cancel()
    }

    internal fun isReaderEnabled(): Boolean = readerEnabled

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
        val req = runCatching { json.decodeFromString<WebNfcRpcRequest>(rawJson) }.getOrNull() ?: return
        val initialGen = navigationGeneration.get()
        val initialSend = makeSend(initialGen)
        if (!isMainFrame) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "Web NFC is only available in top-level frames")
            return
        }
        val origin = WebUsbPolicy.normalizeWebUsbOrigin(sourceOrigin)
        if (origin == null) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "Web NFC requires a secure context")
            return
        }
        val gen = if (currentOrigin != null && currentOrigin != origin) {
            val nextGen = navigationGeneration.incrementAndGet()
            eventSender = null
            stopAllNfcActivity()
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
                dispatchRpc(origin, req)
                send(json.encodeToString(WebNfcRpcResponse(id = req.id, result = mapOf("ok" to true))))
            } catch (e: CancellationException) {
                throw e
            } catch (e: WebUsbException) {
                sendError(send, req.id, e.domName, e.message)
            } catch (e: Throwable) {
                Log.error(TAG, "WebNFC op '${req.op}' failed", e)
                sendError(send, req.id, "NetworkError", e.message ?: "NFC operation failed")
            }
        }
    }

    private suspend fun dispatchRpc(origin: String, req: WebNfcRpcRequest) {
        when (req.op) {
            "scan" -> {
                ensureNfcAuthorized(origin)
                scanning = true
                if (!readerEnabled) {
                    readerEnabled = backend.enableReaderMode(::handleTagDiscovered)
                    if (!readerEnabled) {
                        scanning = false
                        throw WebUsbException("NotSupportedError", "Unable to start NFC reader mode")
                    }
                }
            }
            "stopScan" -> {
                scanning = false
                if (pendingTagOp == null && readerEnabled) {
                    backend.disableReaderMode()
                    readerEnabled = false
                }
            }
            "write" -> {
                ensureNfcAuthorized(origin)
                val message = req.message ?: throw WebUsbException("TypeError", "NDEFMessage is required")
                val bytes = try {
                    WebNfcCodec.encodeMessage(message)
                } catch (e: IllegalArgumentException) {
                    throw WebUsbException("TypeError", e.message ?: "Invalid NDEF message")
                }
                val def = CompletableDeferred<Unit>()
                abortPendingOp()
                pendingTagOp = PendingTagOp.Write(bytes, req.overwrite, def)
                if (!readerEnabled) {
                    readerEnabled = backend.enableReaderMode(::handleTagDiscovered)
                    if (!readerEnabled) {
                        pendingTagOp = null
                        throw WebUsbException("NotSupportedError", "Unable to start NFC reader mode")
                    }
                }
                try {
                    def.await()
                } finally {
                    if (!scanning && pendingTagOp == null && readerEnabled) {
                        backend.disableReaderMode()
                        readerEnabled = false
                    }
                }
            }
            "makeReadOnly" -> {
                ensureNfcAuthorized(origin)
                val def = CompletableDeferred<Unit>()
                abortPendingOp()
                pendingTagOp = PendingTagOp.MakeReadOnly(def)
                if (!readerEnabled) {
                    readerEnabled = backend.enableReaderMode(::handleTagDiscovered)
                    if (!readerEnabled) {
                        pendingTagOp = null
                        throw WebUsbException("NotSupportedError", "Unable to start NFC reader mode")
                    }
                }
                try {
                    def.await()
                } finally {
                    if (!scanning && pendingTagOp == null && readerEnabled) {
                        backend.disableReaderMode()
                        readerEnabled = false
                    }
                }
            }
            "abortWrite" -> abortPendingOp()
            else -> throw WebUsbException("NotSupportedError", "Unsupported WebNFC op: ${req.op}")
        }
    }

    private suspend fun ensureNfcAuthorized(origin: String) {
        if (!backend.isAvailable()) {
            throw WebUsbException("NotSupportedError", "NFC hardware is not available on this device.")
        }
        if (permissionStore.isGranted(WebHardwarePermissionStore.NS_NFC, origin, NFC_GRANT_KEY, isPrivate, sessionId)) {
            return
        }
        activeConsent?.complete(false)
        val def = CompletableDeferred<Boolean>()
        activeConsent = def
        onConsentPrompt(
            WebApiConsentPrompt(
                kind = WebApiConsentKind.NFC,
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
            throw WebUsbException("NotAllowedError", "NFC permission denied.")
        }
        permissionStore.grant(WebHardwarePermissionStore.NS_NFC, origin, NFC_GRANT_KEY, isPrivate, sessionId)
    }

    private fun handleTagDiscovered(tag: WebNfcDiscoveredTag) {
        if (disposed) return
        scope.launch(ioDispatcher) {
            val op = pendingTagOp
            if (op != null) {
                pendingTagOp = null
                when (op) {
                    is PendingTagOp.Write -> {
                        val ok = tag.writeNdefBytes(op.bytes, op.overwrite)
                        if (ok) {
                            op.deferred.complete(Unit)
                        } else {
                            op.deferred.completeExceptionally(
                                WebUsbException("NetworkError", "Failed to write NDEF message to NFC tag"),
                            )
                        }
                    }
                    is PendingTagOp.MakeReadOnly -> {
                        val ok = tag.makeReadOnly()
                        if (ok) {
                            op.deferred.complete(Unit)
                        } else {
                            op.deferred.completeExceptionally(
                                WebUsbException("NetworkError", "Failed to make NFC tag read-only"),
                            )
                        }
                    }
                }
                return@launch
            }
            if (!scanning) return@launch
            val rawBytes = tag.readNdefBytes()
            if (rawBytes == null) {
                eventSender?.invoke(json.encodeToString(WebNfcReadingErrorEvent()))
                return@launch
            }
            val parsed = WebNfcCodec.decodeMessage(rawBytes)
            eventSender?.invoke(
                json.encodeToString(WebNfcReadingEvent(serialNumber = tag.serialNumber, message = parsed)),
            )
        }
    }

    private fun abortPendingOp() {
        val op = pendingTagOp
        pendingTagOp = null
        op?.deferred?.completeExceptionally(WebUsbException("AbortError", "The NFC operation was aborted."))
    }

    private fun stopAllNfcActivity() {
        activeConsent?.complete(false)
        activeConsent = null
        onConsentPrompt(null)
        abortPendingOp()
        scanning = false
        if (readerEnabled) {
            backend.disableReaderMode()
            readerEnabled = false
        }
    }

    private fun sendError(send: (String) -> Unit, id: Int, name: String, message: String) {
        send(json.encodeToString(WebNfcRpcResponse(id = id, error = WebNfcRpcError(name, message))))
    }
}
