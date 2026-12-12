package com.vayunmathur.news.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The server-feed cache cap must be story-aware: a flat newest-first
 * take(N) over the 2,500-article feed kept only the 500 newest rows,
 * cutting older members of the most-covered stories (live: largest
 * groupings collapsed to 7, 4, 3, 3, 2, California 4 stories -> 1,
 * Science 5 -> 0).
 */
class StoryFeedCapTest {
    private fun article(
        source: String,
        url: String,
        published: Long,
        story: String? = null,
        topics: List<String> = emptyList(),
    ) = FeedArticle(
        url = url,
        sourceId = source,
        title = "Story $url",
        publishedAtMillis = published,
        serverStoryId = story,
        topics = topics,
    )

    @Test fun capKeepsWholePopularStoryOverNewerSingletons() {
        val popular =
            listOf("bbc", "guardian", "npr", "cbc").mapIndexed { i, s ->
                article(s, "https://e/pop$i", published = 1_000L + i, story = "s-pop")
            }
        val newer = (0 until 10).map { article("bbc", "https://e/new$it", published = 9_000L + it) }
        val capped = StoryFeedCap.cap(popular + newer, limit = 8)
        assertEquals(8, capped.size)
        assertEquals(4, capped.count { it.serverStoryId == "s-pop" }, "whole popular story survives the cap")
    }

    @Test fun capUnderLimitReturnsEverything() {
        val arts = listOf(article("bbc", "https://e/a", 1L), article("dw", "https://e/b", 2L))
        assertEquals(arts, StoryFeedCap.cap(arts, limit = 10))
    }

    @Test fun topicTaggedGeneralistMatchesScienceAndTechnology() {
        val science =
            StoryGrouping
                .group(
                    listOf(article("bbc", "https://e/sci", 1L, topics = listOf("science"))),
                ).single()
        assertTrue(science.matchesFeedFilter(NewsCategory.SCIENCE, null))
        val tech =
            StoryGrouping
                .group(
                    listOf(article("bbc", "https://e/tech", 1L, topics = listOf("technology"))),
                ).single()
        assertTrue(tech.matchesFeedFilter(NewsCategory.TECHNOLOGY, null))
    }

    @Test fun geographicTabsFollowTheRepresentativeNotAnyMember() {
        // Live case: the Chelsea-Liverpool story's lead article is a
        // Spanish World-source live blog; a US-tagged member further
        // down must not file the story under US.
        val story =
            StoryGrouping
                .group(
                    listOf(
                        article("tn", "https://e/1", published = 1_000L, story = "s-che"),
                        article("talksport", "https://e/2", published = 2_000L, story = "s-che"),
                    ),
                ).single()
        assertTrue(story.matchesFeedFilter(NewsCategory.WORLD, null))
        assertEquals(false, story.matchesFeedFilter(NewsCategory.US, null))
    }
}
