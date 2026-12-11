package com.vayunmathur.globalesim.domain

import java.net.URI
import java.net.URISyntaxException

/**
 * NOWPayments sometimes returns a cleartext `http:` checkout link, which the
 * app's network security config blocks. Their checkout serves TLS, so
 * upgrade to `https:` — anything already secure passes through untouched.
 */
fun upgradeCheckoutUrl(url: String): String =
    if (url.startsWith("http://", ignoreCase = true)) {
        "https://" + url.substring("http://".length)
    } else {
        url
    }

/**
 * Normalizes and validates a hosted checkout URL before storing it or passing
 * it to `ACTION_VIEW`. Only `https://` URLs (including upgraded `http://`
 * URLs) with a non-blank host and no whitespace or control characters are
 * accepted; non-web schemes (`javascript:`, `intent:`, `file://`) return null.
 */
fun sanitizeCheckoutUrl(url: String): String? {
    val trimmed = url.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
    val upgraded = upgradeCheckoutUrl(trimmed)
    if (!upgraded.startsWith("https://", ignoreCase = true)) return null
    val host =
        try {
            URI(upgraded).host
        } catch (_: URISyntaxException) {
            null
        }
    return if (host.isNullOrBlank()) null else upgraded
}
