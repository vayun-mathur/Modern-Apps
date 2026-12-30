package com.vayunmathur.web.platform

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.net.toUri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.openAppSettings
import com.vayunmathur.library.ui.rememberMultiplePermissionRequest
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.web.R
import com.vayunmathur.web.data.WebPrefs
import com.vayunmathur.web.domain.EffectiveShields
import com.vayunmathur.web.domain.ShieldsSettings
import com.vayunmathur.web.platform.shields.FarblingConfig
import com.vayunmathur.web.platform.shields.ShieldsRequestFilter
import com.vayunmathur.web.platform.shields.ShieldsWebViewClient
import com.vayunmathur.web.ui.LinkContextMenu
import com.vayunmathur.web.ui.WebApiConsentSheet
import com.vayunmathur.web.ui.WebFullscreenHost
import com.vayunmathur.web.ui.WebHardwarePickerSheet
import com.vayunmathur.web.ui.WebUsbDevicePickerSheet
import com.vayunmathur.web.ui.applySystemDarkMode
import com.vayunmathur.web.ui.linkUrlFromHitTest

private const val TAG = "PwaBrowser"

/**
 * Mutable wiring for the PWA WebView clients. Lives outside composition so the
 * client builders stay plain functions; the composable assigns every field.
 */
private class PwaChromeDeps(
    val context: Context,
    val fullscreenHost: WebFullscreenHost,
) {
    var onTitle: (String) -> Unit = {}
    var webViewRef: WebView? = null
    var pendingSysPermissionRequest: Pair<PermissionRequest, Array<String>>? = null
    var pendingGeoCallback: Pair<String, GeolocationPermissions.Callback>? = null
    var cameraPermissionRequest: () -> Unit = {}
    var micPermissionRequest: () -> Unit = {}
    var cameraMicPermissionRequest: () -> Unit = {}
    var locationLauncher: ActivityResultLauncher<Array<String>>? = null
    var filePickerLauncher: ActivityResultLauncher<FilePickerRequest>? = null
    var pendingFileCallback: ValueCallback<Array<Uri>>? = null
}

private class SysPermissionLaunchers(
    val camera: () -> Unit,
    val mic: () -> Unit,
    val cameraMic: () -> Unit,
)

