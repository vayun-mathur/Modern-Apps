package com.vayunmathur.web.ui

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.webkit.URLUtil
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.web.R
import com.vayunmathur.web.platform.BrowserUtils
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.addDownload
import com.vayunmathur.web.platform.updateStorageFootprint

private const val TAG = "WebViewSettings"

/**
 * Forwards the system light/dark setting to page content as `prefers-color-scheme`.
 *
 * WebView reads this from the hosting activity theme's `android:isLightTheme`, which
 * `Theme.Web` flips through its `values-night` variant. Enabling algorithmic darkening is what
 * opts the WebView into honouring that flag; it additionally auto-darkens pages that ship no
 * dark stylesheet of their own, and leaves pages that do handle dark mode to style themselves.
 */
internal fun WebSettings.applySystemDarkMode() {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
        // Some WebView APKs report the feature but still throw when it is set;
        // darkening is cosmetic, so failing to enable it must not crash page setup.
        runCatching { WebSettingsCompat.setAlgorithmicDarkeningAllowed(this, true) }
    }
}

/**
 * The inputs [applyWebViewSettings] actually reads. Recomposition during
 * a load (progress, title, URL, blocked count) used to re-apply every
 * setting — a default-user-agent lookup, a cookie-manager call, a
 * geolocation-path call and a reflective Safe Browsing probe — on the
 * main thread, several times per page. Callers compare specs and only
 * re-apply when one of these values changed.
 */
internal data class WebViewSettingsSpec(
    val jsEnabled: Boolean,
    val cacheMode: Int,
    val desktopMode: Boolean,
    val blockThirdPartyCookies: Boolean,
    val httpsOnly: Boolean,
)

internal fun webViewSettingsSpec(
    viewModel: WebViewModel,
    isPrivateTab: Boolean = false,
): WebViewSettingsSpec {
    val globalShields = com.vayunmathur.web.domain.EffectiveShields.resolve(viewModel.shields)
    return WebViewSettingsSpec(
        jsEnabled = viewModel.jsEnabled,
        cacheMode = if (isPrivateTab) WebSettings.LOAD_NO_CACHE else viewModel.cacheMode.webSettingsValue,
        desktopMode = viewModel.desktopMode,
        blockThirdPartyCookies = isPrivateTab || viewModel.blockThirdPartyCookies,
        httpsOnly = isPrivateTab || globalShields.httpsOnly,
    )
}

/** Process-wide: the default UA is a system string, identical for every WebView in the process. */
@Volatile
private var cachedDefaultUserAgent: String? = null

private fun defaultUserAgent(context: android.content.Context): String =
    cachedDefaultUserAgent ?: WebSettings.getDefaultUserAgent(context).also { cachedDefaultUserAgent = it }

private fun applySafeBrowsing(settings: WebSettings) {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
        runCatching { WebSettingsCompat.setSafeBrowsingEnabled(settings, true) }
    }
}

internal fun applyWebViewSettings(
    webView: WebView,
    viewModel: WebViewModel,
    isPrivateTab: Boolean = false,
) {
    val settings = webView.settings

    settings.javaScriptEnabled = viewModel.jsEnabled
    settings.javaScriptCanOpenWindowsAutomatically = viewModel.jsEnabled

    // DOM storage = localStorage / sessionStorage, persisted in WebView data dir
    settings.domStorageEnabled = true
    settings.databaseEnabled = true

    // HTTP cache — private tabs stay off disk cache
    settings.cacheMode = if (isPrivateTab) WebSettings.LOAD_NO_CACHE else viewModel.cacheMode.webSettingsValue

    // No local-file browsing: programmatic loads are http(s)/about:blank-gated
    // (BrowserUtils.canLoadInWebView) and no web feature loads file:// or
    // content:// into the page. File-chooser uploads hand content URIs back
    // via WebChromeClient.onShowFileChooser, which does not need these.
    // With JS enabled, file/content access would let a page read local files.
    settings.allowFileAccess = false
    settings.allowContentAccess = false

    // Offscreen pre-raster speeds first paint
    settings.offscreenPreRaster = true

    settings.setSupportZoom(true)
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = true

    // Shields owns the mixed-content decision (do not hardcode NEVER_ALLOW
    // here): httpsOnly is httpsUpgrade && AGGRESSIVE, and the shipped default
    // preset is AGGRESSIVE_DEFAULTS, so the default resolves to NEVER_ALLOW.
    // Private tabs always enforce aggressive HTTPS-only.
    val globalShields = com.vayunmathur.web.domain.EffectiveShields.resolve(viewModel.shields)
    settings.mixedContentMode = if (isPrivateTab || globalShields.httpsOnly) {
        WebSettings.MIXED_CONTENT_NEVER_ALLOW
    } else {
        WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    }

    // Geolocation DB persists across loads
    settings.setGeolocationEnabled(true)
    @Suppress("DEPRECATION")
    runCatching {
        settings.setGeolocationDatabasePath(webView.context.filesDir.absolutePath)
    }.onFailure { Log.status(TAG, "setGeolocationDatabasePath failed", it) }

    settings.setSupportMultipleWindows(true)

    runCatching {
        android.webkit.CookieManager.getInstance()
            .setAcceptThirdPartyCookies(webView, !isPrivateTab && !viewModel.blockThirdPartyCookies)
    }.onFailure { Log.status(TAG, "setAcceptThirdPartyCookies failed", it) }

    settings.userAgentString = if (viewModel.desktopMode) {
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    } else {
        defaultUserAgent(webView.context)
    }

    settings.mediaPlaybackRequiresUserGesture = false

    settings.applySystemDarkMode()

    applySafeBrowsing(settings)
}

