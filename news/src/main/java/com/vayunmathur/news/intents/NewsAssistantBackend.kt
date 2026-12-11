package com.vayunmathur.news.intents

import android.content.Context
import com.vayunmathur.library.intents.news.NewsArticleExcerptData
import com.vayunmathur.library.intents.news.NewsArticleQuery
import com.vayunmathur.library.intents.news.NewsHeadlineData
import com.vayunmathur.library.intents.news.NewsSearchQuery
import com.vayunmathur.library.intents.news.NewsStoryData
import com.vayunmathur.library.intents.news.NewsStoryMemberData
import com.vayunmathur.library.intents.news.NewsStoryQuery
import com.vayunmathur.library.intents.news.NewsTopQuery
import com.vayunmathur.library.log.Log
import com.vayunmathur.news.data.CachedArticle
import com.vayunmathur.news.data.NewsPrefs
import com.vayunmathur.news.data.NewsRepository
import com.vayunmathur.news.data.toFeedArticle
import com.vayunmathur.news.domain.ArticleBlock
import com.vayunmathur.news.domain.ExtractedArticle
import com.vayunmathur.news.domain.FeedRanking
import com.vayunmathur.news.domain.NewsCategory
import com.vayunmathur.news.domain.SitemapParser
import com.vayunmathur.news.domain.SourceCatalog
import com.vayunmathur.news.domain.Story
import com.vayunmathur.news.domain.StoryGrouping
import com.vayunmathur.news.domain.orderedBySearchHits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.io.IOException

private const val TAG = "NewsAssistantBackend"
internal const val DEFAULT_NEWS_LIMIT = 5
internal const val MAX_NEWS_LIMIT = 10
internal const val MAX_QUERY_CHARS = 200
internal const val MAX_STORY_ID_CHARS = 256
internal const val MAX_URL_CHARS = 2_048
internal const val MAX_HEADLINE_TITLE_CHARS = 160
internal const val MAX_HEADLINE_ONE_LINER_CHARS = 200
internal const val MAX_STORY_ONE_LINER_CHARS = 300
internal const val MAX_STORY_MEMBERS = 8
internal const val MAX_ARTICLE_EXCERPT_CHARS = 3_000

/**
 * Repository seam behind the news assistant intents. Production delegates to
 * [NewsRepository] (Room cache only — no intent ever triggers a feed refresh);
 * tests install a fake so provider logic (clamping, filtering, paging) is
 * asserted without Room or the network. Article bodies go through
 * [NewsRepository.articleBody], which serves the cached body first and only
 * then fetches that one article, exactly like the reader.
 */
internal interface NewsAssistantBackend {
    suspend fun search(query: String): List<CachedArticle>

    suspend fun cachedArticles(): List<CachedArticle>

    suspend fun articleBody(url: String): ExtractedArticle

    suspend fun localLocation(): String?
}

internal class RealNewsAssistantBackend(
    context: Context,
) : NewsAssistantBackend {
    private val appContext = context.applicationContext
    private val repo: NewsRepository get() = NewsRepository.get(appContext)

    override suspend fun search(query: String): List<CachedArticle> = repo.search(query)

    override suspend fun cachedArticles(): List<CachedArticle> = repo.articles.first()

    override suspend fun articleBody(url: String): ExtractedArticle = repo.articleBody(url)

    override suspend fun localLocation(): String? =
        safeBackendCall("localLocation") { NewsPrefs(appContext).localLocation.first() }
}

private suspend inline fun <T> safeBackendCall(
    operation: String,
    block: suspend () -> T,
): T? =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        Log.error(TAG, "Assistant backend $operation failed", e)
        null
    } catch (e: IllegalStateException) {
        Log.error(TAG, "Assistant backend $operation failed", e)
        null
    } catch (e: IllegalArgumentException) {
        Log.error(TAG, "Assistant backend $operation failed", e)
        null
    }

/** Test seam, mirroring the `overrideForTest` singletons elsewhere in this repo. */
internal var newsAssistantBackendForTest: NewsAssistantBackend? = null

internal fun newsAssistantBackend(context: Context): NewsAssistantBackend =
    newsAssistantBackendForTest ?: RealNewsAssistantBackend(context)

/** Validated category from its enum name; null when absent or unknown (caller decides). */
internal fun parseNewsCategory(raw: String?): NewsCategory? {
    val name = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return NewsCategory.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
}

private fun clampLimit(limit: Int): Int = if (limit <= 0) DEFAULT_NEWS_LIMIT else limit.coerceAtMost(MAX_NEWS_LIMIT)

private fun Story.toHeadline(): NewsHeadlineData =
    NewsHeadlineData(
        storyId = id,
        url = representative.url,
        title = title.take(MAX_HEADLINE_TITLE_CHARS),
        sourceName = SourceCatalog.byId(representative.sourceId)?.name ?: representative.sourceId,
        sourceCount = sourceCount,
        publishedAtMillis = latestMillis,
        oneLiner = oneLiner?.take(MAX_HEADLINE_ONE_LINER_CHARS),
    )