@Composable
internal fun PwaBrowser(
    initialUrl: String,
    title: String?,
    modifier: Modifier = Modifier,
    acceptThirdPartyCookies: Boolean? = null,
) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val deps = remember(context) {
        PwaChromeDeps(context, WebFullscreenHost(context))
    }

    var currentTitle by rememberSaveable(title) { mutableStateOf(title ?: "") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var linkMenuUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingWebUsbPrompt by remember { mutableStateOf<WebUsbPickerPrompt?>(null) }
    var pendingHardwarePickerPrompt by remember { mutableStateOf<WebHardwarePickerPrompt?>(null) }
    var pendingApiConsentPrompt by remember { mutableStateOf<WebApiConsentPrompt?>(null) }
    val platformLaunchers = rememberWebPlatformLaunchers()
    deps.onTitle = { currentTitle = it }
    deps.webViewRef = webViewRef

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> onWebViewApisPaused(deps.webViewRef)
                Lifecycle.Event.ON_RESUME -> onWebViewApisResumed(deps.webViewRef)
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val sysLaunchers = rememberSysPermissionLaunchers { granted ->
        resolveSysPermissionRequest(deps.pendingSysPermissionRequest, granted)
        deps.pendingSysPermissionRequest = null
    }
    deps.cameraPermissionRequest = sysLaunchers.camera
    deps.micPermissionRequest = sysLaunchers.mic
    deps.cameraMicPermissionRequest = sysLaunchers.cameraMic
    deps.locationLauncher = rememberPwaLocationLauncher(activity, context, deps)
    deps.filePickerLauncher = rememberPwaFileLauncher(deps)

    PwaBackHandler(activity, deps) { webViewRef }

    // No Scaffold here (chromeless window), so nothing else owns the IME inset:
    // imePadding shrinks the WebView above the keyboard when a page input is
    // focused, instead of the keyboard covering the page's bottom. It is zero
    // while the keyboard is hidden, so the edge-to-edge layout is unchanged.
    Box(modifier = modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                createPwaWebView(
                    ctx = ctx,
                    initialUrl = initialUrl,
                    deps = deps,
                    acceptThirdPartyCookies = acceptThirdPartyCookies,
                    onWebUsbPrompt = { pendingWebUsbPrompt = it },
                    onHardwarePickerPrompt = { pendingHardwarePickerPrompt = it },
                    onApiConsentPrompt = { pendingApiConsentPrompt = it },
                    launchers = platformLaunchers,
                ) { url -> linkMenuUrl = url }
                    .also { webViewRef = it }
            },
            update = { wv ->
                webViewRef = wv
                deps.webViewRef = wv
                if ((wv.url ?: "") != initialUrl && wv.url.isNullOrBlank()) {
                    wv.loadUrl(initialUrl)
                }
            },
        )

        linkMenuUrl?.let { linkUrl ->
            PwaLinkMenu(
                context = context,
                linkUrl = linkUrl,
                onDismiss = { linkMenuUrl = null },
                onOpenLink = { if (BrowserUtils.canLoadInWebView(linkUrl)) webViewRef?.loadUrl(linkUrl) },
            )
        }

        pendingWebUsbPrompt?.let { prompt ->
            WebUsbDevicePickerSheet(
                origin = prompt.origin,
                host = prompt.host,
                devices = prompt.devices,
                onSelect = prompt.onSelect,
                onCancel = prompt.onCancel,
            )
        }

        pendingHardwarePickerPrompt?.let { prompt ->
            WebHardwarePickerSheet(
                kind = prompt.kind,
                origin = prompt.origin,
                host = prompt.host,
                items = prompt.items,
                isScanning = prompt.isScanning,
                onSelect = prompt.onSelect,
                onCancel = prompt.onCancel,
            )
        }

        pendingApiConsentPrompt?.let { prompt ->
            WebApiConsentSheet(
                kind = prompt.kind,
                origin = prompt.origin,
                host = prompt.host,
                onAllow = prompt.onAllow,
                onDeny = prompt.onDeny,
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            deps.pendingSysPermissionRequest?.first?.deny()
            deps.pendingSysPermissionRequest = null
            deps.pendingGeoCallback?.let { (origin, cb) -> cb.invoke(origin, false, false) }
            deps.pendingGeoCallback = null
            deliverFileResult(deps, null)
            deps.webViewRef?.let(::disposeWebViewApis)
            deps.webViewRef?.apply { stopLoading(); onPause(); destroy() }
            deps.webViewRef = null
        }
    }
}

@Composable
private fun PwaBackHandler(
    activity: ComponentActivity?,
    deps: PwaChromeDeps,
    getWebView: () -> WebView?,
) {
    BackHandler {
        val wv = getWebView()
        when {
            deps.fullscreenHost.isFullscreen -> deps.fullscreenHost.onHideCustomView()
            wv != null && wv.canGoBack() -> wv.goBack()
            else -> activity?.finish()
        }
    }
}

@Composable
private fun PwaLinkMenu(
    context: Context,
    linkUrl: String,
    onDismiss: () -> Unit,
    onOpenLink: () -> Unit,
) {
    LinkContextMenu(
        url = linkUrl,
        onDismiss = onDismiss,
        onCopyLink = {
            ExternalIntents.copyToClipboard(context, linkUrl, linkUrl)
            AppMessages.show(context.getString(R.string.link_copied))
        },
        onShareLink = {
            ExternalIntents.shareText(context, linkUrl, context.getString(R.string.share_link))
        },
        onOpenLink = onOpenLink,
    )
}

/**
 * Camera/mic launchers sharing one result handler, which drives the pending
 * WebView permission request's grant()/deny().
 */
@Composable
private fun rememberSysPermissionLaunchers(onResult: (Boolean) -> Unit): SysPermissionLaunchers {
    val camera = rememberPermissionRequest(Manifest.permission.CAMERA, onResult)
    val mic = rememberPermissionRequest(Manifest.permission.RECORD_AUDIO, onResult)
    val cameraMic = rememberMultiplePermissionRequest(
        arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
        onResult,
    )
    return SysPermissionLaunchers(camera, mic, cameraMic)
}

private fun resolveSysPermissionRequest(
    pending: Pair<PermissionRequest, Array<String>>?,
    granted: Boolean,
) {
    val (request, toGrant) = pending ?: return
    if (granted && toGrant.isNotEmpty()) request.grant(toGrant) else request.deny()
}

