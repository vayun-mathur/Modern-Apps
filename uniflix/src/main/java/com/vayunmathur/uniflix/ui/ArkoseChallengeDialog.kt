package com.vayunmathur.uniflix.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.uniflix.R
import kotlinx.coroutines.delay

// DIALOG LOCAL EXCEPTION: the Arkose challenge is driven by the in-memory
// ArkoseChallengeRequest in AddonsViewModel (site key, API domain and the
// just-typed credentials for the automatic retry, plus the one-shot solved
// token coming back through the bridge). None of that may be serialised
// into a Route's arguments, so the dialog stays local to AddonDetailScreen.

/**
 * Phone Arkose challenge: hosts the provider's Arkose page in a WebView and
 * hands the solved one-shot token back through [onToken]. [onDismiss] is the
 * user cancel; [onError] reports bridge/page errors already shown in-dialog.
 * When no WebView can be created (or the server values are unsafe) the error
 * text is shown with a dismiss affordance instead of crashing.
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun ArkoseChallengeDialog(
    siteKey: String,
    apiDomain: String,
    onToken: (String) -> Unit,
    onDismiss: () -> Unit,
    onError: (String) -> Unit = {},
    blob: String = "",
    language: String = "en-US",
) {
    var retryNonce by remember { mutableIntStateOf(0) }
    var completed by remember(siteKey, apiDomain, blob, language, retryNonce) {
        mutableStateOf(false)
    }
    var errorText by remember(siteKey, apiDomain, blob, language, retryNonce) {
        mutableStateOf<String?>(null)
    }
    var ready by remember(siteKey, apiDomain, blob, language, retryNonce) {
        mutableStateOf(false)
    }
    val unavailable = stringResource(R.string.arkose_security_check_unavailable)
    val timedOut = stringResource(R.string.arkose_security_check_timed_out)
    val html = remember(siteKey, apiDomain, blob, language, retryNonce) {
        buildArkoseChallengeHtml(siteKey, apiDomain, blob, language)
    }
    // Watchdog: a load that never becomes ready and never terminates (api.js
    // blocked, challenge suppressed forever) must not hang on a blank page.
    LaunchedEffect(siteKey, apiDomain, blob, language, retryNonce) {
        delay(ARKOSE_WATCHDOG_MS)
        if (!ready && !completed && errorText == null && html != null) {
            errorText = timedOut
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        val shownError = errorText ?: if (html == null) unavailable else null
        ArkoseChallengeCard(
            ready = ready,
            errorText = shownError,
            canRetry = html != null,
            onRetry = {
                errorText = null
                ready = false
                completed = false
                retryNonce++
            },
            onDismiss = onDismiss,
        ) {
            if (html != null) {
                // Keyed to the challenge inputs: AndroidView's factory runs
                // once per composition slot, so without this a second
                // challenge (new blob) would keep showing the first
                // challenge's already-consumed page. A new key disposes
                // the old WebView (onRelease destroys it) and loads fresh.
                key(siteKey, apiDomain, blob, language, retryNonce) {
                    // Held in composition state: a bridge created only
                    // inside the AndroidView factory has no owner once
                    // the factory returns and can be garbage-collected,
                    // after which page callbacks silently no-op.
                    val bridge: ArkoseBridge = remember(
                        siteKey, apiDomain, blob, language, retryNonce,
                    ) {
                        ArkoseBridge(
                            onToken = { token ->
                                completed = true
                                onToken(token)
                            },
                            onError = { bridgeError ->
                                errorText = bridgeError
                                onError(bridgeError)
                            },
                            onReady = { ready = true },
                            onHide = { if (!completed) onDismiss() },
                        )
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(420.dp),
                        onRelease = { released ->
                            bridge.dispose()
                            runCatching {
                                if (released is WebView) {
                                    released.removeJavascriptInterface("ArkoseBridge")
                                    released.stopLoading()
                                    released.loadUrl("about:blank")
                                    released.destroy()
                                }
                            }
                        },
                        factory = { context ->
                            runCatching {
                                WebView(context).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    settings.javaScriptCanOpenWindowsAutomatically = false
                                    settings.setSupportMultipleWindows(false)
                                    @Suppress("DEPRECATION")
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.userAgentString = ARKOSE_USER_AGENT
                                    CookieManager.getInstance()
                                        .setAcceptThirdPartyCookies(this, true)
                                    addJavascriptInterface(bridge, "ArkoseBridge")
                                    // Surface page/console failures as text
                                    // instead of a silent white screen.
                                    // Console messages are routine Arkose
                                    // telemetry noise: consume them, never
                                    // tear down a live challenge for one.
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onConsoleMessage(
                                            consoleMessage: ConsoleMessage?,
                                        ): Boolean {
                                            if (consoleMessage?.messageLevel() ==
                                                ConsoleMessage.MessageLevel.ERROR
                                            ) {
                                                bridge.onPageError(
                                                    consoleMessage.message().orEmpty(),
                                                )
                                            }
                                            return true
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                        ): Boolean {
                                            // Confine navigation to the Arkose
                                            // host; anything else is blocked
                                            // with the bridge still injected.
                                            val url = request?.url?.toString()
                                            return if (request?.isForMainFrame == true &&
                                                !isArkoseNavigationAllowed(url, apiDomain)
                                            ) {
                                                true
                                            } else {
                                                super.shouldOverrideUrlLoading(view, request)
                                            }
                                        }

                                        override fun onRenderProcessGone(
                                            view: WebView?,
                                            detail: RenderProcessGoneDetail?,
                                        ): Boolean {
                                            bridge.onError(unavailable)
                                            return true
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?,
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                bridge.onError(
                                                    error?.description?.toString()
                                                        .orEmpty(),
                                                )
                                            }
                                        }

                                        override fun onReceivedHttpError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            errorResponse: WebResourceResponse?,
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                bridge.onError(
                                                    "HTTP ${errorResponse?.statusCode}",
                                                )
                                            }
                                        }
                                    }
                                    loadDataWithBaseURL(
                                        arkoseBaseUrl(apiDomain),
                                        html,
                                        "text/html",
                                        "utf-8",
                                        null,
                                    )
                                }
                            }.getOrElse {
                                errorText = it.message ?: unavailable
                                android.view.View(context)
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Stateless card shell for [ArkoseChallengeDialog] so screenshot tests can render every copy state without a WebView. */
@Composable
internal fun ArkoseChallengeCard(
    ready: Boolean,
    errorText: String?,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit = {},
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.arkose_security_check_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                stringResource(
                    if (ready) {
                        R.string.arkose_security_check_ready
                    } else {
                        R.string.arkose_security_check_body
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (errorText != null) {
                Text(
                    errorText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                if (canRetry) {
                    Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                }
            } else {
                content()
            }
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}
