package com.vayunmathur.news.intents

import com.vayunmathur.library.intents.news.NewsStoryData
import com.vayunmathur.library.intents.news.NewsStoryQuery
import com.vayunmathur.library.util.AssistantIntent

/**
 * Assistant tool: One story's summary and member headlines (`news_get_story`).
 * Validated and clamped provider-side in [NewsAssistantBackend].
 */
class GetStoryIntent :
    AssistantIntent<NewsStoryQuery, NewsStoryData>(
        NewsStoryQuery.serializer(),
        NewsStoryData.serializer(),
    ) {
    override suspend fun performCalculation(input: NewsStoryQuery): NewsStoryData =
        getStory(input, newsAssistantBackend(this))
}
