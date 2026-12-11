package com.vayunmathur.news.intents

import com.vayunmathur.library.intents.news.NewsHeadlineData
import com.vayunmathur.library.intents.news.NewsTopQuery
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.serialization.builtins.ListSerializer

/**
 * Assistant tool: Feed-ranked top stories of the cached feed (`news_top_stories`).
 * Validated and clamped provider-side in [NewsAssistantBackend].
 */
class TopStoriesIntent :
    AssistantIntent<NewsTopQuery, List<NewsHeadlineData>>(
        NewsTopQuery.serializer(),
        ListSerializer(NewsHeadlineData.serializer()),
    ) {
    override suspend fun performCalculation(input: NewsTopQuery): List<NewsHeadlineData> =
        topStories(input, newsAssistantBackend(this))
}
