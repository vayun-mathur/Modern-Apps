package com.vayunmathur.news.data

import com.vayunmathur.news.domain.ArticleBlock
import com.vayunmathur.news.domain.ExtractedArticle
import com.vayunmathur.news.domain.FeedArticle
import com.vayunmathur.news.domain.SourceCatalog
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

internal fun FeedArticle.toCachedArticle(
    fetchedAtMillis: Long,
    bookmarked: Boolean,
): CachedArticle =
    CachedArticle(
        url = url,
        sourceId = sourceId,
        title = title,
        publishedAtMillis = publishedAtMillis,
        imageUrl = imageUrl,
        keywords = if (keywords.isEmpty()) "" else keywords.joinToString(","),
        fetchedAtMillis = fetchedAtMillis,
        bookmarked = bookmarked,
        storyId = serverStoryId,
        storyOneLiner = storyOneLiner,
        storyTitle = serverStoryTitle,
        topics = if (topics.isEmpty()) "" else topics.joinToString(","),
        storyIndependent = storyIndependentSources,
        language = language,
    )

internal fun CachedArticle.toFeedArticle(): FeedArticle =
    FeedArticle(
        url = url,
        sourceId = sourceId,
        title = title,
        publishedAtMillis = publishedAtMillis,
        imageUrl = imageUrl,
        keywords = splitNonEmptyCsv(keywords),
        language = language ?: SourceCatalog.byId(sourceId)?.language,
        serverStoryId = storyId,
        storyOneLiner = storyOneLiner,
        serverStoryTitle = storyTitle,
        topics = splitNonEmptyCsv(topics),
        storyIndependentSources = storyIndependent,
    )

private fun splitNonEmptyCsv(raw: String): List<String> {
    if (raw.isEmpty()) return emptyList()
    if (',' !in raw) {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty()) emptyList() else listOf(trimmed)
    }
    val out = ArrayList<String>(4)
    var start = 0
    val len = raw.length
    while (start <= len) {
        val end = raw.indexOf(',', start).let { if (it < 0) len else it }
        val part = raw.substring(start, end).trim()
        if (part.isNotEmpty()) out.add(part)
        if (end == len) break
        start = end + 1
    }
    return out
}

internal fun ExtractedArticle.toCached(json: Json): CachedBody =
    CachedBody(
        url = url,
        title = title,
        byline = byline,
        publishedAtMillis = publishedAtMillis,
        heroImageUrl = heroImageUrl,
        blocksJson = json.encodeToString(ListSerializer(ArticleBlock.serializer()), blocks),
        fetchedAtMillis = System.currentTimeMillis(),
    )

internal fun CachedBody.toExtracted(json: Json): ExtractedArticle =
    ExtractedArticle(
        url = url,
        title = title,
        byline = byline,
        publishedAtMillis = publishedAtMillis,
        heroImageUrl = heroImageUrl,
        blocks =
            runCatching {
                json.decodeFromString(ListSerializer(ArticleBlock.serializer()), blocksJson)
            }.getOrDefault(emptyList()),
    )
