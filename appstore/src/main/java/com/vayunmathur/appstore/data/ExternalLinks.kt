package com.vayunmathur.appstore.data

import java.net.URI

/**
 * Package named by a `market://` details intent, a Play/F-Droid/Accrescent listing URL,
 * or a system Settings app-info store link (`ACTION_SHOW_APP_INFO`, whose package
 * arrives in `EXTRA_PACKAGE_NAME` with no data URI at all).
 *
 * Pure Kotlin (no Android types) so plain JVM unit tests can cover it. Validates scheme,
 * host, and path structure before extracting the package name so an arbitrary URL carrying
 * a known host as a query or path substring is rejected.
 */
object ExternalLinks {

    private val ID_PARAM = Regex("(?:^|&)id=([^&]+)")
    private val VALID_PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    private val HTTP_SCHEMES = setOf("https", "http")
    private val FDROID_HOSTS = setOf("f-droid.org", "www.f-droid.org")
    private val ACCRESCENT_HOSTS = setOf("accrescent.app", "www.accrescent.app")

    /**
     * Package named by a Settings `ACTION_SHOW_APP_INFO` intent (in its
     * `EXTRA_PACKAGE_NAME` extra). Returns null for anything that is not a
     * syntactically valid Android package name, so a spoofed extra cannot
     * route to an arbitrary detail entry.
     */
    fun parseShowAppInfoPackage(packageName: String?): String? =
        packageName?.trim()?.takeIf { VALID_PACKAGE_NAME.matches(it) }

    fun parseExternalPackage(data: String?): String? {
        if (data.isNullOrBlank()) return null
        val uri = runCatching { URI(data.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val raw = extractRawPackage(scheme, host, uri.rawPath.orEmpty(), uri.rawQuery) ?: return null
        return raw.takeIf { VALID_PACKAGE_NAME.matches(it) }
    }

    private fun extractRawPackage(
        scheme: String,
        host: String,
        path: String,
        rawQuery: String?,
    ): String? {
        if (scheme == "market" && host == "details") return parseIdQuery(rawQuery)
        if (scheme !in HTTP_SCHEMES) return null
        return when {
            host == "play.google.com" && path.startsWith("/store/apps/details") ->
                parseIdQuery(rawQuery)
            host in FDROID_HOSTS -> parsePathSegmentAfter(path, "packages")
            host in ACCRESCENT_HOSTS -> parsePathSegmentAfter(path, "app")
            else -> null
        }
    }

    private fun parseIdQuery(rawQuery: String?): String? =
        rawQuery?.let { ID_PARAM.find(it)?.groupValues?.get(1) }

    /**
     * F-Droid (`.../packages/<pkg>/`) and Accrescent (`/app/<pkg>`) listing URLs carry the
     * package as the path segment immediately after [marker] and may end in a trailing slash.
     */
    private fun parsePathSegmentAfter(path: String, marker: String): String? {
        val segments = path.split('/').filter { it.isNotBlank() }
        val idx = segments.indexOfLast { it == marker }
        if (idx < 0 || idx + 1 >= segments.size) return null
        return segments[idx + 1]
    }
}
