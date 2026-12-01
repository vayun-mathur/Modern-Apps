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
        assertEquals(5767, sources.size)
        assertEquals(5767, sources.map { it.id }.distinct().size)
        assertEquals(4472, sources.count { it.kind == FeedKind.SITEMAP })
        assertEquals(1295, sources.count { it.kind == FeedKind.RSS })
        assertEquals(118, sources.count { it.badge != null })
        assertEquals(
            116,
            sources.count {
                it.badge == "Metered: full article text was present in the raw HTML during " +
                    "verification; some articles may still truncate."
            },
        )
        assertEquals(364, sources.count { it.region != null })
        assertEquals(66, SourceCatalog.localRegions.size)
    }

    @Test fun frozenCountsPerCategoryAndLanguage() {
        val primary = sources.groupingBy { it.primaryCategory }.eachCount()
        assertEquals(4825, primary[NewsCategory.WORLD])
        assertEquals(461, primary[NewsCategory.US])
        assertEquals(364, primary[NewsCategory.LOCAL])
        assertEquals(108, primary[NewsCategory.TECHNOLOGY])
        assertEquals(9, primary[NewsCategory.SCIENCE])
        val tags = NewsCategory.entries.associateWith { category ->
            sources.count { category in it.categories }
        }
        assertEquals(4825, tags[NewsCategory.WORLD])
        assertEquals(462, tags[NewsCategory.US])
        assertEquals(364, tags[NewsCategory.LOCAL])
        assertEquals(109, tags[NewsCategory.TECHNOLOGY])
        assertEquals(12, tags[NewsCategory.SCIENCE])
        assertEquals(67, sources.map { it.language }.distinct().size)
        assertEquals(3798, sources.count { it.language == "en" })
        assertEquals(688, sources.count { it.language == "es" })
        assertEquals(76, sources.count { it.language == "de" })
        assertEquals(9, sources.count { it.language == "ja" })
    }

    @Test fun catalogOrderAnchorsArePreserved() {
        assertEquals("bbc", sources.first().id)
        // Curated entries come first; the first bulk entry follows them.
        assertEquals("dgabc", sources[88].id)
        assertEquals("journalist-or", sources.last().id)
    }

    @Test fun spotEntriesMatchTheFrozenCatalogExactly() {
        assertEquals(
            NewsSource(
                "bbc", "BBC News",
                "https://www.bbc.com/sitemaps/https-sitemap-com-news-1.xml", FeedKind.SITEMAP,
                categories = listOf(NewsCategory.WORLD),
            ),
            SourceCatalog.byId("bbc"),
        )
        assertEquals(
            NewsSource(
                "guardian", "The Guardian",
                "https://www.theguardian.com/sitemaps/news.xml", FeedKind.SITEMAP,
                badge = "No paywall; article pages refused our datacentre verification IP, " +
                    "so full text is verified on-device only.",
                categories = listOf(NewsCategory.WORLD),
            ),
            SourceCatalog.byId("guardian"),
        )
        assertEquals(
            NewsSource(
                "elpais", "El País", "https://elpais.com/sitemaps/news.xml", FeedKind.SITEMAP,
                badge = "Metered: full article text was present in the raw HTML during " +
                    "verification; some articles may still truncate.",
                language = "es",
                categories = listOf(NewsCategory.WORLD),
            ),
            SourceCatalog.byId("elpais"),
        )
        assertEquals(
            NewsSource(
                "ars", "Ars Technica", "https://feeds.arstechnica.com/arstechnica/index", FeedKind.RSS,
                categories = listOf(NewsCategory.TECHNOLOGY, NewsCategory.SCIENCE),
            ),
            SourceCatalog.byId("ars"),
        )
        assertEquals(
            NewsSource(
                "semafor", "Semafor", "https://www.semafor.com/rss.xml", FeedKind.RSS,
                categories = listOf(NewsCategory.WORLD, NewsCategory.US),
            ),
            SourceCatalog.byId("semafor"),
        )
        assertEquals(
            NewsSource(
                "latimes", "Los Angeles Times",
                "https://www.latimes.com/california/rss2.0.xml", FeedKind.RSS,
                badge = "Metered: full article text was present in the raw HTML during " +
                    "verification; some articles may still truncate.",
                categories = listOf(NewsCategory.LOCAL),
                region = "Los Angeles, California, United States",
            ),
            SourceCatalog.byId("latimes"),
        )
        // Bulk-catalog entries: non-English, Science-primary, and the tail.
        assertEquals(
            NewsSource(
                "dgabc", "- Diário do Grande ABC", "https://www.dgabc.com.br/rss", FeedKind.RSS,
                language = "pt",
                categories = listOf(NewsCategory.WORLD),
            ),
            SourceCatalog.byId("dgabc"),
        )
        assertEquals(
            NewsSource(
                "dominica-weekly", "Dominica Weekly — The Nature Island, Every Week",
                "https://www.dominica-weekly.com/feed/", FeedKind.RSS,
                categories = listOf(NewsCategory.SCIENCE),
            ),
            SourceCatalog.byId("dominica-weekly"),
        )
        assertEquals(
            NewsSource(
                "resonancedaily", "გაზეთ რეზონანსის ინტერნეტ-პორტალი",
                "http://www.resonancedaily.com/sitemap.xml", FeedKind.SITEMAP,
                categories = listOf(NewsCategory.LOCAL), region = "Georgia, United States",
            ),
            SourceCatalog.byId("resonancedaily"),
        )
        assertEquals(
            NewsSource(
                "journalist-or", "한국기자협회 : 최신기사",
                "http://www.journalist.or.kr/data/rss/news.xml", FeedKind.RSS,
                language = "ko",
                categories = listOf(NewsCategory.WORLD),
            ),
            SourceCatalog.byId("journalist-or"),
        )
        assertNull(SourceCatalog.byId("not-a-source"))
    }
}
