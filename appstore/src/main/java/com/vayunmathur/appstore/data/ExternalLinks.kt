package com.vayunmathur.appstore.data

import java.net.URI

/**
 * Validated external deep link resolved to an Android [packageName] and optional
 * [originRepo] when the link explicitly named F-Droid or IzzyOnDroid.
 */
data class ParsedExternalLink(
    val packageName: String,
    val originRepo: AppSource? = null,
)

/**
 * Package named by a `market://` details intent, a Play/F-Droid/IzzyOnDroid/Accrescent
 * listing URL, or a system Settings app-info store link (`ACTION_SHOW_APP_INFO`, whose
 * package arrives in `EXTRA_PACKAGE_NAME` with no data URI at all).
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
    private val IZZY_HOSTS = setOf("apt.izzysoft.de")
    private val ACCRESCENT_HOSTS = setOf("accrescent.app", "www.accrescent.app")

    /**
     * Package named by a Settings `ACTION_SHOW_APP_INFO` intent (in its
     * `EXTRA_PACKAGE_NAME` extra). Returns null for anything that is not a
     * syntactically valid Android package name, so a spoofed extra cannot
     * route to an arbitrary detail entry.
     */
    fun parseShowAppInfoPackage(packageName: String?): String? =
        packageName?.trim()?.takeIf { VALID_PACKAGE_NAME.matches(it) }

    fun parseExternalPackage(data: String?): String? = parseExternalLink(data)?.packageName

    /** Parse [data] into its validated package name and optional F-Droid / IzzyOnDroid origin. */
    fun parseExternalLink(data: String?): ParsedExternalLink? {
        val uri = data?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { URI(it) }.getOrNull() }
        val scheme = uri?.scheme?.lowercase()
        val host = uri?.host?.lowercase()
        val extracted =
            if (scheme != null && host != null) {
                extractRawLink(scheme, host, uri.rawPath.orEmpty(), uri.rawQuery)
            } else {
                null
            }
        val (raw, origin) = extracted ?: return null
        val validPkg = raw.takeIf { VALID_PACKAGE_NAME.matches(it) } ?: return null
        return ParsedExternalLink(packageName = validPkg, originRepo = origin)
    }

    private fun extractRawLink(
        scheme: String,
        host: String,
        path: String,
        rawQuery: String?,
    ): Pair<String, AppSource?>? =
        when {
            scheme == "market" && host == "details" -> parseIdQuery(rawQuery)?.let { it to null }
            scheme in HTTP_SCHEMES -> extractHttpLink(host, path, rawQuery)
            else -> null
        }

    private fun extractHttpLink(
        host: String,
        path: String,
        rawQuery: String?,
    ): Pair<String, AppSource?>? =
        when {
            host == "play.google.com" && path.startsWith("/store/apps/details") ->
                parseIdQuery(rawQuery)?.let { it to null }
            host in FDROID_HOSTS ->
                parsePathSegmentAfter(path, "packages")?.let { it to AppSource.FDROID }
            host in IZZY_HOSTS && path.startsWith("/fdroid/index/apk/") ->
                parsePathSegmentAfter(path, "apk")?.let { it to AppSource.IZZY }
            host in ACCRESCENT_HOSTS ->
                parsePathSegmentAfter(path, "app")?.let { it to null }
            else -> null
        }

    private fun parseIdQuery(rawQuery: String?): String? = rawQuery?.let { ID_PARAM.find(it)?.groupValues?.get(1) }

    /**
     * F-Droid (`.../packages/<pkg>/`) and Accrescent (`/app/<pkg>`) listing URLs carry the
     * package as the path segment immediately after [marker] and may end in a trailing slash.
     */
    private fun parsePathSegmentAfter(
        path: String,
        marker: String,
    ): String? {
        val segments = path.split('/').filter { it.isNotBlank() }
        val idx = segments.indexOfLast { it == marker }
        if (idx < 0 || idx + 1 >= segments.size) return null
        return segments[idx + 1]
    }
}
