package com.vayunmathur.news.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Region mapping, location matching, and Local ordering. */
class LocalNewsTest {
    @Test fun everyLocalSourceCarriesARegionAndNonLocalCarryNone() {
        val locals = SourceCatalog.sources.filter { NewsCategory.LOCAL in it.categories }
        // 36 curated + 319 generated (curate.py + curate_r2.py provenance;
        // 9 Georgian-country / Cuban rows reclassified to World, below).
        assertEquals(354, locals.size)
        for (source in locals) {
            assertTrue(!source.region.isNullOrBlank(), "${source.id} has no region")
        }
        for (source in SourceCatalog.sources - locals.toSet()) {
            assertEquals(null, source.region, "${source.id} should have no region")
        }
        assertEquals(locals.mapNotNull { it.region }.distinct().sorted(), SourceCatalog.localRegions)
    }

    @Test fun sampledRegionMapping() {
        fun region(id: String) = SourceCatalog.byId(id)!!.region
        // Curated city-level regions.
        assertEquals("Los Angeles, California, United States", region("latimes"))
        assertEquals("Los Angeles, California, United States", region("laist"))
        assertEquals("Chicago, Illinois, United States", region("block-club"))
        assertEquals("Texas, United States", region("texas-tribune"))
        assertEquals("Manchester, England, United Kingdom", region("manchester-evening"))
        assertEquals("London, England, United Kingdom", region("standard"))
        assertEquals("Vancouver, British Columbia, Canada", region("vancouver-sun"))
        assertEquals("Sydney, New South Wales, Australia", region("smh"))
        assertEquals("Hamburg, Germany", region("mopo"))
        assertEquals("Toulouse, France", region("ladepeche"))
        // Generated state-level regions from curate.py US-state provenance.
        assertEquals("Illinois, United States", region("advantagenews"))
        assertEquals("North Carolina, United States", region("adweek"))
        assertEquals("Arizona, United States", region("azcapitoltimes"))
        assertEquals("Alaska, United States", region("alaska-native-news"))
    }

    @Test fun matchingIsComponentWiseAndHierarchyAware() {
        assertTrue(
            LocalNews.matches("Los Angeles, California, United States", "Los Angeles, California, United States"),
        )
        // State pick matches its cities, and a city pick matches statewide outlets.
        assertTrue(LocalNews.matches("Los Angeles, California, United States", "California, United States"))
        assertTrue(LocalNews.matches("California, United States", "Los Angeles, California, United States"))
        // Free-typed single place names.
        assertTrue(LocalNews.matches("San Francisco, California, United States", "California"))
        assertTrue(LocalNews.matches("Manchester, England, United Kingdom", "manchester"))
        assertTrue(LocalNews.matches("Toulouse, France", "Toulouse"))
        // Non-matches: other states/cities, country alone, unset/unknown.
        assertFalse(LocalNews.matches("Chicago, Illinois, United States", "California, United States"))
        assertFalse(LocalNews.matches("Chicago, Illinois, United States", "Los Angeles, California, United States"))
        assertFalse(LocalNews.matches("Chicago, Illinois, United States", "United States"))
        assertFalse(LocalNews.matches(null, "California"))
        assertFalse(LocalNews.matches("California, United States", null))
        assertFalse(LocalNews.matches("California, United States", "  "))
    }

    @Test fun cityPickDoesNotMatchOtherCitiesInTheSameState() {
        // Regression: any-shared-component matching let the state
        // component carry every in-state outlet into a city pick.
        assertFalse(
            LocalNews.matches("Los Angeles, California, United States", "San Francisco, California, United States"),
        )
        assertFalse(
            LocalNews.matches("San Diego, California, United States", "San Francisco, California, United States"),
        )
        assertTrue(
            LocalNews.matches("San Francisco, California, United States", "San Francisco, California, United States"),
        )
        assertTrue(LocalNews.matches("California, United States", "San Francisco, California, United States"))
    }

    @Test fun tokenSubsetComponentsNeverMatchAcrossRegions() {
        // Regression: matching used to accept token-subset components, so
        // one region boosted a different region that merely shares tokens.
        // Both states are real catalog regions (statewide outlets).
        assertFalse(LocalNews.matches("West Virginia, United States", "Virginia"))
        assertFalse(LocalNews.matches("West Virginia, United States", "Virginia, United States"))
        assertFalse(LocalNews.matches("Virginia, United States", "West Virginia, United States"))
        // "York" (e.g. the English city) is not New York.
        assertFalse(LocalNews.matches("New York City, New York, United States", "York"))
        assertFalse(LocalNews.matches("New York, United States", "York"))
        assertFalse(LocalNews.matches("New Hampshire, United States", "Hampshire"))
        // Whole-component sharing still matches, in both directions.
        assertTrue(LocalNews.matches("New York, United States", "New York City, New York, United States"))
        assertTrue(LocalNews.matches("Virginia, United States", "Virginia"))
        assertTrue(LocalNews.matches("West Virginia, United States", "West Virginia"))
    }

