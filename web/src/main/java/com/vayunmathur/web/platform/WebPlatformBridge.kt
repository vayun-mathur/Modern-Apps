@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.web.platform

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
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

private const val TAG = "WebPlatformBridge"
private const val CLIPBOARD_GRANT_KEY = "read"

@Serializable
private data class WebPlatformRpcRequest(
    val id: Int = 0,
    val op: String = "",
    val share: WebShareRequest? = null,
    val lockId: Int = 0,
    val fsOpen: FsOpenPickerOptions? = null,
    val fsSave: FsSavePickerOptions? = null,
    val handleId: String = "",
    val otherHandleId: String = "",
    val streamId: String = "",
    val keepExistingData: Boolean = false,
    val data: String = "",
    val position: Int? = null,
    val size: Int = 0,
    val name: String = "",
    val kind: String = "",
    val create: Boolean = false,
    val recursive: Boolean = false,
    val properties: List<String> = emptyList(),
    val multiple: Boolean = false,
    val clientId: String = "",
    val title: String = "",
    val body: String = "",
    val tag: String = "",
    val silent: Boolean = false,
    val count: Int? = null,
    val formats: List<String> = emptyList(),
    val text: String = "",
)

@Serializable
private data class WebPlatformRpcError(val name: String, val message: String)

@Serializable
private data class WebPlatformRpcResult(
    val lockId: Int? = null,
    val handles: List<FsHandleDescriptor>? = null,
    val handle: FsHandleDescriptor? = null,
    val file: FsFileSnapshot? = null,
    val streamId: String? = null,
    val same: Boolean? = null,
    val properties: List<String>? = null,
    val contacts: List<WebContactInfo>? = null,
    val permission: String? = null,
    val barcodes: List<WebDetectedBarcode>? = null,
    val text: String? = null,
)

@Serializable
private data class WebPlatformRpcResponse(
    val id: Int,
    val result: WebPlatformRpcResult? = null,
    val error: WebPlatformRpcError? = null,
)

@Serializable
private data class WakeLockReleasedPush(
    val type: String = "wakeLockReleased",
    val lockId: Int,
)

@Serializable
private data class NotifPermissionPush(
    val type: String = "notifPermission",
    val permission: String,
)

@Serializable
private data class NotifEventPush(
    val type: String = "notifEvent",
    val clientId: String,
    val event: String,
)

/**
 * Per-WebView bridge implementing missing W3C Platform Capability Web APIs over
 * `WebViewCompat.addWebMessageListener` (`window.__maWebPlatform`):
 * Web Share, Screen Wake Lock, File System Access, Contact Picker, Web Notifications,
 * App Badging, BarcodeDetector, and Async Clipboard (user-consented read).
 */
