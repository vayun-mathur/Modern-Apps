package com.vayunmathur.news.domain

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Parity + runtime-load proof for the bundled catalog asset.
 *
 * These expectations are a frozen snapshot of the catalog contents as
 * they were in the former data-as-code (`SourceCatalog.kt` curated
 * entries plus `GeneratedSourcesA..I.kt`): totals, per-category /
 * per-kind / per-language counts, badge and region tallies, catalog
 * order anchors, and full spot entries across categories, badges and
 * languages. Every assertion goes through [SourceCatalog.sources],
 * i.e. the real runtime loader decompressing `/source_catalog.tsv.br`
 * (here under Robolectric, the Android runtime the app ships in), not
 * a test-side parse of the data file.
 */
@RunWith(RobolectricTestRunner::class)
class SourceCatalogAssetTest {
    private val sources: List<NewsSource> get() = SourceCatalog.sources

    @Test fun catalogLoadsFromBundledAssetWithFrozenTotals() {
        assertEquals(11378, sources.size)
        assertEquals(11378, sources.map { it.id }.distinct().size)
        assertEquals(4777, sources.count { it.kind == FeedKind.SITEMAP })
        assertEquals(6601, sources.count { it.kind == FeedKind.RSS })
        assertEquals(118, sources.count { it.badge != null })
        assertEquals(
            116,
            sources.count {
                it.badge == "Metered: full article text was present in the raw HTML during " +
                    "verification; some articles may still truncate."
            },
        )
        assertEquals(354, sources.count { it.region != null })
        assertEquals(66, SourceCatalog.localRegions.size)
    }

    @Test fun frozenCountsPerCategoryAndLanguage() {
        val primary = sources.groupingBy { it.primaryCategory }.eachCount()
        assertEquals(9581, primary[NewsCategory.WORLD])
        assertEquals(1302, primary[NewsCategory.US])
        assertEquals(354, primary[NewsCategory.LOCAL])
        assertEquals(123, primary[NewsCategory.TECHNOLOGY])
        assertEquals(18, primary[NewsCategory.SCIENCE])
        val tags =
            NewsCategory.entries.associateWith { category ->
                sources.count { category in it.categories }
            }
        assertEquals(9581, tags[NewsCategory.WORLD])
        assertEquals(1303, tags[NewsCategory.US])
        assertEquals(354, tags[NewsCategory.LOCAL])
        assertEquals(124, tags[NewsCategory.TECHNOLOGY])
        assertEquals(21, tags[NewsCategory.SCIENCE])
        assertEquals(85, sources.map { it.language }.distinct().size)
        assertEquals(6757, sources.count { it.language == "en" })
        assertEquals(992, sources.count { it.language == "es" })
        assertEquals(401, sources.count { it.language == "de" })
        assertEquals(109, sources.count { it.language == "ja" })
    }

    @Test fun catalogOrderAnchorsArePreserved() {
        assertEquals("bbc", sources.first().id)
        // Curated entries come first; the first bulk entry follows them.
        assertEquals("dgabc", sources[88].id)
        assertEquals("nasa-gov", sources.last().id)
    }