// Geolocation grants on EITHER fine OR coarse, so this keeps the raw multi-permission
// launcher (the shared helper reports all-granted, which would wrongly require both).
// Open app settings ONLY when BOTH are permanently denied — if either is still
// grantable the user isn't blocked.
@Composable
private fun rememberPwaLocationLauncher(
    activity: ComponentActivity?,
    context: Context,
    deps: PwaChromeDeps,
): ActivityResultLauncher<Array<String>> = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions(),
) { result ->
    val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
        result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
    val pair = deps.pendingGeoCallback
    if (granted) {
        pair?.second?.invoke(pair.first, true, false)
    } else {
        pair?.second?.invoke(pair.first, false, false)
        openSettingsIfBothPermanentlyDenied(activity, context, result)
    }
    deps.pendingGeoCallback = null
}

private fun openSettingsIfBothPermanentlyDenied(
    activity: ComponentActivity?,
    context: Context,
    result: Map<String, Boolean>,
) {
    val bothPermanentlyDenied = result.all { (perm, granted) ->
        !granted && (activity == null ||
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, perm))
    }
    if (bothPermanentlyDenied) openAppSettings(context)
}

@Composable
private fun rememberPwaFileLauncher(
    deps: PwaChromeDeps,
): ActivityResultLauncher<FilePickerRequest> = rememberLauncherForActivityResult(
    FilePickerContract(),
) { uris ->
    deliverFileResult(deps, uris)
}

private fun deliverFileResult(deps: PwaChromeDeps, value: Array<Uri>?) {
    deps.pendingFileCallback?.onReceiveValue(value)
    deps.pendingFileCallback = null
}

@SuppressLint("SetJavaScriptEnabled")
private fun createPwaWebView(
    ctx: Context,
    initialUrl: String,
    deps: PwaChromeDeps,
    acceptThirdPartyCookies: Boolean?,
    onWebUsbPrompt: (WebUsbPickerPrompt?) -> Unit,
    onHardwarePickerPrompt: (WebHardwarePickerPrompt?) -> Unit,
    onApiConsentPrompt: (WebApiConsentPrompt?) -> Unit,
    launchers: WebPlatformLaunchers,
    onLongPressLink: (String) -> Unit,
): WebView = WebView(ctx).apply {
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
    layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    val cookieManager = CookieManager.getInstance()
    cookieManager.setAcceptCookie(true)
    val acceptThirdParty = acceptThirdPartyCookies ?: shouldAcceptPwaThirdPartyCookies(ctx)
    cookieManager.setAcceptThirdPartyCookies(this, acceptThirdParty)

    applyPwaWebSettings(this, ctx)

    // Long-press on a link: mirror WebViewBrowser's hit-test pattern.
    setOnLongClickListener {
        val hit = hitTestResult
        val url = linkUrlFromHitTest(hit?.type, hit?.extra)
        if (url != null) {
            onLongPressLink(url)
            return@setOnLongClickListener true
        }
        false
    }
    enableSafeBrowsing(settings)

    setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
        enqueuePwaDownload(ctx, url, userAgent, contentDisposition, mimeType)
    })

    webViewClient = createPwaWebViewClient(ctx, deps)
    webChromeClient = createPwaWebChromeClient(deps)

    // Before the first load: document-start scripts do not apply retroactively.
    (webViewClient as ShieldsWebViewClient)
        .installFarbling(this, FarblingConfig.of(ShieldsSettings.AGGRESSIVE_DEFAULTS, emptyMap()))
    attachWebViewApis(
        webView = this,
        context = ctx,
        isPrivate = false,
        isPwa = true,
        usbPermissionStore = WebUsbPermissionStore.shared(ctx),
        hardwarePermissionStore = WebHardwarePermissionStore.shared(ctx),
        onWebUsbPrompt = onWebUsbPrompt,
        onHardwarePickerPrompt = onHardwarePickerPrompt,
        onApiConsentPrompt = onApiConsentPrompt,
        launchers = launchers,
    )
    loadUrl(initialUrl)
}

/**
 * Whether the PWA WebView accepts third-party cookies. Browser tabs gate this on the
 * global block-third-party setting; the PWA window must honour the same pref instead of
 * hardcoding acceptance.
 */
internal fun shouldAcceptPwaThirdPartyCookies(context: Context): Boolean =
    !WebPrefs.blockThirdPartyCookies(context)

