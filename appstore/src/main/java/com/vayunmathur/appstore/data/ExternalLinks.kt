package com.vayunmathur.appstore.data

/**
 * Package named by a `market://` details intent or a Play/F-Droid/Accrescent listing URL.
 *
 * Pure Kotlin (no Android types) so plain JVM unit tests can cover it.
 */
object ExternalLinks {

    private val ID_PARAM = Regex("[?&]id=([^&#]+)")
    private val VALID_PACKAGE_NAME = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    fun parseExternalPackage(data: String?): String? {
        if (data == null) return null
        val raw = when {
            data.startsWith("market://") -> ID_PARAM.find(data)?.groupValues?.get(1)
            data.contains("play.google.com") -> ID_PARAM.find(data)?.groupValues?.get(1)
            data.contains("f-droid.org") -> parseFDroidPackage(data)
            data.contains("accrescent.app") -> parseAccrescentPackage(data)
            else -> null
        } ?: return null
        return raw.takeIf { VALID_PACKAGE_NAME.matches(it) }
    }

    /**
     * F-Droid listing URLs carry the package as the path segment after `packages`
     * and end in a trailing slash (`.../packages/<pkg>/`), so taking the text
     * after the last `/` yields an empty string and the launch falls through
     * to the home page instead of the app's detail page.
     */
    private fun parseFDroidPackage(data: String): String? {
        val path = data.substringBefore('?').substringBefore('#')
        if (!path.contains("/packages/")) return null
        val segments = path.split('/').filter { it.isNotBlank() }
        val packagesIdx = segments.indexOfLast { it == "packages" }
        if (packagesIdx < 0 || packagesIdx + 1 >= segments.size) return null
        return segments[packagesIdx + 1]
    }

    /**
     * Accrescent listing URLs carry the package as the path segment after `app`
     * (`https://accrescent.app/app/<pkg>`), with the same trailing-slash caveat
     * as F-Droid URLs.
     */
    private fun parseAccrescentPackage(data: String): String? {
        val path = data.substringBefore('?').substringBefore('#')
        if (!path.contains("/app/")) return null
        val segments = path.split('/').filter { it.isNotBlank() }
        val appIdx = segments.indexOfLast { it == "app" }
        if (appIdx < 0 || appIdx + 1 >= segments.size) return null
        return segments[appIdx + 1]
    }
}
