package com.vayunmathur.library.ui

import android.annotation.SuppressLint
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.vayunmathur.library.log.Log
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "StripeCheckoutSheet"
private val SHEET_MAX_WIDTH = 560.dp
private val WEBVIEW_HEIGHT = 480.dp

/**
 * Shared bottom-sheet checkout hosting Stripe's official `https://js.stripe.com/v3/`
 * Card Element inside a locked-down [WebView].
 *
 * Raw card bytes never enter app memory or app network code (PCI SAQ A), and
 * 3DS2 / SCA bank challenges render natively inside Stripe.js's modal iframe.
 * Delivers exactly one [StripeCheckoutResult] to [onResult] per [request].
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun StripeCheckoutSheet(
    request: StripeCheckoutRequest,
    onResult: (StripeCheckoutResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestOnResult by rememberUpdatedState(onResult)
    val delivered = remember(request) { AtomicBoolean(false) }
    var submitting by remember(request) { mutableStateOf(false) }
    val deliverResult: (StripeCheckoutResult) -> Unit =
        remember(request) {
            { result ->
                if (delivered.compareAndSet(false, true)) {
                    latestOnResult(result)
                }
            }
        }

    val loadFailedLabel = stringResource(R.string.stripe_checkout_load_failed)
    val paymentFailedLabel = stringResource(R.string.stripe_checkout_payment_failed)

    if (!StripeCheckoutDocument.isValidRequest(request.clientSecret, request.publishableKey)) {
        LaunchedEffect(request) {
            deliverResult(StripeCheckoutResult.Failed(paymentFailedLabel))
        }
        return
    }

    val colorScheme = MaterialTheme.colorScheme
    val isDark = isSystemInDarkTheme()
    val theme =
        StripeCheckoutTheme(
            surfaceHex = colorScheme.surfaceContainerLow.toCssHex(),
            surfaceVariantHex = colorScheme.surfaceContainerHighest.toCssHex(),
            onSurfaceHex = colorScheme.onSurface.toCssHex(),
            onSurfaceVariantHex = colorScheme.onSurfaceVariant.toCssHex(),
            primaryHex = colorScheme.primary.toCssHex(),
            onPrimaryHex = colorScheme.onPrimary.toCssHex(),
            outlineHex = colorScheme.outline.toCssHex(),
            errorHex = colorScheme.error.toCssHex(),
            isDark = isDark,
        )
    val labels =
        StripeCheckoutLabels(
            cardDetailsLabel = stringResource(R.string.stripe_checkout_card_details),
            payButtonLabel = stringResource(R.string.stripe_checkout_pay),
            processingLabel = stringResource(R.string.stripe_checkout_processing),
            loadingLabel = stringResource(R.string.stripe_checkout_loading),
            loadFailedLabel = loadFailedLabel,
            paymentFailedLabel = paymentFailedLabel,
        )
    val document =
        remember(request, theme, labels) {
            StripeCheckoutDocument.build(request, theme, labels)
        }
    val sheetBackgroundArgb = colorScheme.surfaceContainerLow.toArgb()

    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Expanded,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            confirmValueChange = { target -> target != SheetValue.Hidden || !submitting },
        )

    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val webClient =
        remember(request) {
            StripeCheckoutWebViewClient(
                loadFailedLabel = loadFailedLabel,
                onFailure = { message ->
                    mainHandler.post { deliverResult(StripeCheckoutResult.Failed(message)) }
                },
            )
        }

    ModalBottomSheet(
        onDismissRequest = {
            if (!submitting) {
                deliverResult(StripeCheckoutResult.Canceled)
            }
        },
        modifier = modifier,
        sheetState = sheetState,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.widthIn(max = SHEET_MAX_WIDTH).fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = request.merchantDisplayName,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    IconButton(
                        onClick = {
                            if (!submitting) {
                                deliverResult(StripeCheckoutResult.Canceled)
                            }
                        },
                        enabled = !submitting,
                    ) {
                        IconClose()
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(WEBVIEW_HEIGHT),
                    factory = { context ->
                        WebView(context).apply {
                            layoutParams =
                                ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                            setBackgroundColor(sheetBackgroundArgb)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.setSupportMultipleWindows(false)
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.builtInZoomControls = false
                            settings.displayZoomControls = false
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            setOnTouchListener(CheckoutWebViewTouchListener)
                            webViewClient = webClient
                            addJavascriptInterface(
                                StripeCheckoutJsBridge(
                                    mainHandler = mainHandler,
                                    fallbackError = paymentFailedLabel,
                                    onOutcome = deliverResult,
                                    onSubmittingChanged = { busy -> submitting = busy },
                                ),
                                StripeCheckoutDocument.BRIDGE_NAME,
                            )
                        }
                    },
                    update = { webView ->
                        webView.setBackgroundColor(sheetBackgroundArgb)
                        if (webView.tag != document) {
                            webView.tag = document
                            webView.loadDataWithBaseURL(
                                StripeCheckoutDocument.BASE_URL,
                                document,
                                "text/html",
                                "UTF-8",
                                null,
                            )
                        }
                    },
                    onRelease = { webView ->
                        webView.removeJavascriptInterface(StripeCheckoutDocument.BRIDGE_NAME)
                        webView.stopLoading()
                        webView.clearHistory()
                        webView.clearFormData()
                        webView.clearCache(true)
                        webView.destroy()
                    },
                )
            }
        }
    }
}

private fun Color.toCssHex(): String = String.format(Locale.ROOT, "#%06X", 0xFFFFFF and toArgb())

@Keep
private class StripeCheckoutJsBridge(
    private val mainHandler: Handler,
    private val fallbackError: String,
    private val onOutcome: (StripeCheckoutResult) -> Unit,
    private val onSubmittingChanged: (Boolean) -> Unit,
) {
    @JavascriptInterface
    fun onResult(
        status: String?,
        errorMessage: String?,
    ) {
        val result = StripeCheckoutDocument.parseBridgeOutcome(status, errorMessage, fallbackError)
        mainHandler.post { onOutcome(result) }
    }

    @JavascriptInterface
    fun onSubmitting(busy: Boolean) {
        mainHandler.post { onSubmittingChanged(busy) }
    }
}

private class StripeCheckoutWebViewClient(
    private val loadFailedLabel: String,
    private val onFailure: (String) -> Unit,
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
    ): Boolean {
        val req = request ?: return true
        if (!req.isForMainFrame) return false
        return !StripeCheckoutDocument.isAllowedMainFrameNavigation(req.url?.toString())
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse? {
        val host = request?.url?.host ?: return null
        if (host.equals(StripeCheckoutDocument.SYNTHETIC_HOST, ignoreCase = true)) {
            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }
        return null
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?,
    ) {
        val host = request?.url?.host
        if (request?.isForMainFrame == true || host.equals(StripeCheckoutDocument.STRIPE_JS_HOST, ignoreCase = true)) {
            Log.error(TAG, "Stripe checkout load error: code=${error?.errorCode}")
            onFailure(loadFailedLabel)
        }
    }

    override fun onReceivedSslError(
        view: WebView?,
        handler: SslErrorHandler?,
        error: SslError?,
    ) {
        Log.error(TAG, "Stripe checkout SSL error: primary=${error?.primaryError}")
        handler?.cancel()
        onFailure(loadFailedLabel)
    }
}

private object CheckoutWebViewTouchListener : View.OnTouchListener {
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(
        v: View,
        event: MotionEvent,
    ): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                v.parent?.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.parent?.requestDisallowInterceptTouchEvent(false)
        }
        return false
    }
}
