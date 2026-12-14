package com.vayunmathur.news.domain

import org.brotli.dec.BrotliInputStream
import java.io.InputStream

/** How a source's feed document is shaped. */
enum class FeedKind { SITEMAP, RSS }

/**
 * One built-in publisher. [badge] records a caveat when the
 * feed works but article fetching carries a caveat verified at catalog
 * time (see news/AGENTS.md for the per-source verification evidence).
 * Sources whose article bodies are absent from the raw HTML (JS-only
 * shells, bot walls, hard paywalls) are not in this catalog at all.
 */
data class NewsSource(
    val id: String,
    val name: String,
    val feedUrl: String,
    val kind: FeedKind,
    val badge: String? = null,
    /** BCP-47 language of this source's feed (e.g. "en", "de"); default for its articles. */
    val language: String = "en",
    /**
     * Category tags for feed filtering; the first entry is the primary
     * category. See [NewsCategory] for the taxonomy and assignment rule.
     * Articles inherit these from their source (no server field).
     */
    val categories: List<NewsCategory>,
    /**
     * Human-readable circulation area for [NewsCategory.LOCAL] sources,
     * most-specific first, comma-separated, country last (e.g.
     * "Los Angeles, California, United States", "Manchester, England,
     * United Kingdom", "Texas, United States" for a statewide outlet).
     * Null for non-local sources and for local sources whose area is not
     * known. Derived client-side from catalog provenance only — the
     * server feed carries no region field, exactly as categories are
     * resolved client-side by source id.
     */
    val region: String? = null,
) {
    /** Primary category (first tag); every source has at least one. */
    val primaryCategory: NewsCategory get() = categories.first()
}

/**
 * Built-in catalog; every URL here was fetched and parsed during development.
 *
 * The catalog data is a bundled asset, not code: the readable source of
 * truth is `news/catalog/source_catalog.tsv` (packed TSV, field codes in
 * its header), and `news/scripts/generate_source_catalog.py` compresses
 * its canonical form to `/source_catalog.tsv.br` on the classpath, which
 * this object decompresses and parses once, lazily, at first use. Edit
 * the TSV and regenerate; do not add entries as code.
 *
 * Load failure degrades to an empty catalog instead of throwing: a
 * missing or corrupt asset makes [byId] find nothing, every source
 * match "All" only, and a refresh crawl no on-device sources, while the
 * server feed and the cached articles keep working. A malformed row
 * drops only that row, mirroring how a failing source never fails a
 * refresh. The bundled-asset test pins the full expected contents, so a
 * broken asset fails in tests rather than shipping silently.
 */
object SourceCatalog {
    private const val CATALOG_RESOURCE = "/source_catalog.tsv.br"

    val sources: List<NewsSource> by lazy { loadCatalog() }

    // Indexes built once at first lookup: byId/byName are called per article
    // during feed parsing and per row in the UI, so a linear scan over the
    // whole catalog (11k+ sources) per call dominated initial feed load.
    private val byIdIndex: Map<String, NewsSource> by lazy { sources.associateBy { it.id } }
    private val byNameIndex: Map<String, NewsSource> by lazy {
        val byName = LinkedHashMap<String, NewsSource>()
        for (source in sources) byName.putIfAbsent(source.name.lowercase(), source)
        byName
    }

    fun byId(id: String): NewsSource? = byIdIndex[id]

    /**
     * The hand-picked outlets that head the catalog (the server's
     * curated floor, first [CURATED_COUNT] rows in file order: BBC,
     * Guardian, NPR, …). Feed ranking gives their stories a small
     * bonus so wire-mirror volume does not bury them.
     */
    const val CURATED_COUNT = 88

    private val curatedIds: Set<String> by lazy { sources.take(CURATED_COUNT).map { it.id }.toSet() }

    fun isCurated(id: String): Boolean = id in curatedIds

    /** Source whose display name matches [name] case-insensitively (trimmed); first wins on duplicates. */
    fun byName(name: String): NewsSource? = byNameIndex[name.trim().lowercase()]

    /** Category tags for [sourceId]; empty for an id not in the catalog. */
    fun categoriesOf(sourceId: String): List<NewsCategory> = byId(sourceId)?.categories.orEmpty()

    /**
     * Whether an article from [sourceId] belongs to [category]. A null
     * [category] is the feed's "All" filter and matches every source,
     * including unresolved ids; a specific category matches only when it
     * is among the source's catalog tags.
     */
    fun matchesCategory(
        sourceId: String,
        category: NewsCategory?,
    ): Boolean = category == null || category in categoriesOf(sourceId)

    /** Region for [sourceId]; null for non-local or unknown sources. */
    fun regionOf(sourceId: String): String? = byId(sourceId)?.region

    /** Pre-parsed local region entry mapping one distinct region to its catalog source ids. */
    private class LocalRegionEntry(
        val parsed: LocalNews.ParsedLocation,
        val sourceIds: List<String>,
    )

    private val localRegionEntries: List<LocalRegionEntry> by lazy {
        val byRegion = LinkedHashMap<String, MutableList<String>>()
        for (source in sources) {
            val region = source.region ?: continue
            byRegion.getOrPut(region) { ArrayList() }.add(source.id)
        }
        byRegion.map { (region, ids) ->
            LocalRegionEntry(parsed = LocalNews.parse(region), sourceIds = ids)
        }
    }

