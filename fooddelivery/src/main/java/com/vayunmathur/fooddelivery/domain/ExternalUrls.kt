package com.vayunmathur.fooddelivery.domain

import java.net.URI
import java.util.Locale

/** Public HTTPS URL validation for external checkout and live-tracking handoffs. */
object ExternalUrls {
    private const val HTTPS_PORT = 443
    private const val MAX_LABEL_LENGTH = 63

    /** Returns an ASCII public `https://` URL, or null when [value] is malformed or non-public. */
    fun httpsUrl(value: String): String? {
        val trimmed = value.trim()
        val uri = trimmed.takeIf { it.isNotEmpty() }?.let { runCatching { URI(it) }.getOrNull() } ?: return null
        val host = uri.host?.lowercase(Locale.US) ?: return null
        val valid =
            uri.scheme.equals("https", ignoreCase = true) &&
                uri.userInfo == null &&
                (uri.port == -1 || uri.port == HTTPS_PORT) &&
                publicHostname(host)
        return if (valid) uri.toASCIIString() else null
    }

    private fun validLabel(label: String): Boolean {
        if (label.isEmpty() || label.length > MAX_LABEL_LENGTH) return false
        if (!label.first().isLetterOrDigit() || !label.last().isLetterOrDigit()) return false
        return label.all { it in 'a'..'z' || it.isDigit() || it == '-' }
    }

    private fun publicHostname(host: String): Boolean {
        val numericOnly = host.all { it.isDigit() || it == '.' }
        if (!host.contains('.') || host.contains(':') || numericOnly) return false
        if (host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) return false
        return host.split('.').all(::validLabel)
    }
}