// Installed sites are web apps: JavaScript is required for them to run at all,
// and Shields filtering still applies to every request they make.
@SuppressLint("SetJavaScriptEnabled")
private fun applyPwaWebSettings(webView: WebView, ctx: Context) {
    val settings = webView.settings
    settings.javaScriptEnabled = true
    settings.javaScriptCanOpenWindowsAutomatically = true
    settings.domStorageEnabled = true
    settings.databaseEnabled = true
    settings.cacheMode = WebSettings.LOAD_DEFAULT
    // Installed sites are https web apps (see WebViewSettings): no feature
    // loads file:// or content:// into the page, and file-chooser uploads
    // return content URIs via onShowFileChooser without these. With JS on,
    // file/content access would let a compromised PWA origin read local files.
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.offscreenPreRaster = true
    settings.setSupportZoom(true)
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = true
    // Installed sites always run the aggressive shields preset (see createPwaWebViewClient),
    // which resolves httpsOnly=true: refuse plaintext subresources like the browser tab does
    // instead of the permissive default.
    val pwaShields = EffectiveShields.resolve(ShieldsSettings.AGGRESSIVE_DEFAULTS)
    settings.mixedContentMode = if (pwaShields.httpsOnly) {
        WebSettings.MIXED_CONTENT_NEVER_ALLOW
    } else {
        WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    }
    settings.setGeolocationEnabled(true)
    @Suppress("DEPRECATION")
    runCatching {
        settings.setGeolocationDatabasePath(ctx.filesDir.absolutePath)
    }
    settings.setSupportMultipleWindows(true)
    settings.mediaPlaybackRequiresUserGesture = false
    settings.applySystemDarkMode()
}

private fun enqueuePwaDownload(
    ctx: Context,
    url: String,
    userAgent: String,
    contentDisposition: String?,
    mimeType: String,
) {
    if (!BrowserUtils.isWebUrl(url)) return
    val fileName = BrowserUtils.sanitizeDownloadFileName(URLUtil.guessFileName(url, contentDisposition, mimeType))
    runCatching {
        val dm = checkNotNull(ctx.getSystemService(DownloadManager::class.java)) { "DownloadManager unavailable" }
        val request = DownloadManager.Request(url.toUri()).apply {
            setMimeType(mimeType)
            addRequestHeader("User-Agent", userAgent)
            setDescription("Downloading $fileName")
            setTitle(fileName)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        }
        dm.enqueue(request)
    }.onFailure { e ->
        Log.error(TAG, "PWA download enqueue failed", e)
        val fallback = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            ExternalIntents.launch(ctx, fallback, ctx.getString(R.string.download_failed))
        }.onFailure { fallbackErr ->
            Log.error(TAG, "PWA download fallback failed", fallbackErr)
            AppMessages.show(ctx.getString(R.string.download_failed))
        }
    }
}

private fun createPwaWebViewClient(
    ctx: Context,
    deps: PwaChromeDeps,
): ShieldsWebViewClient = object : ShieldsWebViewClient(
    context = ctx,
    // Installed sites have no shields panel, so they always run the
    // aggressive preset the browser ships with.
    shieldsFor = { EffectiveShields.resolve(ShieldsSettings.AGGRESSIVE_DEFAULTS) },
) {
    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
        super.onPageStarted(view, url, favicon)
        onWebViewNavigationStarted(view, url)
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val scheme = request.url.scheme?.lowercase() ?: return false
        if (scheme == "file" || scheme == "content") return true
        if (scheme !in setOf("about", "data", "blob", "javascript") && !BrowserUtils.isWebScheme(scheme)) {
            if (!request.isForMainFrame) return true
            val handled = openExternalUri(ctx, request.url.toString()) { fallback -> view.loadUrl(fallback) }
            return handled || scheme == "intent"
        }
        // For PWA: stay inside same origin; external origins still load but that is okay.
        return super.shouldOverrideUrlLoading(view, request)
    }

    override fun onPageFinished(view: WebView, url: String?) {
        CookieManager.getInstance().flush()
        val t = view.title?.takeIf { it.isNotBlank() } ?: url ?: ""
        if (t.isNotBlank()) deps.onTitle(t)
    }
}

