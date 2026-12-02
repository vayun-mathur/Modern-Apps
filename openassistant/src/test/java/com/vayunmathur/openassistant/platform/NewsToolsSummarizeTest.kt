package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.intents.news.NewsArticleExcerptData
import com.vayunmathur.library.intents.news.NewsHeadlineData
import com.vayunmathur.library.intents.news.NewsStoryData
import com.vayunmathur.library.intents.news.NewsStoryMemberData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Host summarizers for the news tools re-clamp every field before it reaches the model. */
class NewsToolsSummarizeTest {

    @Test fun headlinesCapCountAndFields() {
        val list = (1..15).map { i ->
            NewsHeadlineData(
                storyId = "srv:$i", url = "https://e/$i", title = "T".repeat(300),
                sourceCount = 2, oneLiner = "L".repeat(300),
            )
        }
        val out = summarizeNewsHeadlines(list)
        assertEquals(10, out.lines().size)
        assertTrue(out.lines().all { it.length <= 500 })
        assertEquals("No headlines found", summarizeNewsHeadlines(emptyList()))
    }

    @Test fun storyCapsMembersAndOneLiner() {
        val data = NewsStoryData(
            storyId = "srv:S", title = "T".repeat(300), oneLiner = "L".repeat(400),
            members = (1..12).map { NewsStoryMemberData("M".repeat(300), "BBC", 1L, "https://e/$it") },
        )
        val out = summarizeNewsStory(data)
        // header (title + one-liner) + 8 member lines
        assertEquals(10, out.lines().size)
        assertEquals("No story found for story_id=x", summarizeNewsStory(NewsStoryData(storyId = "x")))
    }

    @Test fun articleCapsExcerptAndShowsNextOffset() {
        val data = NewsArticleExcerptData(
            title = "T".repeat(300), excerpt = "a".repeat(5_000), nextOffset = 3_000,
        )
        val out = summarizeNewsArticle(data)
        assertTrue(out.contains("a".repeat(3_000)))
        assertTrue(!out.contains("a".repeat(3_001)))
        assertTrue(out.contains("offset=3000"))
        assertEquals("Article unavailable", summarizeNewsArticle(NewsArticleExcerptData()))
    }

    @Test fun newsToolsAreRegistered() {
        val names = com.vayunmathur.openassistant.domain.ASSISTANT_TOOL_SPECS.map { it.name }
        assertTrue(
            names.containsAll(
                listOf("news_search_headlines", "news_top_stories", "news_get_story", "news_read_article"),
            ),
        )
    }
}
