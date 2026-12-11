package com.vayunmathur.web.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import com.vayunmathur.library.log.Log
import java.net.URISyntaxException

private const val TAG = "ExternalIntents"

private const val URI_PERMISSION_GRANT_FLAGS =
    Intent.FLAG_GRANT_READ_URI_PERMISSION or
        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION

private fun isBlockedExternalScheme(scheme: String?): Boolean =
    scheme.equals("file", ignoreCase = true) || scheme.equals("content", ignoreCase = true)

/**
 * Handles navigations to non-web schemes (intent:, market:, tel:, mailto:, custom app links).
 *
 * intent:// URLs carry an encoded Intent payload plus an optional browser_fallback_url; they must be
 * decoded with [Intent.parseUri] rather than handed to ACTION_VIEW as raw data. When no app can
 * handle the intent we honor an http(s) browser_fallback_url, then fall back to the Play Store for
 * the target package.
 *
 * @param loadFallback loads an http(s) URL back in the WebView (used for browser_fallback_url).
 * @return true if the navigation was consumed and the WebView should not load the URL itself.
 */
fun openExternalUri(context: Context, url: String, loadFallback: (String) -> Unit): Boolean {
    if (isBlockedExternalScheme(runCatching { url.toUri().scheme }.getOrNull())) return false

    val intent = try {
        if (url.startsWith("intent:", ignoreCase = true)) {
            Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
        } else {
            Intent(Intent.ACTION_VIEW, url.toUri())
        }
    } catch (e: URISyntaxException) {
        Log.status(TAG, "malformed external URI", e)
        return false
    }

    if (isBlockedExternalScheme(intent.data?.scheme) || intent.`package` == context.packageName) {
        return false
    }

    // Harden against web content targeting arbitrary internal components or granting URI access.
    intent.addCategory(Intent.CATEGORY_BROWSABLE)
    intent.component = null
    intent.selector = null
    intent.clipData = null
    intent.flags = (intent.flags and URI_PERMISSION_GRANT_FLAGS.inv()) or Intent.FLAG_ACTIVITY_NEW_TASK

    try {
        context.startActivity(intent)
        return true
    } catch (e: ActivityNotFoundException) {
        Log.status(TAG, "no activity for external URI", e)
        return handleExternalFallback(context, intent, loadFallback)
    } catch (e: SecurityException) {
        Log.status(TAG, "external URI launch refused", e)
        return handleExternalFallback(context, intent, loadFallback)
    }
}

private fun handleExternalFallback(
    context: Context,
    intent: Intent,
    loadFallback: (String) -> Unit,
): Boolean {
    // Only http(s) fallback URLs may be loaded back into the WebView; passing javascript:,
    // file:, or content: straight to WebView.loadUrl would execute in the current page's origin.
    val fallback = intent.getStringExtra("browser_fallback_url")?.trim()
    if (!fallback.isNullOrEmpty() && BrowserUtils.isWebUrl(fallback)) {
        loadFallback(fallback)
        return true
    }
    intent.`package`?.takeIf { it.isNotBlank() }?.let { pkg ->
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, "market://details?id=${Uri.encode(pkg)}".toUri())
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (e: ActivityNotFoundException) {
            Log.status(TAG, "no store app for package $pkg", e)
            false
        } catch (e: SecurityException) {
            Log.status(TAG, "store fallback refused for $pkg", e)
            false
        }
    }
    return false
}