internal fun WebView.evalJsForStorageInfo(
    origin: String,
    cookieCount: Int,
    vm: WebViewModel,
    isPrivateTab: Boolean = false
) {
    evaluateJavascript(
        """(function(){
            try{
                var hasLS=false; try{hasLS=window.localStorage&&window.localStorage.length>0;}catch(e){}
                var hasIDB=!!window.indexedDB;
                var hasSW=!!navigator.serviceWorker&&!!navigator.serviceWorker.controller;
                var est=0;
                try{for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i); est+=(k?k.length:0)+(localStorage.getItem(k)?localStorage.getItem(k).length:0);} }catch(e){}
                return JSON.stringify({hasLS:hasLS,hasIDB:hasIDB,hasSW:hasSW,est:est});
            }catch(e){return JSON.stringify({hasLS:false,hasIDB:false,hasSW:false,est:0});}
        })();"""
    ) { json ->
        runCatching {
            if (json == null) return@runCatching
            var s = json.trim()
            if (s.startsWith("\"") && s.endsWith("\"")) {
                s = s.substring(1, s.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
            }
            val hasLS = s.contains("\"hasLS\":true")
            val hasIDB = s.contains("\"hasIDB\":true")
            val hasSW = s.contains("\"hasSW\":true")
            val est = Regex("\"est\":(\\d+)").find(s)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            vm.updateStorageFootprint(origin, cookieCount, hasLS, hasIDB, hasSW, est, isPrivateTab)
        }.onFailure { Log.status(TAG, "evalJsForStorageInfo parse failed", it) }
    }
}

/** Extracts a link URL from a long-press hit, or null when it wasn't on a link. */
internal fun linkUrlFromHitTest(hitType: Int?, extra: String?): String? = when (hitType) {
    WebView.HitTestResult.SRC_ANCHOR_TYPE,
    WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> extra?.takeIf { it.isNotBlank() }
    else -> null
}

/** Metadata supplied by WebView's DownloadListener for [enqueueBrowserDownload]. */
internal data class BrowserDownloadRequest(
    val url: String,
    val userAgent: String,
    val contentDisposition: String?,
    val mimeType: String,
    val contentLength: Long,
)

/** Enqueues a validated web download via DownloadManager, falling back to an external VIEW intent with user feedback. */
internal fun enqueueBrowserDownload(
    ctx: Context,
    viewModel: WebViewModel,
    isPrivateTab: Boolean,
    download: BrowserDownloadRequest,
) {
    if (!BrowserUtils.isWebUrl(download.url)) return
    val fileName = BrowserUtils.sanitizeDownloadFileName(
        URLUtil.guessFileName(download.url, download.contentDisposition, download.mimeType),
    )
    Log.dev(WEB_VIEW_BROWSER_TAG, "Download: $fileName ${download.url}")
    viewModel.addDownload(download.url, fileName, download.mimeType, download.contentLength, isPrivateTab)
    runCatching {
        val dm = checkNotNull(ctx.getSystemService(DownloadManager::class.java)) {
            "DownloadManager unavailable"
        }
        val request = DownloadManager.Request(Uri.parse(download.url)).apply {
            setMimeType(download.mimeType)
            addRequestHeader("User-Agent", download.userAgent)
            setDescription("Downloading $fileName")
            setTitle(fileName)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        }
        dm.enqueue(request)
    }.onFailure { e ->
        Log.error(WEB_VIEW_BROWSER_TAG, "Download enqueue failed", e)
        val fallback = Intent(Intent.ACTION_VIEW, Uri.parse(download.url)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            ExternalIntents.launch(ctx, fallback, ctx.getString(R.string.download_failed))
        }.onFailure { fallbackErr ->
            Log.error(WEB_VIEW_BROWSER_TAG, "Download fallback failed", fallbackErr)
            AppMessages.show(ctx.getString(R.string.download_failed))
        }
    }
}
