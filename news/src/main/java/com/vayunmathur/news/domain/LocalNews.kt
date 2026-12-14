package com.vayunmathur.news.domain

/**
 * The user's Local news location: a manually picked preference (never
 * device location / GPS), stored as the same comma-separated region
 * string the catalog carries in [NewsSource.region] — most-specific
 * first, country last (e.g. "Los Angeles, California, United States").
 * The user may also type a free place name ("California", "Manchester",
 * "Toulouse"); matching is component-wise, so a state/country-constituent
 * typed alone matches its cities, and a city pick also matches statewide
 * outlets for that state.
 *
 * Local is a *filter*, not a boost: the Local category shows only
 * sources whose region matches this location (see
 * [SourceCatalog.matchesFeedFilter]). With no location set, or with no
 * matching source, Local is empty — national/world/other-local news is
 * never substituted into it.
 *
 * Server contract unchanged: `news.json` carries no region (or category)
 * field; region is resolved client-side from [SourceCatalog] by source
 * id, exactly like categories (see [SourceCatalog.regionOf]).
 */
object LocalNews {
    /** Country (last comma component) of [region], or null when blank. */
    fun countryOf(region: String?): String? =
        region
            ?.split(",")
            ?.map { it.trim() }
            ?.lastOrNull()
            ?.takeIf { it.isNotEmpty() }

    /**
     * Whether a source from [sourceRegion] is "from" [location].
     * Null/blank on either side never matches (an unset location matches
     * nothing, and a region-less source is never local).
     *
     * Rule: when both sides carry a comma hierarchy, their trailing
     * country components must agree first — so "Georgia" the country
     * never matches "Georgia, United States", and a Florida in one
     * country never matches Florida in another. Then, with the country
     * dropped (country alone is not local enough), the source's
     * most-specific component must be among the chosen components —
     * so a city pick matches that city's outlets and the statewide
     * outlet, but not other cities of the same state — or, when the
     * chosen side names a single broad component (a state typed
     * alone), the source must lie inside it. Components compare as
     * whole token sets, never by subset: "Virginia" must not match
     * "West Virginia", and "York" must not match "New York".
     */

    fun matches(
        sourceRegion: String?,
        location: String?,
    ): Boolean {
        if (sourceRegion.isNullOrBlank() || location.isNullOrBlank()) return false
        return matchesParsed(parse(sourceRegion), parse(location))
    }

    /** Pre-parsed location components for fast repeated matching against many sources. */
    internal class ParsedLocation(
        val country: Set<String>?,
        val specific: List<Set<String>>,
    ) {
        val isEmpty: Boolean get() = specific.isEmpty()
    }

    /** Parses [value] once into normalised country + specific token-set components. */
    internal fun parse(value: String?): ParsedLocation {
        if (value.isNullOrBlank()) return EMPTY_PARSED
        val rawParts = value.split(',')
        val normalised = ArrayList<String>(rawParts.size)
        for (part in rawParts) {
            val clean = normalise(part)
            if (clean.isNotEmpty()) normalised.add(clean)
        }
        if (normalised.isEmpty()) return EMPTY_PARSED
        val country =
            if (normalised.size > 1) splitTokens(normalised.last()) else null
        val specificCount = if (normalised.size > 1) normalised.size - 1 else normalised.size
        val specific = ArrayList<Set<String>>(specificCount)
        for (i in 0 until specificCount) {
            specific.add(splitTokens(normalised[i]))
        }
        return ParsedLocation(country = country, specific = specific)
    }

    /** Fast match over pre-parsed [source] and [chosen] locations. */
    internal fun matchesParsed(
        source: ParsedLocation,
        chosen: ParsedLocation,
    ): Boolean {
        if (chosen.isEmpty || source.isEmpty) return false
        val chosenCountry = chosen.country
        val regionCountry = source.country
        if (chosenCountry != null && regionCountry != null && chosenCountry != regionCountry) {
            return false
        }
        // The source's most-specific component (its city, or its
        // state for a statewide outlet) must be one of the chosen
        // components: a San Francisco pick matches SF outlets and
        // California-statewide outlets, but NOT Los Angeles outlets
        // merely for sharing the "California" component (the old
        // any-shared-component rule made a city pick state-wide).
        val sourceFirst = source.specific.firstOrNull() ?: return false
        if (sourceFirst in chosen.specific) return true
        // Broader pick (a state or place typed alone): every outlet
        // inside that one component matches.
        if (chosen.specific.size == 1 && chosen.specific[0] in source.specific) return true
        return false
    }

    private val EMPTY_PARSED = ParsedLocation(country = null, specific = emptyList())

    private fun splitTokens(normalised: String): Set<String> {
        if (' ' !in normalised) return setOf(normalised)
        val tokens = HashSet<String>()
        var start = 0
        val len = normalised.length
        while (start < len) {
            val end = normalised.indexOf(' ', start).let { if (it < 0) len else it }
            if (end > start) tokens.add(normalised.substring(start, end))
            start = end + 1
        }
        return tokens
    }

    /**
     * Lowercases [text] and collapses any run of non-letter/non-digit characters
     * to a single space without allocating or compiling Regex objects per call.
     */
    private fun normalise(text: String): String {
        val sb = StringBuilder(text.length)
        var pendingSpace = false
        for (i in 0 until text.length) {
            val ch = text[i]
            if (ch.isLetterOrDigit()) {
                if (pendingSpace && sb.isNotEmpty()) sb.append(' ')
                pendingSpace = false
                sb.append(ch.lowercaseChar())
            } else if (sb.isNotEmpty()) {
                pendingSpace = true
            }
        }
        return sb.toString()
    }
}
