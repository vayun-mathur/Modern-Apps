package com.vayunmathur.uniflix.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.uniflix.R
import java.net.URI

// DIALOG LOCAL EXCEPTION: the Arkose challenge is driven by the in-memory
// ArkoseChallengeRequest in AddonsViewModel (site key, API domain and the
// just-typed credentials for the automatic retry, plus the one-shot solved
// token coming back through the bridge). None of that may be serialised
// into a Route's arguments, so the dialog stays local to AddonDetailScreen.

/** Chars the server-supplied site key / API domain may contain in the HTML. */
private fun isSafeArkoseValue(value: String): Boolean =
    value.isNotEmpty() && value.all {
        it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it in "./:-"
    }

/**
 * The challenge page HTML, or null when [siteKey]/[apiDomain] contain chars
 * outside `[A-Za-z0-9./:-]`. Both values come from server JSON, so anything
 * else (quotes, angle brackets, whitespace) is refused rather than escaped
 * into a script context.
 */
internal fun buildArkoseChallengeHtml(siteKey: String, apiDomain: String): String? {
    if (!isSafeArkoseValue(siteKey) || !isSafeArkoseValue(apiDomain)) return null
    return """
        <!DOCTYPE html>
        <html><head><meta name="viewport" content="width=device-width, initial-scale=1"></head>
        <body>
        <button id="arkose-verify" type="button">Continue</button>
        <script>
        window.onerror = function(message){ ArkoseBridge.onError(String(message)); };
        function onArkoseLoad(enforcement){
          try {
            window.__arkoseEnforcement = enforcement;
            enforcement.setConfig({
              selector: '#arkose-verify',
              onCompleted: function(r){ ArkoseBridge.onToken(r.token); },
              onError: function(r){ ArkoseBridge.onError(JSON.stringify(r)); },
              onReady: function(){ ArkoseBridge.onReady(); }
            });
          } catch(e){ ArkoseBridge.onError(String(e)); }
        }
        </script>
        <script src="$apiDomain/$siteKey/api.js" data-callback="onArkoseLoad" async defer></script>
        </body></html>
    """.trimIndent()
}

/** `scheme://authority/` for [apiDomain], used as the WebView base URL. */
internal fun arkoseBaseUrl(apiDomain: String): String {
    val uri = runCatching { URI(apiDomain) }.getOrNull()
    val scheme = uri?.scheme
    val authority = uri?.authority
    return if (scheme != null && authority != null) {
        "$scheme://$authority/"
    } else {
        apiDomain.trimEnd('/') + "/"
    }
}

/** JS bridge the Arkose page reports through; callbacks hop to the main thread. */
private class ArkoseBridge(
    private val onToken: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onReady: () -> Unit = {},
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onToken(token: String) {
        mainHandler.post { onToken(token) }
    }

    @JavascriptInterface
    fun onError(error: String) {
        mainHandler.post { onError(error) }
    }

    @JavascriptInterface
    fun onReady() {
        mainHandler.post { onReady() }
    }
}

/**
 * Phone Arkose challenge: hosts the provider's Arkose page in a WebView and
 * hands the solved one-shot token back through [onToken]. [onDismiss] is the
 * user cancel; [onError] reports bridge/page errors already shown in-dialog.
 * When no WebView can be created (or the server values are unsafe) the error
 * text is shown with a dismiss affordance instead of crashing.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ArkoseChallengeDialog(
    siteKey: String,
    apiDomain: String,
    onToken: (String) -> Unit,
    onDismiss: () -> Unit,
    onError: (String) -> Unit = {},
) {
    var errorText by remember(siteKey, apiDomain) { mutableStateOf<String?>(null) }
    var ready by remember(siteKey, apiDomain) { mutableStateOf(false) }
    val unavailable = stringResource(R.string.arkose_security_check_unavailable)
    val html = remember(siteKey, apiDomain) { buildArkoseChallengeHtml(siteKey, apiDomain) }

    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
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
                val shownError = errorText ?: if (html == null) unavailable else null
                if (shownError != null) {
                    Text(
                        shownError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (html != null) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(420.dp),
                        factory = { context ->
                            runCatching {
                                WebView(context).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    CookieManager.getInstance()
                                        .setAcceptThirdPartyCookies(this, true)
                                    val bridge = ArkoseBridge(
                                        onToken = onToken,
                                        onError = { bridgeError ->
                                            errorText = bridgeError
                                            onError(bridgeError)
                                        },
                                        onReady = { ready = true },
                                    )
                                    addJavascriptInterface(bridge, "ArkoseBridge")
                                    // Surface page/console failures as text
                                    // instead of a silent white screen.
                                    webChromeClient = object : WebChromeClient() {
                                        private var consoleErrorForwarded = false

                                        override fun onConsoleMessage(
                                            consoleMessage: ConsoleMessage?,
                                        ): Boolean {
                                            if (!consoleErrorForwarded &&
                                                consoleMessage?.messageLevel() ==
                                                ConsoleMessage.MessageLevel.ERROR
                                            ) {
                                                consoleErrorForwarded = true
                                                bridge.onError(
                                                    consoleMessage.message().orEmpty(),
                                                )
                                            }
                                            return true
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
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
                TextButton(onClick = onDismiss) {
                    Text(stringResource(UiR.string.cancel))
                }
            }
        }
    }
}