internal suspend fun searchHeadlines(
    input: NewsSearchQuery,
    backend: NewsAssistantBackend,
): List<NewsHeadlineData> {
    val query = input.query.trim().take(MAX_QUERY_CHARS)
    if (query.isEmpty()) return emptyList()
    val category =
        input.category?.let { raw ->
            parseNewsCategory(raw) ?: return emptyList()
        }
    val hits = safeBackendCall("search") { backend.search(query) }.orEmpty()
    if (hits.isEmpty()) return emptyList()
    val all = safeBackendCall("cachedArticles") { backend.cachedArticles() }.orEmpty()
    val stories =
        StoryGrouping
            .group(all.map { it.toFeedArticle() })
            .orderedBySearchHits(hits.map { it.url })
    val location =
        if (category == NewsCategory.LOCAL) {
            safeBackendCall("localLocation") { backend.localLocation() }
        } else {
            null
        }
    return stories
        .filter { category == null || it.matchesFeedFilter(category, location) }
        .take(clampLimit(input.limit))
        .map { it.toHeadline() }
}

internal suspend fun topStories(
    input: NewsTopQuery,
    backend: NewsAssistantBackend,
): List<NewsHeadlineData> {
    val category =
        input.category?.let { raw ->
            parseNewsCategory(raw) ?: return emptyList()
        }
    val all = safeBackendCall("cachedArticles") { backend.cachedArticles() }.orEmpty()
    if (all.isEmpty()) return emptyList()
    val location =
        if (category == NewsCategory.LOCAL) {
            safeBackendCall("localLocation") { backend.localLocation() }
        } else {
            null
        }
    val grouped =
        StoryGrouping
            .group(all.map { it.toFeedArticle() })
            .filter { category == null || it.matchesFeedFilter(category, location) }
    return FeedRanking
        .rankGroupedStories(grouped)
        .take(clampLimit(input.limit))
        .map { it.toHeadline() }
}

internal suspend fun getStory(
    input: NewsStoryQuery,
    backend: NewsAssistantBackend,
): NewsStoryData {
    val wanted = input.storyId.trim().take(MAX_STORY_ID_CHARS)
    if (wanted.isEmpty()) return NewsStoryData()
    val all = safeBackendCall("cachedArticles") { backend.cachedArticles() }.orEmpty()
    val story =
        StoryGrouping
            .group(all.map { it.toFeedArticle() })
            .firstOrNull { it.id == wanted || it.serverStoryId == wanted }
            ?: return NewsStoryData(storyId = wanted)
    return NewsStoryData(
        storyId = story.id,
        title = story.title.take(MAX_HEADLINE_TITLE_CHARS),
        oneLiner = story.oneLiner?.take(MAX_STORY_ONE_LINER_CHARS),
        members =
            story.articles.take(MAX_STORY_MEMBERS).map { article ->
                NewsStoryMemberData(
                    title = article.title.take(MAX_HEADLINE_TITLE_CHARS),
                    sourceName = SourceCatalog.byId(article.sourceId)?.name ?: article.sourceId,
                    publishedAtMillis = article.publishedAtMillis,
                    url = article.url,
                )
            },
    )
}

internal suspend fun readArticle(
    input: NewsArticleQuery,
    backend: NewsAssistantBackend,
): NewsArticleExcerptData {
    val url = input.url.trim()
    if (!isValidArticleUrl(url)) return NewsArticleExcerptData()
    val extracted =
        safeBackendCall("articleBody") { backend.articleBody(url) }
            ?: return NewsArticleExcerptData(title = "", excerpt = "")
    return articleExcerpt(extracted, input.offset)
}

private fun isValidArticleUrl(url: String): Boolean {
    if (url.isEmpty() || url.length > MAX_URL_CHARS) return false
    return SitemapParser.isHttpUrl(url) && url.none { it.isISOControl() }
}

/** Pure paging over one extracted article: joined block text, one capped page. */
internal fun articleExcerpt(
    extracted: ExtractedArticle,
    offset: Int,
): NewsArticleExcerptData {
    val text =
        extracted.blocks
            .joinToString("\n\n") { block ->
                when (block) {
                    is ArticleBlock.Paragraph -> block.text
                    is ArticleBlock.Heading -> block.text
                    is ArticleBlock.Image -> ""
                }
            }.trim()
    val from = offset.coerceAtLeast(0).coerceAtMost(text.length)
    val excerpt = text.drop(from).take(MAX_ARTICLE_EXCERPT_CHARS)
    val next = (from + excerpt.length).takeIf { it < text.length }
    return NewsArticleExcerptData(
        title = extracted.title.take(MAX_HEADLINE_TITLE_CHARS),
        byline = extracted.byline,
        excerpt = excerpt,
        nextOffset = next,
    )
}
