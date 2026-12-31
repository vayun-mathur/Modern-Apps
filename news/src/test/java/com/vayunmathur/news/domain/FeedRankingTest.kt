package com.vayunmathur.news.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Feed ordering: source-count-first, recency tiebreak, label logic. */
class FeedRankingTest {
    private val now = 1_700_000_000_000L

    private fun hoursAgo(hours: Double) = now - (hours * 3_600_000).toLong()

    private fun article(
        source: String,
        url: String,
        title: String = "Story $url",
        published: Long,
        serverStoryId: String? = null,
    ) = FeedArticle(url, source, title, published, serverStoryId = serverStoryId)

    private fun story(
        id: String,
        sources: List<String>,
        latestHoursAgo: Double,
    ): Story {
        val articles =
            sources.mapIndexed { i, source ->
                article(source, "https://e/$id-$i", published = hoursAgo(latestHoursAgo + i))
            }
        return Story(
            id = id,
            representative = articles.first(),
            articles = articles,
        )
    }

    @Test fun moreSourcesBeatsFresherFewerSourcesWithinFreshnessWindow() {
        val ranked =
            FeedRanking.rankGroupedStories(
                listOf(
                    story("fresh-single", listOf("a"), latestHoursAgo = 0.5),
                    story("recent-five", listOf("a", "b", "c", "d", "e"), latestHoursAgo = 6.0),
                    story("mid-two", listOf("a", "b"), latestHoursAgo = 1.0),
                ),
            )
        assertEquals(listOf("recent-five", "mid-two", "fresh-single"), ranked.map { it.id })
    }

    @Test fun staleStoryDecaysBelowFreshCoverage() {
        // 72 h at an 18 h half-life leaves a 5-source story under a
        // fresh 2-source one: the front page hands over to today.
        val ranked =
            FeedRanking.rankGroupedStories(
                listOf(
                    story("old-five", listOf("a", "b", "c", "d", "e"), latestHoursAgo = 72.0),
                    story("fresh-two", listOf("x", "y"), latestHoursAgo = 0.5),
                ),
            )
        assertEquals(listOf("fresh-two", "old-five"), ranked.map { it.id })
    }

    @Test fun verbatimWireCopiesDoNotOutrankIndependentReporting() {
        fun wireArticle(
            source: String,
            url: String,
            published: Long,
            independent: Int?,
        ) = FeedArticle(
            url,
            source,
            "Wire story $url",
            published,
            serverStoryId = "wire",
            storyIndependentSources = independent,
        )
        val wire =
            Story(
                id = "wire",
                representative = wireArticle("a", "https://e/w0", hoursAgo(0.5), 1),
                articles =
                    (0 until 5).map { i ->
                        wireArticle(listOf("a", "b", "c", "d", "e")[i], "https://e/w$i", hoursAgo(0.5 + i), 1)
                    },
            )
        val independent =
            Story(
                id = "independent",
                representative = wireArticle("x", "https://e/i0", hoursAgo(10.0), 3),
                articles =
                    (0 until 3).map { i ->
                        FeedArticle(
                            "https://e/i$i",
                            listOf("x", "y", "z")[i],
                            "Own reporting $i",
                            hoursAgo(10.0 + i),
                            serverStoryId = "ind",
                            storyIndependentSources = 3,
                        )
                    },
            )
        val ranked = FeedRanking.rankGroupedStories(listOf(wire, independent))
        assertEquals(listOf("independent", "wire"), ranked.map { it.id })
        // Display still shows the true outlet count; only ranking discounts copies.
        assertEquals("5 sources", wire.sourceCountLabel)
        assertEquals(1, wire.rankSourceCount)
    }

    @Test fun topicTabsFileByRepresentativeNotAnyMember() {
        val rep = FeedArticle("https://e/r", "x-rep", "Drummer dies at 62", hoursAgo(1.0))
        val member =
            FeedArticle(
                "https://e/m",
                "ars",
                "Drummer dies at 62, and a study of rhythm",
                hoursAgo(2.0),
                topics = listOf("science"),
            )
        val story = Story(id = "s", representative = rep, articles = listOf(rep, member))
        assertEquals(false, story.matchesFeedFilter(NewsCategory.SCIENCE, null))
        val scienceRep = rep.copy(topics = listOf("science"))
        val filed =
            Story(id = "s2", representative = scienceRep, articles = listOf(scienceRep, member))
        assertEquals(true, filed.matchesFeedFilter(NewsCategory.SCIENCE, null))
    }

