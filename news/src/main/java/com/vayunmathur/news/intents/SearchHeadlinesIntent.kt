package com.vayunmathur.news.intents

import com.vayunmathur.library.intents.news.NewsHeadlineData
import com.vayunmathur.library.intents.news.NewsSearchQuery
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.serialization.builtins.ListSerializer

/**
 * Assistant tool: Search cached headlines by text (`news_search_headlines`).
 * Validated and clamped provider-side in [NewsAssistantBackend].
 */
class SearchHeadlinesIntent :
    AssistantIntent<NewsSearchQuery, List<NewsHeadlineData>>(
        NewsSearchQuery.serializer(),
        ListSerializer(NewsHeadlineData.serializer()),
    ) {
    override suspend fun performCalculation(input: NewsSearchQuery): List<NewsHeadlineData> =
        searchHeadlines(input, newsAssistantBackend(this))
}