    /** Single-entry cache for the active Local location's matching source-id set. */
    @Volatile private var cachedLocalMatch: Pair<String, Set<String>>? = null

    /**
     * Distinct regions of LOCAL-tagged sources that carry one, sorted
     * for the Local news location picker (country-grouped in the UI via
     * [LocalNews.countryOf]).
     */
    val localRegions: List<String> by lazy {
        sources
            .filter { NewsCategory.LOCAL in it.categories }
            .mapNotNull { it.region }
            .distinct()
            .sorted()
    }

    /** Pre-grouped `(country, regions)` entries for [localRegions], sorted by country name. */
    val groupedLocalRegions: List<Pair<String, List<String>>> by lazy {
        localRegions
            .groupBy { LocalNews.countryOf(it) ?: "" }
            .toSortedMap()
            .entries
            .map { (country, regions) -> country to regions }
    }

    /** Pre-lowercased `(sourceId, lowerName, lowerId)` triples for fast source-name search. */
    internal val searchableSources: List<Triple<String, String, String>> by lazy {
        sources.map { Triple(it.id, it.name.lowercase(), it.id.lowercase()) }
    }

    /**
     * All catalog source ids whose [NewsSource.region] matches [location].
     * Computed once per distinct location over the distinct region entries
     * (~hundreds of rows, <1 ms) and cached for O(1) per-article filtering.
     */
    fun localSourceIdsFor(location: String?): Set<String> {
        if (location.isNullOrBlank()) return emptySet()
        cachedLocalMatch?.let { (cachedLocation, ids) ->
            if (cachedLocation == location) return ids
        }
        val chosen = LocalNews.parse(location)
        if (chosen.isEmpty) return emptySet()
        val matched = HashSet<String>()
        for (entry in localRegionEntries) {
            if (LocalNews.matchesParsed(entry.parsed, chosen)) {
                matched.addAll(entry.sourceIds)
            }
        }
        cachedLocalMatch = location to matched
        return matched
    }

    /** Whether [sourceId]'s region matches the user's [LocalNews] location. */
    fun matchesLocalLocation(
        sourceId: String,
        location: String?,
    ): Boolean = !location.isNullOrBlank() && sourceId in localSourceIdsFor(location)

    /**
     * The feed/search filter actually shown to the user. "All" (null)
     * passes everything; a non-Local category is the plain catalog-tag
     * match; [NewsCategory.LOCAL] is *not* the catalog's Local bucket —
     * it passes only when the source's region matches the user's set
     * [location] (and therefore also nothing at all when no location is
     * set). A Local-tagged source from a different city/state/country
     * never passes, and neither does a national/world source.
     */
    fun matchesFeedFilter(
        sourceId: String,
        category: NewsCategory?,
        location: String?,
    ): Boolean =
        when (category) {
            null -> true
            NewsCategory.LOCAL -> matchesLocalLocation(sourceId, location)
            else -> category in categoriesOf(sourceId)
        }

    /** Categories present among [sources], in taxonomy order. */
    fun categoriesAmong(sources: List<NewsSource>): List<NewsCategory> =
        NewsCategory.entries.filter { category -> sources.any { category in it.categories } }

    private fun loadCatalog(): List<NewsSource> =
        runCatching {
            val stream: InputStream =
                SourceCatalog::class.java.getResourceAsStream(CATALOG_RESOURCE)
                    ?: return emptyList()
            BrotliInputStream(stream).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.mapNotNull { parseLine(it) }.toList()
            }
        }.getOrDefault(emptyList())

    /** One canonical-TSV catalog row; null when the row is malformed. */
    private fun parseLine(line: String): NewsSource? {
        if (line.isBlank()) return null
        val fields = line.split('\t')
        if (fields.size < 6) return null
        val kind =
            when (fields[3]) {
                "S" -> FeedKind.SITEMAP
                "R" -> FeedKind.RSS
                else -> return null
            }
        val categories = parseCategories(fields[5]) ?: return null
        if (fields[0].isBlank() || fields[1].isBlank() || fields[2].isBlank()) return null
        return NewsSource(
            id = fields[0],
            name = fields[1],
            feedUrl = fields[2],
            kind = kind,
            badge = fields.getOrNull(6)?.takeIf { it.isNotEmpty() },
            language = fields[4].ifEmpty { "en" },
            categories = categories,
            region = fields.getOrNull(7)?.takeIf { it.isNotEmpty() },
        )
    }

    private fun parseCategories(raw: String): List<NewsCategory>? =
        raw.split(',').map { code ->
            when (code) {
                "W" -> NewsCategory.WORLD
                "U" -> NewsCategory.US
                "T" -> NewsCategory.TECHNOLOGY
                "C" -> NewsCategory.SCIENCE
                "L" -> NewsCategory.LOCAL
                else -> return null
            }
        }
}

/** [articles] kept to [category] via their sources' catalog tags; null keeps all. */
fun List<FeedArticle>.inCategory(category: NewsCategory?): List<FeedArticle> =
    filter { SourceCatalog.matchesCategory(it.sourceId, category) }

/**
 * [articles] kept to the user-facing feed filter ([SourceCatalog.matchesFeedFilter]):
 * like [inCategory], except Local means "from the user's [location]" and
 * keeps nothing when no location is set.
 */
fun List<FeedArticle>.inFeedFilter(
    category: NewsCategory?,
    location: String?,
): List<FeedArticle> = filter { SourceCatalog.matchesFeedFilter(it.sourceId, category, location) }
