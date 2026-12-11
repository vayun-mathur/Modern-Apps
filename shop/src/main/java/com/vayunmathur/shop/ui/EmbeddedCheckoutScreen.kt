package com.vayunmathur.shop.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.shop.R
import com.vayunmathur.shop.Route
import com.vayunmathur.shop.data.EmbeddedCheckoutRequest
import com.vayunmathur.shop.domain.EcAction
import com.vayunmathur.shop.domain.EmbeddedCheckout
import com.vayunmathur.shop.domain.MerchantUrls
import com.vayunmathur.shop.platform.ShopViewModel

private const val TAG = "EmbeddedCheckout"
private const val BRIDGE = "EmbeddedCheckoutProtocolConsumer"

/**
 * Hosts the merchant's own checkout (UCP Embedded Checkout, no payment delegation). Payment is
 * entered on the merchant page; the app only answers the handshake, opens links and records
 * completion. The bridge is injected only into the merchant's origins.
 */
@Composable
fun EmbeddedCheckoutScreen(
    viewModel: ShopViewModel,
    route: Route.EmbeddedCheckout,
    onClose: () -> Unit,
) {
    // Snapshot the request: the screen keeps composing through its exit animation after the
    // ViewModel clears it, and navigation must never be triggered from composition.
    // The route names the store this checkout is for: a restored entry whose
    // in-memory (secret-bearing) request is gone, or is for another store,
    // closes instead of showing the wrong merchant's checkout.
    val request =
        remember {
            viewModel.embeddedCheckout?.takeIf {
                it.platformId == route.platformId && it.shopDomain == route.shopDomain
            }
        }
    var closed by remember { mutableStateOf(false) }
    val close = {
        if (!closed) {
            closed = true
            onClose()
        }
    }
    if (request == null) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val context = LocalContext.current
    val messenger = rememberMessenger()
    // Captured at composition: the completion callback fires outside composition.
    val orderPlacedMessage = stringResource(R.string.order_placed_with_store, request.storeName)
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    BackHandler(enabled = !closed) {
        val view = webView
        if (view != null && view.canGoBack()) view.goBack() else close()
    }
    DisposableEffect(Unit) {
        onDispose {
            webView = null
            viewModel.closeEmbeddedCheckout()
        }
    }
    AppScaffold(
        title = request.storeName,
        onClose = close,
        isRefreshing = loading && !failed,
        refreshEnabled = false,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (failed) {
                ErrorState(
                    title = stringResource(R.string.checkout_load_failed),
                    retryLabel = stringResource(R.string.open_in_browser),
                    onRetry = { openContinueUrl(context, request.browserUrl) },
                )
            } else {
                CheckoutWebView(
                    request = request,
                    onCreated = { webView = it },
                    onLoaded = { loading = false },
                    onFailed = { failed = true },
                    onAction = { view, action ->
                        when (action) {
                            is EcAction.Reply -> view.send(action.json)
                            is EcAction.OpenWindow -> {
                                openContinueUrl(context, action.url)
                                view.send(EmbeddedCheckout.windowOpenResult(action.id, ok = true))
                            }
                            is EcAction.Completed -> {
                                viewModel.embeddedCheckoutCompleted(
                                    action.orderId,
                                    action.permalinkUrl,
                                    action.totalMinor,
                                    context,
                                )
                                messenger.show(orderPlacedMessage)
                                close()
                            }
                            is EcAction.Failed -> messenger.show(action.message)
                            EcAction.Ignore -> Unit
                        }
                    },
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
@Composable
private fun CheckoutWebView(
    request: EmbeddedCheckoutRequest,
    onCreated: (WebView) -> Unit,
    onLoaded: () -> Unit,
    onFailed: () -> Unit,
    onAction: (WebView, EcAction) -> Unit,
) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                // Checkout only loads public merchant https:// URLs; never expose content:// or mixed content.
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
                    WebSettingsCompat.setSafeBrowsingEnabled(settings, true)
                }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.PAYMENT_REQUEST)) {
                    WebSettingsCompat.setPaymentRequestEnabled(settings, true)
                }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                    WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false)
                }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    WebViewCompat.addWebMessageListener(
                        this,
                        BRIDGE,
                        bridgeOrigins(request),
                    ) { view, message, _, isMainFrame, _ ->
                        val data = message.data
                        if (isMainFrame && data != null) onAction(view, EmbeddedCheckout.handle(data))
                    }
                }
                webViewClient = CheckoutClient(onLoaded, onFailed)
                onCreated(this)
                loadUrl(request.url)
            }
        },
        onRelease = { view ->
            view.stopLoading()
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                WebViewCompat.removeWebMessageListener(view, BRIDGE)
            }
            view.destroy()
        },
    )
}

