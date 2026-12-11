package com.vayunmathur.news.intents

import com.vayunmathur.library.intents.news.NewsArticleQuery
import com.vayunmathur.library.intents.news.NewsSearchQuery
import com.vayunmathur.library.intents.news.NewsStoryQuery
import com.vayunmathur.library.intents.news.NewsTopQuery
import com.vayunmathur.news.data.CachedArticle
import com.vayunmathur.news.domain.ArticleBlock
import com.vayunmathur.news.domain.ExtractedArticle
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Provider-side caps for the news assistant intents, over a fake backend (no Room/network). */
class NewsAssistantBackendTest {
    private fun article(
        url: String,
        sourceId: String = "bbc",
        title: String = "Title $url",
        published: Long = 1_000L,
        storyId: String? = null,
        oneLiner: String? = null,
        storyTitle: String? = null,
    ) = CachedArticle(
        url = url,
        sourceId = sourceId,
        title = title,
        publishedAtMillis = published,
        storyId = storyId,
        storyOneLiner = oneLiner,
        storyTitle = storyTitle,
    )

    private class FakeBackend(
        private val all: List<CachedArticle>,
        private val hits: List<CachedArticle> = all,
        private val body: ExtractedArticle = ExtractedArticle(url = "", title = ""),
    ) : NewsAssistantBackend {
        override suspend fun search(query: String): List<CachedArticle> = hits

        override suspend fun cachedArticles(): List<CachedArticle> = all

        override suspend fun articleBody(url: String): ExtractedArticle = body.copy(url = url)

        override suspend fun localLocation(): String? = null
    }

    @Test fun searchClampsLimitAndTruncatesFields() =
        runBlocking {
            val longTitle = "T".repeat(300)
            val longLiner = "L".repeat(300)
            val all =
                (1..15).map { i ->
                    article("https://e/$i", title = longTitle, storyId = "s$i", oneLiner = longLiner)
                }
            val out = searchHeadlines(NewsSearchQuery("x", limit = 99), FakeBackend(all))
            assertEquals(MAX_NEWS_LIMIT, out.size)
            assertTrue(out.all { it.title.length <= MAX_HEADLINE_TITLE_CHARS })
            assertTrue(out.all { (it.oneLiner?.length ?: 0) <= MAX_HEADLINE_ONE_LINER_CHARS })
        }

    @Test fun searchDefaultsAndRejectsBlankOrBadCategory() =
        runBlocking {
            val all = listOf(article("https://e/1"))
            assertTrue(searchHeadlines(NewsSearchQuery("  "), FakeBackend(all)).isEmpty())
            assertTrue(searchHeadlines(NewsSearchQuery("x", category = "NOPE"), FakeBackend(all)).isEmpty())
            assertEquals(1, searchHeadlines(NewsSearchQuery("x", limit = 0), FakeBackend(all)).size)
        }

    @Test fun topStoriesFeedRankedAndCategoryFiltered() =
        runBlocking {
            // Story A: 2 sources (bbc+guardian, WORLD). Story B: 1 tech source, newer.
            val all =
                listOf(
                    article("https://e/a1", "bbc", published = 100, storyId = "A"),
                    article("https://e/a2", "guardian", published = 90, storyId = "A"),
                    article("https://e/b1", "techcrunch", published = 999, storyId = "B"),
                )
            val top = topStories(NewsTopQuery(limit = 10), FakeBackend(all))
            assertEquals(listOf("srv:A", "srv:B"), top.map { it.storyId })
            val tech = topStories(NewsTopQuery(category = "TECHNOLOGY", limit = 10), FakeBackend(all))
            assertEquals(listOf("srv:B"), tech.map { it.storyId })
            assertTrue(topStories(NewsTopQuery(category = "BAD"), FakeBackend(all)).isEmpty())
        }

    @Test fun getStoryCapsMembersAndOneLiner() =
        runBlocking {
            val members =
                (1..12).map { i ->
                    article("https://e/m$i", published = i.toLong(), storyId = "S", oneLiner = "L".repeat(400))
                }
            val out = getStory(NewsStoryQuery("S"), FakeBackend(members))
            assertEquals("srv:S", out.storyId)
            assertEquals(MAX_STORY_MEMBERS, out.members.size)
            assertTrue((out.oneLiner?.length ?: 0) <= MAX_STORY_ONE_LINER_CHARS)
            // Raw server id and srv:-prefixed id both resolve; unknown id is an empty story.
            assertEquals(MAX_STORY_MEMBERS, getStory(NewsStoryQuery("srv:S"), FakeBackend(members)).members.size)
            assertTrue(getStory(NewsStoryQuery("missing"), FakeBackend(members)).members.isEmpty())
        }

    @Test fun readArticlePagesByOffsetAndNeverReturnsWholeBody() =
        runBlocking {
            val text = "a".repeat(7_000)
            val body =
                ExtractedArticle(
                    url = "https://e/a",
                    title = "T".repeat(300),
                    blocks = listOf(ArticleBlock.Paragraph(text)),
                )
            val backend = FakeBackend(emptyList(), body = body)
            val page1 = readArticle(NewsArticleQuery("https://e/a", offset = 0), backend)
            assertEquals(MAX_ARTICLE_EXCERPT_CHARS, page1.excerpt.length)
            assertEquals(MAX_ARTICLE_EXCERPT_CHARS, page1.nextOffset)
            assertTrue(page1.title.length <= MAX_HEADLINE_TITLE_CHARS)
            val page2 = readArticle(NewsArticleQuery("https://e/a", offset = page1.nextOffset!!), backend)
            assertEquals(MAX_ARTICLE_EXCERPT_CHARS, page2.excerpt.length)
            assertEquals(2 * MAX_ARTICLE_EXCERPT_CHARS, page2.nextOffset)
            val page3 = readArticle(NewsArticleQuery("https://e/a", offset = page2.nextOffset!!), backend)
            assertEquals(1_000, page3.excerpt.length)
            assertNull(page3.nextOffset)
            // Negative / past-end offsets clamp instead of throwing.
            assertEquals(page1.excerpt, readArticle(NewsArticleQuery("https://e/a", offset = -5), backend).excerpt)
            assertEquals("", readArticle(NewsArticleQuery("https://e/a", offset = 99_999), backend).excerpt)
            assertTrue(readArticle(NewsArticleQuery("  "), backend).excerpt.isEmpty())
        }

    @Test fun readArticleRejectsNonHttpUrls() =
        runBlocking {
            val body =
                ExtractedArticle(
                    url = "https://e/a",
                    title = "Secret",
                    blocks = listOf(ArticleBlock.Paragraph("Sensitive body")),
                )
            val backend = FakeBackend(emptyList(), body = body)
            assertEquals("", readArticle(NewsArticleQuery("file:///etc/passwd"), backend).excerpt)
            assertEquals("", readArticle(NewsArticleQuery("javascript:alert(1)"), backend).excerpt)
            assertEquals("", readArticle(NewsArticleQuery("https://e/a\r\nX-Inject: 1"), backend).excerpt)
        }

    @Test fun articleExcerptJoinsBlocksInOrder() {
        val body =
            ExtractedArticle(
                url = "https://e/a",
                title = "Head",
                blocks =
                    listOf(
                        ArticleBlock.Heading("Intro"),
                        ArticleBlock.Paragraph("Body text"),
                        ArticleBlock.Image("https://e/img"),
                    ),
            )
        val out = articleExcerpt(body, 0)
        assertEquals("Intro\n\nBody text", out.excerpt)
        assertNull(out.nextOffset)
    }
}