    @Test fun catalogMatchingUsesSourceRegions() {
        assertTrue(SourceCatalog.matchesLocalLocation("latimes", "California"))
        assertTrue(SourceCatalog.matchesLocalLocation("calmatters", "Los Angeles, California, United States"))
        assertFalse(SourceCatalog.matchesLocalLocation("block-club", "California"))
        // Non-local sources never match, even for their home state.
        assertFalse(SourceCatalog.matchesLocalLocation("bbc", "London, England, United Kingdom"))
    }

    private fun article(sourceId: String) =
        FeedArticle(url = "https://e/$sourceId", sourceId = sourceId, title = "Story $sourceId", publishedAtMillis = 1L)

    @Test fun samePlaceNameInDifferentCountriesNeverMatches() {
        // Georgia the country vs Georgia the US state, Florida in Cuba vs
        // Florida the US state: the trailing country must agree.
        assertFalse(LocalNews.matches("Tbilisi, Georgia", "Georgia, United States"))
        assertFalse(LocalNews.matches("Georgia, United States", "Tbilisi, Georgia"))
        assertFalse(LocalNews.matches("Florida, Camagüey, Cuba", "Florida, United States"))
        assertFalse(LocalNews.matches("Florida, United States", "Florida, Camagüey, Cuba"))
        // Same country still matches as before.
        assertTrue(LocalNews.matches("Florida, United States", "Miami, Florida, United States"))
    }

    @Test fun georgianAndCubanRowsAreNotUsLocalSources() {
        // These feeds are from Georgia (country, .ge) and Cuba (.icrt.cu);
        // the harvest had tagged them as the US states Georgia/Florida.
        for (id in listOf(
            "apsny",
            "frontnews",
            "news-3",
            "georgiatoday",
            "eng-ghn",
            "kvirispalitra",
            "netgazeti",
            "resonancedaily",
            "radioflorida-icrt",
        )) {
            val source = SourceCatalog.byId(id)!!
            assertEquals(NewsCategory.WORLD, source.primaryCategory, id)
            assertEquals(null, source.region, id)
            assertFalse(SourceCatalog.matchesFeedFilter(id, NewsCategory.LOCAL, "Georgia, United States"), id)
            assertFalse(SourceCatalog.matchesFeedFilter(id, NewsCategory.LOCAL, "Florida, United States"), id)
        }
    }

    @Test fun localFilterKeepsOnlyTheUsersPlace() {
        val input =
            listOf(
                article("gothamist"),
                article("latimes"),
                article("block-club"),
                article("laist"),
                article("calmatters"),
                article("bbc"),
            )
        // Metro pick: the city's outlets plus the statewide outlet for
        // its state; a distant city and a world source are excluded.
        assertEquals(
            listOf("latimes", "laist", "calmatters"),
            input
                .inFeedFilter(NewsCategory.LOCAL, "Los Angeles, California, United States")
                .map { it.sourceId },
        )
        // State pick: every outlet in that state, nothing from other states.
        assertEquals(
            listOf("latimes", "laist", "calmatters"),
            input.inFeedFilter(NewsCategory.LOCAL, "California, United States").map { it.sourceId },
        )
        assertEquals(
            listOf("block-club"),
            input
                .inFeedFilter(NewsCategory.LOCAL, "Chicago, Illinois, United States")
                .map { it.sourceId },
        )
        // No location (or a place with no catalog sources): Local is
        // empty — never the whole Local bucket, never national/world.
        assertEquals(emptyList(), input.inFeedFilter(NewsCategory.LOCAL, null))
        assertEquals(emptyList(), input.inFeedFilter(NewsCategory.LOCAL, ""))
        assertEquals(emptyList(), input.inFeedFilter(NewsCategory.LOCAL, "   "))
        assertEquals(emptyList(), input.inFeedFilter(NewsCategory.LOCAL, "Leeds, England, United Kingdom"))
        // Other categories and "All" are untouched by the location.
        assertEquals(input, input.inFeedFilter(null, null))
        assertEquals(
            listOf("bbc"),
            input
                .inFeedFilter(NewsCategory.WORLD, "Los Angeles, California, United States")
                .map { it.sourceId },
        )
    }

    @Test fun localRelevanceStripsPublisherSuffixAndAllowsGenuineLocalImpact() {
        val seattle = "Seattle, Washington, United States"
        assertEquals(
            "EU leaders meet in Brussels over trade deal",
            LocalRelevance.stripPublisherSuffix("EU leaders meet in Brussels over trade deal — The Seattle Times"),
        )
        assertTrue(
            LocalRelevance.isExcludedArticleAsNonLocalWire(
                title = "EU leaders meet in Brussels over trade deal — The Seattle Times",
                url = "https://www.seattletimes.com/nation-world/world/eu-trade-deal/",
                location = seattle,
            ),
        )
        assertFalse(
            LocalRelevance.isExcludedArticleAsNonLocalWire(
                title = "EU trade deal impacts Seattle port exports and aerospace suppliers",
                url = "https://www.seattletimes.com/business/seattle-port-exports/",
                location = seattle,
            ),
        )
        assertTrue(
            LocalRelevance.relevanceScore(
                title = "Seattle City Council approves Light Rail expansion in Ballard",
                summary = null,
                url = "https://www.seattletimes.com/seattle-news/transportation/ballard-light-rail/",
                location = seattle,
            ) > 10,
        )
    }
}