    @Test fun spotEntriesMatchCuratedCatalogExactly() {
        val metered =
            "Metered: full article text was present in the raw HTML during " +
                "verification; some articles may still truncate."
        val curated =
            listOf(
                NewsSource(
                    "bbc",
                    "BBC News",
                    "https://www.bbc.com/sitemaps/https-sitemap-com-news-1.xml",
                    FeedKind.SITEMAP,
                    categories = listOf(NewsCategory.WORLD),
                ),
                NewsSource(
                    "guardian",
                    "The Guardian",
                    "https://www.theguardian.com/sitemaps/news.xml",
                    FeedKind.SITEMAP,
                    badge =
                        "No paywall; article pages refused our datacentre verification IP, " +
                            "so full text is verified on-device only.",
                    categories = listOf(NewsCategory.WORLD),
                ),
                NewsSource(
                    "elpais",
                    "El País",
                    "https://elpais.com/sitemaps/news.xml",
                    FeedKind.SITEMAP,
                    badge = metered,
                    language = "es",
                    categories = listOf(NewsCategory.WORLD),
                ),
                NewsSource(
                    "ars",
                    "Ars Technica",
                    "https://feeds.arstechnica.com/arstechnica/index",
                    FeedKind.RSS,
                    categories = listOf(NewsCategory.TECHNOLOGY, NewsCategory.SCIENCE),
                ),
                NewsSource(
                    "semafor",
                    "Semafor",
                    "https://www.semafor.com/rss.xml",
                    FeedKind.RSS,
                    categories = listOf(NewsCategory.WORLD, NewsCategory.US),
                ),
                NewsSource(
                    "latimes",
                    "Los Angeles Times",
                    "https://www.latimes.com/california/rss2.0.xml",
                    FeedKind.RSS,
                    badge = metered,
                    categories = listOf(NewsCategory.LOCAL),
                    region = "Los Angeles, California, United States",
                ),
            )
        curated.forEach { expected -> assertEquals(expected, SourceCatalog.byId(expected.id)) }
        assertNull(SourceCatalog.byId("not-a-source"))
    }

    @Test fun spotEntriesMatchBulkAndHarvestedCatalogExactly() {
        val bulkAndHarvested =
            listOf(
                NewsSource(
                    "dgabc",
                    "- Diário do Grande ABC",
                    "https://www.dgabc.com.br/rss",
                    FeedKind.RSS,
                    language = "pt",
                    categories = listOf(NewsCategory.WORLD),
                ),
                NewsSource(
                    "dominica-weekly",
                    "Dominica Weekly — The Nature Island, Every Week",
                    "https://www.dominica-weekly.com/feed/",
                    FeedKind.RSS,
                    categories = listOf(NewsCategory.SCIENCE),
                ),
                NewsSource(
                    "resonancedaily",
                    "გაზეთ რეზონანსის ინტერნეტ-პორტალი",
                    "http://www.resonancedaily.com/sitemap.xml",
                    FeedKind.SITEMAP,
                    categories = listOf(NewsCategory.WORLD),
                ),
                NewsSource(
                    "journalist-or",
                    "한국기자협회 : 최신기사",
                    "http://www.journalist.or.kr/data/rss/news.xml",
                    FeedKind.RSS,
                    language = "ko",
                    categories = listOf(NewsCategory.WORLD),
                ),
                NewsSource(
                    "prothomalo-co",
                    "প্রথম আলো",
                    "https://www.prothomalo.com/feed/",
                    FeedKind.RSS,
                    language = "bn",
                    categories = listOf(NewsCategory.WORLD),
                ),
                NewsSource(
                    "nasa-gov",
                    "NASA",
                    "https://www.nasa.gov/rss/dyn/breaking_news.rss",
                    FeedKind.RSS,
                    categories = listOf(NewsCategory.SCIENCE),
                ),
            )
        for (expected in bulkAndHarvested) {
            assertEquals(expected, SourceCatalog.byId(expected.id))
        }
    }

    // The harvested segment (everything after the 5,767 pre-harvest rows)
    // is held to the harvester's invariants; older rows predate them
    // (a few share a host across distinct feed paths and carry full
    // BCP-47 tags such as pt-BR).
    @Test fun harvestedRowsAreDedupedByDomainAndFeedUrl() {
        val harvested = sources.drop(5767)
        val domains =
            harvested.map { source ->
                java.net
                    .URI(source.feedUrl)
                    .host
                    .lowercase()
                    .removePrefix("www.")
            }
        assertEquals(harvested.size, domains.distinct().size)
        assertEquals(harvested.size, harvested.map { it.feedUrl.lowercase() }.distinct().size)
    }

    @Test fun harvestedRowsCarryCategoryAndLanguage() {
        for (source in sources.drop(5767)) {
            assertEquals(true, source.categories.isNotEmpty(), source.id)
            assertEquals(true, source.language.matches(Regex("[a-z]{2,3}")), source.id)
        }
        for (source in sources) {
            assertEquals(true, source.categories.isNotEmpty(), source.id)
            assertEquals(true, source.language.isNotEmpty(), source.id)
        }
    }
}