    @Test fun frankOceanMusicStoryNeverMatchesScienceTab() {
        val frank =
            FeedArticle(
                url = "https://e/frank-ocean",
                sourceId = "guardian",
                title = "Frank Ocean drops surprise new music album",
                publishedAtMillis = hoursAgo(0.5),
                topics = listOf("science"),
            )
        val frankStory = Story(id = "frank", representative = frank, articles = listOf(frank))
        assertEquals(false, frankStory.matchesFeedFilter(NewsCategory.SCIENCE, null))

        val marineScience =
            FeedArticle(
                url = "https://e/oceanography",
                sourceId = "guardian",
                title = "Oceanography survey finds deep ocean currents warming rapidly",
                publishedAtMillis = hoursAgo(1.0),
                topics = listOf("science"),
            )
        val scienceStory = Story(id = "marine", representative = marineScience, articles = listOf(marineScience))
        assertEquals(true, scienceStory.matchesFeedFilter(NewsCategory.SCIENCE, null))
    }

    @Test fun localSeattleExcludesAndDemotesWorldWireNewsOnSeattleOutlets() {
        val seattleLocation = "Seattle, Washington, United States"
        val seattleIds = SourceCatalog.localSourceIdsFor(seattleLocation)
        val worldWire =
            FeedArticle(
                url = "https://www.seattletimes.com/nation-world/world/eu-trade-deal/",
                sourceId = "seattle-times",
                title = "EU leaders meet in Brussels over trade deal — The Seattle Times",
                publishedAtMillis = hoursAgo(0.2),
                imageUrl = "https://www.seattletimes.com/img/eu.jpg",
            )
        val worldWirePlainUrl =
            FeedArticle(
                url = "https://www.seattletimes.com/2026/12/eu-trade-deal/",
                sourceId = "seattle-times",
                title = "EU leaders meet in Brussels over trade deal — The Seattle Times",
                publishedAtMillis = hoursAgo(0.1),
            )
        val localSeattle =
            FeedArticle(
                url = "https://www.seattletimes.com/seattle-news/transportation/ballard-light-rail/",
                sourceId = "seattle-times",
                title = "Seattle City Council approves Light Rail expansion in Ballard",
                publishedAtMillis = hoursAgo(4.0),
            )
        val worldWireStory = Story(id = "wire", representative = worldWire, articles = listOf(worldWire))
        val worldPlainStory =
            Story(
                id = "wire-plain",
                representative = worldWirePlainUrl,
                articles = listOf(worldWirePlainUrl),
            )
        val localStory = Story(id = "local-ballard", representative = localSeattle, articles = listOf(localSeattle))

        // Filtering excludes syndicated world wire news even when published on seattletimes.com.
        assertEquals(false, worldWireStory.matchesFeedFilter(NewsCategory.LOCAL, seattleLocation, seattleIds))
        assertEquals(false, worldPlainStory.matchesFeedFilter(NewsCategory.LOCAL, seattleLocation, seattleIds))
        assertEquals(true, localStory.matchesFeedFilter(NewsCategory.LOCAL, seattleLocation, seattleIds))

        // Even if passed directly into ranking, genuine Seattle local stories outrank world wire stories.
        val ranked =
            FeedRanking.rankGroupedStories(
                stories = listOf(worldWireStory, worldPlainStory, localStory),
                localLocation = seattleLocation,
                localSourceIds = seattleIds,
            )
        assertEquals("local-ballard", ranked.first().id)
    }

    @Test fun entertainmentOnlyStoriesAreDemotedNotHidden() {
        fun entStory(
            id: String,
            topics: List<String>,
        ): Story {
            val a =
                FeedArticle(
                    "https://e/$id",
                    "x-$id",
                    "Story $id",
                    hoursAgo(1.0),
                    topics = topics,
                )
            return Story(id = id, representative = a, articles = listOf(a))
        }
        val ranked =
            FeedRanking.rankGroupedStories(
                listOf(
                    entStory("celeb", listOf("entertainment")),
                    entStory("hard", emptyList()),
                ),
            )
        assertEquals(listOf("hard", "celeb"), ranked.map { it.id })
    }

    @Test fun localFilesByRepresentativeNotAnyMember() {
        val rep = FeedArticle("https://e/r", "bbc", "National story headline", hoursAgo(1.0))
        val localMember = FeedArticle("https://e/m", "latimes", "National story headline", hoursAgo(2.0))
        val story = Story(id = "s", representative = rep, articles = listOf(rep, localMember))
        assertEquals(false, story.matchesFeedFilter(NewsCategory.LOCAL, "Los Angeles, California, United States"))
        val localRep =
            Story(id = "s2", representative = localMember, articles = listOf(localMember, rep))
        assertEquals(true, localRep.matchesFeedFilter(NewsCategory.LOCAL, "Los Angeles, California, United States"))
    }

