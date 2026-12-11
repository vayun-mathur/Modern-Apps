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
     * dropped (country alone is not local enough), a match is any
     * remaining component of one side that exactly equals a component
     * of the other side. Components compare as whole token sets, never
     * by subset: "Virginia" must not match "West Virginia", and "York"
     * must not match "New York". Exact equality still makes
     * "California" match both "California, United States" and
     * "Los Angeles, California, United States", and a city pick match
     * the statewide "California, United States" outlet.
     */
    fun matches(
        sourceRegion: String?,
        location: String?,
    ): Boolean {
        val chosenCountry = hierarchicalCountry(location)
        val regionCountry = hierarchicalCountry(sourceRegion)
        if (chosenCountry != null && regionCountry != null && chosenCountry != regionCountry) {
            return false
        }
        val chosen = specificComponents(location)
        val region = specificComponents(sourceRegion)
        if (chosen.isEmpty() || region.isEmpty()) return false
        return chosen.any { c -> region.any { r -> c == r } }
    }

    /** Normalised country component, only when [value] is a comma hierarchy. */
    private fun hierarchicalCountry(value: String?): Set<String>? {
        if (value.isNullOrBlank()) return null
        val parts = value.split(",").map { normalise(it) }.filter { it.isNotEmpty() }
        return if (parts.size > 1) parts.last().split(" ").toSet() else null
    }

    /** Normalised token-set components, country component dropped when hierarchical. */
    private fun specificComponents(value: String?): List<Set<String>> {
        if (value.isNullOrBlank()) return emptyList()
        val parts =
            value
                .split(",")
                .map { part -> normalise(part) }
                .filter { it.isNotEmpty() }
        val specific = if (parts.size > 1) parts.dropLast(1) else parts
        return specific.map { it.split(" ").toSet() }
    }

    private fun normalise(text: String): String =
        text
            .lowercase()
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
}
