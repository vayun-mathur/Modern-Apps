package com.vayunmathur.code.ui

import android.annotation.SuppressLint
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.vayunmathur.code.R
import com.vayunmathur.code.Route
import com.vayunmathur.code.domain.markdownToHtml
import com.vayunmathur.code.domain.syntax.Language
import com.vayunmathur.code.platform.EditorViewModel
import com.vayunmathur.code.platform.TabUiState
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack

/**
 * Renders the current file in a [WebView]: Markdown and HTML are shown rendered, and a JavaScript
 * file is executed with its `console.*` output captured inline. Other file types have no preview.
 *
 * Security hardening: local file/content access and network loads are disabled, navigation is
 * blocked by [PreviewWebViewClient], DOM storage is off, and JavaScript is enabled only for HTML
 * and JS previews (never for Markdown).
 */
@Composable
fun PreviewPage(
    viewModel: EditorViewModel,
    backStack: NavBackStack<Route>,
) {
    AppScaffold(title = stringResource(R.string.preview), backStack = backStack) { padding ->
        val tab = viewModel.currentTab
        PreviewContent(
            tab = tab?.let { TabUiState(name = it.name, value = it.value, language = it.language) },
            modifier = Modifier.padding(padding).fillMaxSize(),
        )
    }
}

@Composable
internal fun PreviewContent(
    tab: TabUiState?,
    modifier: Modifier = Modifier,
) {
    if (tab == null) {
        Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.preview_no_file),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    val text = tab.value.text
    val html = remember(text, tab.name) { buildPreviewHtml(text, tab.language, tab.name) }
    val needsJs = remember(tab.language, tab.name) { previewNeedsJavaScript(tab.language, tab.name) }
    if (html == null) {
        Box(modifier.padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.preview_unsupported, tab.language.label),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    } else {
        PreviewWebView(
            html = html,
            javaScriptEnabled = needsJs,
            modifier = modifier,
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PreviewWebView(
    html: String,
    javaScriptEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                webViewClient = PreviewWebViewClient
                settings.javaScriptEnabled = javaScriptEnabled
                settings.domStorageEnabled = false
                // Preview renders inline HTML via loadDataWithBaseURL, never content://, file://, or network.
                settings.allowContentAccess = false
                settings.allowFileAccess = false
                settings.blockNetworkLoads = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                    WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, true)
                }
            }
        },
        update = { web ->
            val key = javaScriptEnabled to html
            if (web.tag != key) {
                web.tag = key
                web.settings.javaScriptEnabled = javaScriptEnabled
                web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() },
    )
}

/** Blocks all link/script navigations and handles renderer termination without crashing the app. */
private object PreviewWebViewClient : WebViewClient() {
    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
    ): Boolean = true

    override fun onRenderProcessGone(
        view: WebView?,
        detail: RenderProcessGoneDetail?,
    ): Boolean {
        Log.error("PreviewPage", "WebView render process exited (didCrash=${detail?.didCrash()})")
        view?.destroy()
        return true
    }
}

/** True only for HTML and JS previews; Markdown renders as static HTML without JavaScript. */
internal fun previewNeedsJavaScript(
    language: Language,
    name: String,
): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when {
        ext == "md" || ext == "markdown" || language == Language.MARKDOWN -> false
        ext == "html" || ext == "htm" -> true
        ext == "js" || ext == "mjs" || language == Language.JAVASCRIPT -> true
        else -> false
    }
}

/** Builds the HTML document to render for [text], or null if the file type has no preview. */
private fun buildPreviewHtml(
    text: String,
    language: Language,
    name: String,
): String? {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when {
        ext == "md" || ext == "markdown" || language == Language.MARKDOWN -> styledDocument(markdownToHtml(text))
        ext == "html" || ext == "htm" -> text
        ext == "js" || ext == "mjs" || language == Language.JAVASCRIPT -> jsRunnerHtml(text)
        else -> null
    }
}

private fun styledDocument(body: String): String =
    """
    <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
    <style>
      body { font-family: sans-serif; padding: 12px; line-height: 1.5; }
      pre { background: rgba(128,128,128,0.15); padding: 8px; overflow: auto; border-radius: 4px; }
      code { font-family: monospace; }
      blockquote { border-left: 3px solid rgba(128,128,128,0.5); margin: 0; padding-left: 12px; color: gray; }
    </style></head><body>$body</body></html>
    """.trimIndent()

private val SCRIPT_CLOSE_TAG = Regex("</(script)", RegexOption.IGNORE_CASE)

internal fun jsRunnerHtml(code: String): String {
    val safeCode = SCRIPT_CLOSE_TAG.replace(code) { "<\\/${it.groupValues[1]}" }
    return """
        <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
        <style>body{font-family:monospace;padding:12px;white-space:pre-wrap;}</style></head>
        <body><pre id="__out"></pre><script>
          (function(){
            var o = document.getElementById('__out');
            function w(){ o.textContent += [].slice.call(arguments).map(String).join(' ') + '\n'; }
            console.log = w; console.info = w; console.warn = w; console.error = w;
            try { $safeCode } catch (e) { w('Error: ' + e); }
          })();
        </script></body></html>
        """.trimIndent()
}