    @Test fun curatedOutletGetsRankingBonus() {
        val ranked =
            FeedRanking.rankGroupedStories(
                listOf(
                    story("two-unknown", listOf("x-one", "x-two"), latestHoursAgo = 0.5),
                    story("bbc-single", listOf("bbc"), latestHoursAgo = 5.0),
                ),
            )
        assertEquals(listOf("bbc-single", "two-unknown"), ranked.map { it.id })
    }

    @Test fun recencyBreaksSourceCountTiesNewestFirst() {
        val ranked =
            FeedRanking.rankGroupedStories(
                listOf(
                    story("older", listOf("a", "b"), latestHoursAgo = 10.0),
                    story("newer", listOf("c", "d"), latestHoursAgo = 1.0),
                    story("middle", listOf("e", "f"), latestHoursAgo = 5.0),
                ),
            )
        assertEquals(listOf("newer", "middle", "older"), ranked.map { it.id })
    }

    @Test fun singletonsAreRankedStoriesToo() {
        val ranked =
            FeedRanking.rankStories(
                listOf(
                    article("solo", "https://e/solo", published = hoursAgo(0.1)),
                    article("bbc", "https://e/b1", published = hoursAgo(3.0), serverStoryId = "s1"),
                    article("dw", "https://e/d1", published = hoursAgo(2.0), serverStoryId = "s1"),
                ),
            )
        assertEquals(2, ranked.size)
        assertEquals("srv:s1", ranked[0].id)
        assertEquals(1, ranked[1].articles.size)
        assertEquals("1 source", ranked[1].sourceCountLabel)
    }

    @Test fun identicalHeadlinesWithoutStoryIdDoNotCollapse() {
        val ranked =
            FeedRanking.rankStories(
                listOf(
                    article("bbc", "https://e/b1", title = "Storm hits coast as winds rise", published = hoursAgo(2.0)),
                    article(
                        "g1",
                        "https://e/g1",
                        title = "BBC: Storm hits coast as winds rise!",
                        published = hoursAgo(5.0),
                    ),
                    article("dw", "https://e/d1", title = "Winds rise as storm hits coast", published = hoursAgo(1.0)),
                ),
            )
        assertEquals(3, ranked.size, "no storyId = no grouping, however similar the headlines")
        assertTrue(ranked.all { it.sourceCount == 1 && it.sourceCountLabel == "1 source" })
    }

    @Test fun sharedStoryIdCollapsesAndCountsDistinctSources() {
        val ranked =
            FeedRanking.rankStories(
                listOf(
                    article("bbc", "https://e/b1", published = hoursAgo(2.0), serverStoryId = "s1"),
                    article("bbc", "https://e/b2", published = hoursAgo(3.0), serverStoryId = "s1"),
                    article("dw", "https://e/d1", published = hoursAgo(1.0), serverStoryId = "s1"),
                    article("npr", "https://e/n1", published = hoursAgo(0.5)),
                ),
            )
        assertEquals(2, ranked.size, "only the server-grouped articles collapse to one story")
        val grouped = ranked.first { it.id == "srv:s1" }
        // Two BBC articles + one DW article = 2 distinct sources, 3 articles.
        assertEquals(2, grouped.sourceCount)
        assertEquals(3, grouped.articleCount)
        assertEquals("2 sources", grouped.sourceCountLabel)
        assertEquals("srv:s1", ranked[0].id, "2-source story precedes fresher singleton")
    }

    @Test fun sourceCountLabelSingularAndPlural() {
        assertEquals("1 source", story("one", listOf("a"), 1.0).sourceCountLabel)
        assertEquals("2 sources", story("two", listOf("a", "b"), 1.0).sourceCountLabel)
        assertEquals("5 sources", story("five", listOf("a", "b", "c", "d", "e"), 1.0).sourceCountLabel)
    }

    @Test fun equalCountAndTimeOrderIsDeterministicById() {
        val a = story("srv:b", listOf("a", "b"), latestHoursAgo = 1.0)
        val b = story("srv:a", listOf("c", "d"), latestHoursAgo = 1.0)
        // Same source count; latest/firstSeen also tie only if timestamps match —
        // story() offsets members by index, so both share the same instants.
        assertEquals(listOf("srv:a", "srv:b"), FeedRanking.rankGroupedStories(listOf(a, b)).map { it.id })
        assertEquals(listOf("srv:a", "srv:b"), FeedRanking.rankGroupedStories(listOf(b, a)).map { it.id })
    }
}
