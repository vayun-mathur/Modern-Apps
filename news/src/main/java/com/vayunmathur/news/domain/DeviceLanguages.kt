package com.vayunmathur.news.domain

/**
 * The languages a device can show news in: every language installed
 * on the phone (Settings → Languages, in the device's region/locale
 * settings), not only the one currently selected for the UI. The
 * feed shows a story when any of its articles is in one of these
 * languages; saved/bookmarked articles are never filtered.
 *
 * Pure: the platform layer reads the OS locale list and hands the
 * BCP-47 tags here, so matching rules are unit-testable.
 */
object DeviceLanguages {
    /** Legacy Java locale codes → modern BCP-47 primary subtags. */
    private val legacyCodes =
        mapOf(
            "iw" to "he",
            "in" to "id",
            "ji" to "yi",
        )

    /** Primary language subtag of a BCP-47 / Java tag, normalised, or null. */
    fun primaryLanguage(tag: String?): String? {
        val primary =
            tag
                ?.trim()
                ?.replace('_', '-')
                ?.substringBefore('-')
                ?.lowercase()
                ?.takeIf { it.length in 2..8 && it.all { c -> c.isLetter() } }
                ?: return null
        return legacyCodes[primary] ?: primary
    }

    /** Primary subtags of [tags], in order, de-duplicated. */
    fun primaryLanguages(tags: List<String>): Set<String> =
        tags.mapNotNull { primaryLanguage(it) }.toSet()

    /** True when [language] (any tag form) is in [allowed] primaries. */
    fun allows(
        language: String?,
        allowed: Set<String>,
    ): Boolean {
        if (allowed.isEmpty()) return true
        // Unknown language is never a reason to hide a story.
        val primary = primaryLanguage(language) ?: return true
        return primary in allowed
    }
}