/** Merchant domain (and subdomains), the handoff host, and Shopify's hosted checkout. */
private fun bridgeOrigins(request: EmbeddedCheckoutRequest): Set<String> {
    val hosts =
        buildSet {
            MerchantUrls
                .domain(request.shopDomain)
                ?.removePrefix("www.")
                ?.let(MerchantUrls::domain)
                ?.let(::add)
            MerchantUrls
                .domain(
                    request.browserUrl
                        .toUri()
                        .host
                        .orEmpty(),
                )?.removePrefix("www.")
                ?.let(MerchantUrls::domain)
                ?.let(::add)
        }
    return hosts.flatMap { listOf("https://$it", "https://*.$it") }.toSet() + "https://shop.app"
}

private fun WebView.send(json: String) {
    evaluateJavascript(
        "window.EmbeddedCheckoutProtocol&&window.EmbeddedCheckoutProtocol.postMessage($json)",
        null,
    )
}

private val BLOCKED_EXTERNAL_SCHEMES =
    setOf(
        "http",
        "javascript",
        "file",
        "content",
        "data",
        "about",
        "blob",
        "intent",
    )

private class CheckoutClient(
    private val onLoaded: () -> Unit,
    private val onFailed: () -> Unit,
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean {
        val scheme = request.url.scheme?.lowercase()
        if (scheme == "https") {
            // Only public HTTPS hosts (no localhost/private IPs/userinfo/non-443 ports) may load in WebView.
            return MerchantUrls.httpsUrl(request.url.toString()) == null
        }
        // Bank apps, wallets and mailto links leave the checkout; plain http and unsafe
        // local/script schemes are never followed or handed to external activities.
        if (scheme != null && scheme !in BLOCKED_EXTERNAL_SCHEMES) {
            try {
                val external =
                    Intent(Intent.ACTION_VIEW, request.url)
                        .addCategory(Intent.CATEGORY_BROWSABLE)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                view.context.startActivity(external)
            } catch (e: ActivityNotFoundException) {
                Log.status(TAG, "no external handler for scheme $scheme: ${e::class.simpleName}")
            } catch (e: SecurityException) {
                Log.status(TAG, "external handler denied for scheme $scheme: ${e::class.simpleName}")
            }
        }
        return true
    }

    override fun onPageFinished(
        view: WebView,
        url: String?,
    ) = onLoaded()

    override fun onReceivedSslError(
        view: WebView,
        handler: SslErrorHandler,
        error: SslError,
    ) {
        Log.status(TAG, "checkout TLS error (code=${error.primaryError}); cancelling load")
        handler.cancel()
        onFailed()
    }

    override fun onRenderProcessGone(
        view: WebView,
        detail: RenderProcessGoneDetail,
    ): Boolean {
        // Renderer died (crash/OOM): surface as a failed load and consume the event so
        // the app process is not killed with the renderer.
        Log.status(TAG, "checkout renderer process gone (didCrash=${detail.didCrash()})")
        onFailed()
        return true
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError,
    ) {
        if (request.isForMainFrame) onFailed()
    }
}