private fun createPwaWebChromeClient(deps: PwaChromeDeps): WebChromeClient = object : WebChromeClient() {
    override fun onReceivedTitle(view: WebView, t: String?) {
        if (!t.isNullOrBlank()) deps.onTitle(t)
    }

    override fun onShowCustomView(view: android.view.View, callback: CustomViewCallback) {
        deps.fullscreenHost.onShowCustomView(view, callback)
    }

    override fun onHideCustomView() {
        if (!deps.fullscreenHost.onHideCustomView()) super.onHideCustomView()
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String,
        callback: GeolocationPermissions.Callback,
    ) {
        handlePwaGeolocationPrompt(deps, origin, callback)
    }

    override fun onPermissionRequest(request: PermissionRequest) {
        handlePwaPermissionRequest(deps, request)
    }

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: FileChooserParams,
    ): Boolean {
        deliverFileResult(deps, null)
        deps.pendingFileCallback = filePathCallback
        runCatching {
            checkNotNull(deps.filePickerLauncher).launch(fileChooserParams.toFilePickerRequest())
        }.onFailure { e ->
            Log.error(TAG, "PWA file picker launch failed", e)
            deliverFileResult(deps, null)
        }
        return true
    }

    override fun onCreateWindow(
        view: WebView,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?,
    ): Boolean {
        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
        val mainHandler = Handler(Looper.getMainLooper())
        val popup = WebView(view.context).apply {
            settings.allowFileAccess = false
            settings.allowContentAccess = false
        }
        popup.webViewClient = object : WebViewClient() {
            private var handled = false
            private fun forwardAndDestroy(v: WebView, url: String?) {
                if (handled) return
                handled = true
                url?.takeIf { BrowserUtils.isWebUrl(it) }?.let { deps.webViewRef?.loadUrl(it) }
                v.stopLoading()
                mainHandler.post { v.destroy() }
            }
            override fun shouldInterceptRequest(v: WebView, req: WebResourceRequest): WebResourceResponse =
                ShieldsRequestFilter.emptyResponse("document")
            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                forwardAndDestroy(v, req.url.toString())
                return true
            }
            override fun onPageStarted(v: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                forwardAndDestroy(v, url)
            }
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                mainHandler.post { v.destroy() }
                return true
            }
        }
        transport.webView = popup
        resultMsg.sendToTarget()
        return true
    }
}

private fun handlePwaGeolocationPrompt(
    deps: PwaChromeDeps,
    origin: String,
    callback: GeolocationPermissions.Callback,
) {
    if (hasLocationPermission(deps.context)) {
        callback.invoke(origin, true, false)
        return
    }
    deps.pendingGeoCallback?.let { (prevOrigin, prevCb) -> prevCb.invoke(prevOrigin, false, false) }
    deps.pendingGeoCallback = origin to callback
    val launcher = deps.locationLauncher
    if (launcher == null) {
        callback.invoke(origin, false, false)
        deps.pendingGeoCallback = null
        return
    }
    try {
        launcher.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ),
        )
    } catch (e: ActivityNotFoundException) {
        Log.error(TAG, "location permission activity missing", e)
        callback.invoke(origin, false, false)
        deps.pendingGeoCallback = null
    }
}

private fun handlePwaPermissionRequest(deps: PwaChromeDeps, request: PermissionRequest) {
    val resources = request.resources
    val needsCamera = resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
    val needsMic = resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
    val toGrant = WebPermissions.grantedMediaResources(resources, needsCamera, needsMic)
    if (toGrant.isEmpty()) {
        // No per-site sheet exists for these resources (MIDI, DRM device id, ...):
        // fail closed rather than silently granting, mirroring the browser tab.
        request.deny()
        return
    }
    if (hasMediaPermissions(deps.context, needsCamera, needsMic)) {
        request.grant(toGrant)
        return
    }
    deps.pendingSysPermissionRequest?.first?.deny()
    deps.pendingSysPermissionRequest = request to toGrant
    when {
        needsCamera && needsMic -> deps.cameraMicPermissionRequest()
        needsCamera -> deps.cameraPermissionRequest()
        else -> deps.micPermissionRequest()
    }
}

private fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
    return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
}

private fun hasMediaPermissions(context: Context, needsCamera: Boolean, needsMic: Boolean): Boolean {
    val cameraOk = !needsCamera ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    val micOk = !needsMic ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    return cameraOk && micOk
}

/** Enables Safe Browsing through AndroidX WebKit when the device supports it. */
private fun enableSafeBrowsing(settings: WebSettings) {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
        runCatching { WebSettingsCompat.setSafeBrowsingEnabled(settings, true) }
            .onFailure { Log.status(TAG, "setSafeBrowsingEnabled failed", it) }
    }
}
