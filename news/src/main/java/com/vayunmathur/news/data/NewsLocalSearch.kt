package com.vayunmathur.news.data

import com.vayunmathur.news.domain.NewsSearch
import com.vayunmathur.news.domain.SourceCatalog

private val SEARCH_WHITESPACE_REGEX = Regex("\\s+")

/**
 * On-device search over the local corpus: scans [inMemoryArticles] directly
 * (~5 ms for ~30k loaded articles) when provided, else queries [dao] via
 * `searchStubHits` + `articlesForSources`, and always queries `CachedBody`
 * for downloaded body hits.
 */
internal suspend fun searchLocalCorpus(
    dao: NewsDao,
    query: String,
    inMemoryArticles: Collection<CachedArticle>?,
    maxBindParams: Int,
): List<CachedArticle> {
    val terms =
        query
            .trim()
            .lowercase()
            .split(SEARCH_WHITESPACE_REGEX)
            .filter { it.length >= 2 }
    if (terms.isEmpty()) return emptyList()
    val stubsByUrl = LinkedHashMap<String, CachedArticle>()
    val bodyHits = mutableSetOf<String>()
    val matchingSourceIds =
        SourceCatalog.searchableSources
            .filter { (_, lowerName, lowerId) ->
                terms.any { lowerName.contains(it) || lowerId.contains(it) }
            }.map { it.first }
    for (term in terms) {
        bodyHits += dao.bodyHitUrls(term)
    }
    if (!inMemoryArticles.isNullOrEmpty()) {
        val matchingSourceIdSet = if (matchingSourceIds.isEmpty()) emptySet() else matchingSourceIds.toHashSet()
        for (article in inMemoryArticles) {
            val matched =
                article.sourceId in matchingSourceIdSet ||
                    terms.any { term ->
                        val titleHit = article.title.contains(term, ignoreCase = true)
                        val kwHit =
                            article.keywords.isNotEmpty() &&
                                article.keywords.contains(term, ignoreCase = true)
                        titleHit || kwHit
                    }
            if (matched) {
                stubsByUrl[article.url] = article
            }
        }
    } else {
        for (term in terms) {
            dao.searchStubHits(term).forEach { stubsByUrl[it.url] = it }
        }
        if (matchingSourceIds.isNotEmpty()) {
            matchingSourceIds.chunked(maxBindParams).forEach { chunk ->
                dao.articlesForSources(chunk).forEach { stubsByUrl[it.url] = it }
            }
        }
    }
    val missingBodyUrls = bodyHits.filter { it !in stubsByUrl }
    if (missingBodyUrls.isNotEmpty()) {
        missingBodyUrls.chunked(maxBindParams).forEach { chunk ->
            dao.articlesByUrls(chunk).forEach { stubsByUrl[it.url] = it }
        }
    }
    val candidates =
        stubsByUrl.values.map { article ->
            NewsSearch.Candidate(
                article = article.toFeedArticle(),
                sourceName = SourceCatalog.byId(article.sourceId)?.name ?: article.sourceId,
                bodyHit = article.url in bodyHits,
            )
        }
    val rankedUrls = NewsSearch.rank(query, candidates).map { it.url }
    val byUrl = stubsByUrl.toMap()
    return rankedUrls.mapNotNull { byUrl[it] }
}
