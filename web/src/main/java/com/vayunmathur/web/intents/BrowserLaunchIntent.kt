package com.vayunmathur.web.intents

import android.content.Intent
import com.vayunmathur.web.MainActivity
import com.vayunmathur.web.platform.BrowserUtils
import com.vayunmathur.web.platform.PwaActivity
import com.vayunmathur.web.platform.WebViewModel

/** Safe identifier format for window ids, matching `TabThumbnailStore` filename hygiene. */
private val SAFE_WINDOW_ID = Regex("[A-Za-z0-9_-]{1,64}")

/** Maximum display title length accepted from an external PWA launch intent. */
private const val MAX_PWA_TITLE_LENGTH = 128

/**
 * Validated launch contract for exported [MainActivity].
 *
 * Every field is sanitized before the activity consumes it so untrusted callers cannot
 * inject arbitrary preference keys via `EXTRA_WINDOW_ID` or non-http(s) URLs via
 * `ACTION_VIEW` / `ACTION_SEND`.
 */
data class MainLaunchRequest(
    val windowId: String,
    val incognito: Boolean,
    val externalUrl: String?,
)

/**
 * Validated launch contract for exported [PwaActivity].
 *
 * Only `http(s)` URLs are admitted; non-web schemes (`javascript:`, `file:`, `content:`,
 * `data:`) return null from [parsePwaIntent] so the activity fails closed.
 */
data class PwaLaunchRequest(
    val url: String,
    val title: String?,
)

/** Parses and validates an incoming [MainActivity] intent. */
fun parseMainIntent(intent: Intent?): MainLaunchRequest {
    val rawWindowId = intent?.getStringExtra(MainActivity.EXTRA_WINDOW_ID)
    val windowId =
        rawWindowId?.takeIf { SAFE_WINDOW_ID.matches(it) }
            ?: WebViewModel.DEFAULT_WINDOW_ID
    val incognito = intent?.getBooleanExtra(MainActivity.EXTRA_INCOGNITO, false) ?: false
    return MainLaunchRequest(
        windowId = windowId,
        incognito = incognito,
        externalUrl = extractMainExternalUrl(intent),
    )
}

/** Extracts a validated `http(s)` URL from an `ACTION_VIEW` or `ACTION_SEND` intent, or null. */
fun extractMainExternalUrl(intent: Intent?): String? {
    intent ?: return null
    val raw =
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return null
    return BrowserUtils.extractHttpUrl(raw)
}

/** Parses and validates an incoming [PwaActivity] intent; returns null if no valid web URL is present. */
fun parsePwaIntent(intent: Intent?): PwaLaunchRequest? {
    intent ?: return null
    val urlFromExtra = intent.getStringExtra(PwaActivity.EXTRA_URL)
    val urlFromData = intent.dataString ?: intent.getStringExtra(Intent.EXTRA_TEXT)
    val url = BrowserUtils.extractHttpUrl(urlFromExtra ?: urlFromData ?: "") ?: return null
    val cleanTitle =
        intent
            .getStringExtra(PwaActivity.EXTRA_TITLE)
            ?.filter { it >= ' ' && it != '\u007F' }
            ?.trim()
            ?.take(MAX_PWA_TITLE_LENGTH)
            ?.ifBlank { null }
    return PwaLaunchRequest(url = url, title = cleanTitle)
}
