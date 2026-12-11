package com.vayunmathur.uniflix.ui

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import androidx.annotation.Keep
import com.vayunmathur.uniflix.data.isNonPublicIpLiteral
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure page/bridge helpers for [ArkoseChallengeDialog]: the official-page
 * HTML builder, JS string escaping, navigation confinement and the
 * JavascriptInterface the Arkose page reports through.
 */
/** Chars the server-supplied site key / API domain may contain in the HTML. */
private fun isSafeArkoseValue(value: String): Boolean =
    value.isNotEmpty() && value.all {
        it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it in "./:-"
    }

/** Validates that [apiDomain] is a safe public HTTPS origin/base URL. */
private fun isSafeArkoseApiDomain(apiDomain: String): Boolean {
    if (!isSafeArkoseValue(apiDomain)) return false
    val uri = runCatching { URI(apiDomain) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
    if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
        host.endsWith(".internal") || host.endsWith(".home.arpa")
    ) {
        return false
    }
    return !isNonPublicIpLiteral(host)
}

/**
 * [value] as a double-quoted JavaScript string literal. Backslash, the quote
 * and control chars are escaped, `<` becomes `&lt;`-safe `\u003C` so a value
 * can never close the enclosing script element, and the JS line terminators
 * U+2028/U+2029 are escaped too. Used for the server-supplied blob/language,
 * which legitimately contain chars (`+/=`, quotes) the URL whitelist refuses.
 */
internal fun jsStringLiteral(value: String): String = buildString {
    append('"')
    for (ch in value) {
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '<' -> append("\\u003C")
            '\u2028' -> append("\\u2028")
            '\u2029' -> append("\\u2029")
            else -> if (ch.code < 0x20) {
                append(String.format("\\u%04x", ch.code))
            } else {
                append(ch)
            }
        }
    }
    append('"')
}

/**
 * The challenge page HTML, mirroring the official Max app's bundled
 * `arkose.html`: a `#CAPTCHA` div (no button), `setupEnforcement` as the
 * `data-callback`, and a `setConfig` whose `onReady` runs the enforcement.
 * Returns null when [siteKey]/[apiDomain] contain chars outside
 * `[A-Za-z0-9./:-]` — both go into a URL, so anything else is refused rather
 * than escaped; [blob]/[language] go through [jsStringLiteral] instead.
 */
internal fun buildArkoseChallengeHtml(
    siteKey: String,
    apiDomain: String,
    blob: String = "",
    language: String = "en-US",
): String? {
    if (!isSafeArkoseValue(siteKey) || !isSafeArkoseApiDomain(apiDomain)) return null
    val blobLiteral = jsStringLiteral(blob)
    val scriptBase = apiDomain.trimEnd('/')
    val languageLiteral = jsStringLiteral(language.ifBlank { "en-US" })
    return """
        <!DOCTYPE html>
        <html><head><meta name="viewport" content="width=device-width, initial-scale=1"></head>
        <body>
        <div id="CAPTCHA"></div>
        <script>
        window.onerror = function(message){ ArkoseBridge.onPageError(String(message)); };
        function setupEnforcement(myEnforcement){
          try {
            myEnforcement.setConfig({
              data: {blob: $blobLiteral},
              selector: '#CAPTCHA',
              styleTheme: 'dark',
              accessibilitySettings: {lockFocusToModal: true},
              language: $languageLiteral,
              onReady: function(){ myEnforcement.run(); ArkoseBridge.onReady(); },
              onCompleted: function(r){ ArkoseBridge.onToken(r.token); },
              onError: function(r){ ArkoseBridge.onError(r && r.error && r.error.error ? String(r.error.error) : JSON.stringify(r)); },
              onFailed: function(r){ if (r && r.token) { ArkoseBridge.onToken(r.token); } else { ArkoseBridge.onError('Arkose challenge failed'); } },
              onHide: function(){ ArkoseBridge.onHide(); },
              onSuppress: function(){ ArkoseBridge.onReady(); }
            });
          } catch(e){ ArkoseBridge.onError(String(e)); }
        }
        </script>
        <script src="$scriptBase/$siteKey/api.js" data-callback="setupEnforcement" async defer onerror="ArkoseBridge.onError('Arkose failed to load')"></script>
        </body></html>
    """.trimIndent()
}

/** Standard Chrome mobile UA (no WebView token) the Arkose page expects. */
internal const val ARKOSE_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 16; Pixel 9 Pro XL) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.6778.39 Mobile Safari/537.36"

 /** How long a (re)load may go without ready/terminal before the watchdog errors. */
internal const val ARKOSE_WATCHDOG_MS = 30_000L

/**
 * Navigation confinement for the challenge WebView: only the Arkose host
 * (the [apiDomain] authority) and local schemes may navigate the view; the
 * initial loadData document sits on that authority, so it is allowed.
 */
internal fun isArkoseNavigationAllowed(url: String?, apiDomain: String): Boolean {
    if (url.isNullOrBlank()) return true
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase()
    if (scheme in setOf("data", "about", "blob", "javascript")) return true
    if (scheme != "https") return false
    val allowedAuthority = runCatching { URI(apiDomain) }.getOrNull()?.authority ?: return false
    return uri.authority?.equals(allowedAuthority, ignoreCase = true) == true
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

/**
 * JS bridge the Arkose page reports through; callbacks hop to the main
 * thread. [onError] is terminal-only (Arkose onError/onFailed, api.js load
 * failure); console/window errors go to [onPageError] and never tear the
 * challenge down. @Keep is belt-and-braces over AGP's JavascriptInterface
 * keep rule.
 */
@Keep
internal class ArkoseBridge(
    private val onToken: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onReady: () -> Unit = {},
    private val onHide: () -> Unit = {},
    private val onPageError: (String) -> Unit = {},
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val disposed = AtomicBoolean(false)

    /** Cancels pending main-thread callbacks and ignores subsequent JS calls after WebView disposal. */
    fun dispose() {
        disposed.set(true)
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun postIfActive(action: () -> Unit) {
        if (disposed.get()) return
        mainHandler.post {
            if (!disposed.get()) action()
        }
    }

    @JavascriptInterface
    fun onToken(token: String) {
        postIfActive { onToken(token) }
    }

    @JavascriptInterface
    fun onError(error: String) {
        postIfActive { onError(error) }
    }

    @JavascriptInterface
    fun onReady() {
        postIfActive { onReady() }
    }

    @JavascriptInterface
    fun onHide() {
        postIfActive { onHide() }
    }

    /** Non-terminal page/console error: never sets the dialog error state. */
    @JavascriptInterface
    fun onPageError(message: String) {
        postIfActive { onPageError(message) }
    }
}