internal class WebPlatformBridge(
    context: Context,
    private val isPrivate: Boolean,
    isPwa: Boolean = false,
    private val permissionStore: WebHardwarePermissionStore = WebHardwarePermissionStore.shared(context),
    private val shareHelper: WebShareHelper = WebShareHelper(context),
    private val wakeLockManager: WebWakeLockManager = WebWakeLockManager.forContext(context),
    safLauncher: WebSafLauncher = NoOpSafLauncher,
    launchContactPicker: suspend () -> Uri? = { null },
    private val onConsentPrompt: (WebApiConsentPrompt?) -> Unit = {},
    requestOsNotificationPermission: suspend () -> Boolean = { true },
    notificationStore: WebNotificationPermissionStore = RoomNotificationPermissionStore(context),
    notificationPoster: WebNotificationPoster = AndroidWebNotificationPoster(context),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    private val appContext = context.applicationContext
    private val sessionId = Uuid.random().toString()
    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private val fsBridge = FileSystemAccessBridge(context, safLauncher)
    private val contactsBridge = WebContactsBridge(context, launchContactPicker)
    internal val notificationsBridge = WebNotificationsBridge(
        context = context,
        isPrivate = isPrivate,
        isPwa = isPwa,
        permissionStore = notificationStore,
        poster = notificationPoster,
        onConsentPrompt = onConsentPrompt,
        requestOsNotificationPermission = requestOsNotificationPermission,
        onNotificationEvent = { clientId, event ->
            eventSender?.invoke(json.encodeToString(NotifEventPush(clientId = clientId, event = event)))
        },
        ioDispatcher = ioDispatcher,
    )

    private val navigationGeneration = AtomicInteger(0)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var disposed = false

    @Volatile
    private var currentOrigin: String? = null

    @Volatile
    private var eventSender: ((String) -> Unit)? = null

    private var activeClipboardConsent: CompletableDeferred<Boolean>? = null
    private var attachedWebView: WeakReference<WebView>? = null
    private var scriptHandle: ScriptHandler? = null
    private var messageListenerInstalled = false
    private var documentStartInstalled = false

    fun attach(webView: WebView) {
        if (disposed) return
        attachedWebView = WeakReference(webView)
        notificationsBridge.registerReceiver()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) && !messageListenerInstalled) {
            runCatching {
                WebViewCompat.addWebMessageListener(
                    webView,
                    WebPlatformJs.CHANNEL_NAME,
                    setOf("*"),
                ) { _, message, sourceOrigin, isMainFrame, replyProxy ->
                    handleWebMessage(message, sourceOrigin.toString(), isMainFrame, replyProxy)
                }
                messageListenerInstalled = true
            }.onFailure { Log.status(TAG, "WebPlatform message listener unavailable", it) }
        }
        if (messageListenerInstalled &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            !documentStartInstalled
        ) {
            runCatching {
                scriptHandle?.remove()
                scriptHandle = null
                scriptHandle = WebViewCompat.addDocumentStartJavaScript(webView, WebPlatformJs.SCRIPT, setOf("*"))
                documentStartInstalled = true
            }.onFailure { Log.status(TAG, "WebPlatform document-start script rejected", it) }
        }
    }

    fun onNavigationStarted(view: WebView?, url: String?) {
        if (disposed) return
        navigationGeneration.incrementAndGet()
        eventSender = null
        val nextOrigin = WebUsbPolicy.normalizeWebUsbOrigin(url)
        currentOrigin = nextOrigin
        cancelClipboardConsent()
        wakeLockManager.releaseAllForOwner(sessionId)
        fsBridge.clearAll()
        if (view != null && messageListenerInstalled && !documentStartInstalled && nextOrigin != null) {
            runCatching { view.evaluateJavascript(WebPlatformJs.SCRIPT, null) }
                .onFailure { Log.status(TAG, "WebPlatform fallback injection failed", it) }
        }
    }

    fun onPause() {
        // W3C Screen Wake Lock: auto-release all screen wake locks when page loses visibility.
        wakeLockManager.releaseAllForOwner(sessionId)
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        navigationGeneration.incrementAndGet()
        eventSender = null
        cancelClipboardConsent()
        wakeLockManager.releaseAllForOwner(sessionId)
        fsBridge.clearAll()
        notificationsBridge.dispose()
        if (isPrivate) permissionStore.clearPrivateSession(sessionId)
        runCatching { scriptHandle?.remove() }
        scriptHandle = null
        documentStartInstalled = false
        if (messageListenerInstalled) {
            removeWebMessageListenerSafely(attachedWebView?.get(), WebPlatformJs.CHANNEL_NAME)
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
        val req = runCatching { json.decodeFromString<WebPlatformRpcRequest>(rawJson) }.getOrNull() ?: return
        val initialGen = navigationGeneration.get()
        val initialSend = makeSend(initialGen)
        if (!isMainFrame) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "Platform Web APIs are only available in top-level frames")
            return
        }
        val origin = WebUsbPolicy.normalizeWebUsbOrigin(sourceOrigin)
        if (origin == null) {
            if (req.id != 0) sendError(initialSend, req.id, "SecurityError", "This Web API requires a secure context")
            return
        }
        val gen = if (currentOrigin != null && currentOrigin != origin) {
            val nextGen = navigationGeneration.incrementAndGet()
            eventSender = null
            cancelClipboardConsent()
            wakeLockManager.releaseAllForOwner(sessionId)
            fsBridge.clearAll()
            nextGen
        } else {
            initialGen
        }
        val send = if (gen == initialGen) initialSend else makeSend(gen)
        currentOrigin = origin
        eventSender = send

        if (req.op == "init") {
            scope.launch {
                val perm = notificationsBridge.getPermissionState(origin)
                send(json.encodeToString(NotifPermissionPush(permission = perm)))
            }
            return
        }

        scope.launch {
            try {
                val result = dispatchRpc(origin, req)
                send(json.encodeToString(WebPlatformRpcResponse(id = req.id, result = result)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: WebUsbException) {
                sendError(send, req.id, e.domName, e.message)
            } catch (e: Throwable) {
                Log.error(TAG, "WebPlatform op '${req.op}' failed", e)
                sendError(send, req.id, "UnknownError", e.message ?: "Platform operation failed")
            }
        }
    }

    private suspend fun dispatchRpc(origin: String, req: WebPlatformRpcRequest): WebPlatformRpcResult =
        when (req.op) {
            "share" -> {
                val payload = req.share ?: throw WebUsbException("TypeError", "ShareData is required")
                withContext(ioDispatcher) { shareHelper.share(payload) }
                WebPlatformRpcResult()
            }
            "wakeLockRequest" -> {
                val id = wakeLockManager.acquire(sessionId) { releasedId ->
                    eventSender?.invoke(json.encodeToString(WakeLockReleasedPush(lockId = releasedId)))
                }
                WebPlatformRpcResult(lockId = id)
            }
            "wakeLockRelease" -> {
                wakeLockManager.release(req.lockId)
                WebPlatformRpcResult()
            }
            "fsShowOpen" -> WebPlatformRpcResult(
                handles = fsBridge.showOpenFilePicker(origin, req.fsOpen ?: FsOpenPickerOptions()),
            )
            "fsShowSave" -> WebPlatformRpcResult(
                handle = fsBridge.showSaveFilePicker(origin, req.fsSave ?: FsSavePickerOptions()),
            )
            "fsShowDir" -> WebPlatformRpcResult(handle = fsBridge.showDirectoryPicker(origin))
            "fsGetFile" -> WebPlatformRpcResult(
                file = withContext(ioDispatcher) { fsBridge.getFile(origin, req.handleId) },
            )
            "fsCreateWritable" -> WebPlatformRpcResult(
                streamId = withContext(ioDispatcher) {
                    fsBridge.createWritable(origin, req.handleId, req.keepExistingData)
                },
            )
            "fsWrite" -> {
                val bytes = decodeBase64(req.data)
                withContext(ioDispatcher) { fsBridge.writeChunk(origin, req.streamId, bytes, req.position) }
                WebPlatformRpcResult()
            }
            "fsSeek" -> {
                fsBridge.seekWritable(origin, req.streamId, req.position ?: 0)
                WebPlatformRpcResult()
            }
            "fsTruncate" -> {
                fsBridge.truncateWritable(origin, req.streamId, req.size)
                WebPlatformRpcResult()
            }
            "fsCloseWritable" -> {
                withContext(ioDispatcher) { fsBridge.closeWritable(origin, req.streamId) }
                WebPlatformRpcResult()
            }
            "fsAbortWritable" -> {
                fsBridge.abortWritable(origin, req.streamId)
                WebPlatformRpcResult()
            }
            "fsListDir" -> WebPlatformRpcResult(
                handles = withContext(ioDispatcher) { fsBridge.listDirectory(origin, req.handleId) },
            )
            "fsGetChild" -> WebPlatformRpcResult(
                handle = withContext(ioDispatcher) {
                    fsBridge.getChildHandle(origin, req.handleId, req.name, req.kind, req.create)
                },
            )
            "fsRemoveEntry" -> {
                withContext(ioDispatcher) { fsBridge.removeEntry(origin, req.handleId, req.name) }
                WebPlatformRpcResult()
            }
            "fsIsSameEntry" -> WebPlatformRpcResult(
                same = fsBridge.isSameEntry(origin, req.handleId, req.otherHandleId),
            )
            "contactsProperties" -> WebPlatformRpcResult(properties = contactsBridge.supportedProperties())
            "contactsSelect" -> WebPlatformRpcResult(contacts = contactsBridge.select(req.properties))
            "notifRequestPermission" -> WebPlatformRpcResult(
                permission = notificationsBridge.requestPermission(origin),
            )
            "notifShow" -> {
                notificationsBridge.showNotification(origin, req.clientId, req.title, req.body, req.tag, req.silent)
                WebPlatformRpcResult()
            }
            "notifClose" -> {
                notificationsBridge.closeNotification(req.clientId)
                WebPlatformRpcResult()
            }
            "badgeSet" -> {
                notificationsBridge.setAppBadge(origin, req.count)
                WebPlatformRpcResult()
            }
            "badgeClear" -> {
                notificationsBridge.clearAppBadge(origin)
                WebPlatformRpcResult()
            }
            "barcodeDetect" -> {
                WebBarcodeDetector.findUnsupportedFormat(req.formats)?.let {
                    throw WebUsbException("TypeError", "Unsupported barcode format: $it")
                }
                val found = withContext(ioDispatcher) {
                    WebBarcodeDetector.detectFromImageBase64(req.data, req.formats)
                }
                WebPlatformRpcResult(barcodes = found)
            }
            "clipboardWriteText" -> {
                val cm = appContext.getSystemService(ClipboardManager::class.java)
                    ?: throw WebUsbException("NotAllowedError", "Clipboard unavailable")
                cm.setPrimaryClip(ClipData.newPlainText(origin, req.text))
                WebPlatformRpcResult()
            }
            "clipboardReadText" -> {
                ensureClipboardReadAuthorized(origin)
                val cm = appContext.getSystemService(ClipboardManager::class.java)
                    ?: throw WebUsbException("NotAllowedError", "Clipboard unavailable")
                val txt = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                    ?.coerceToText(appContext)?.toString().orEmpty()
                WebPlatformRpcResult(text = txt)
            }
            else -> throw WebUsbException("NotSupportedError", "Unsupported WebPlatform op: ${req.op}")
        }

    private suspend fun ensureClipboardReadAuthorized(origin: String) {
        if (permissionStore.isGranted(
                WebHardwarePermissionStore.NS_CLIPBOARD, origin, CLIPBOARD_GRANT_KEY, isPrivate, sessionId,
            )
        ) {
            return
        }
        cancelClipboardConsent()
        val def = CompletableDeferred<Boolean>()
        activeClipboardConsent = def
        onConsentPrompt(
            WebApiConsentPrompt(
                kind = WebApiConsentKind.CLIPBOARD_READ,
                origin = origin,
                host = BrowserUtils.hostFromUrl(origin).ifBlank { origin },
                onAllow = { def.complete(true) },
                onDeny = { def.complete(false) },
            ),
        )
        val allowed = try {
            def.await()
        } finally {
            if (activeClipboardConsent === def) {
                activeClipboardConsent = null
                onConsentPrompt(null)
            }
        }
        if (!allowed) throw WebUsbException("NotAllowedError", "Clipboard read permission denied")
        permissionStore.grant(
            WebHardwarePermissionStore.NS_CLIPBOARD, origin, CLIPBOARD_GRANT_KEY, isPrivate, sessionId,
        )
    }

    private fun cancelClipboardConsent() {
        activeClipboardConsent?.complete(false)
        activeClipboardConsent = null
        onConsentPrompt(null)
    }

    private fun decodeBase64(data: String): ByteArray {
        if (data.isEmpty()) return ByteArray(0)
        return try {
            Base64.decode(data, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            throw WebUsbException("TypeError", "Invalid base64 payload")
        }
    }

    private fun sendError(send: (String) -> Unit, id: Int, name: String, message: String) {
        send(json.encodeToString(WebPlatformRpcResponse(id = id, error = WebPlatformRpcError(name, message))))
    }
}

/** Default no-op SAF launcher used when no ActivityResult host is attached. */
object NoOpSafLauncher : WebSafLauncher {
    override suspend fun openFiles(request: FilePickerRequest): List<Uri>? = null
    override suspend fun createFile(suggestedName: String, mimeType: String): Uri? = null
    override suspend fun openDirectory(): Uri? = null
}
