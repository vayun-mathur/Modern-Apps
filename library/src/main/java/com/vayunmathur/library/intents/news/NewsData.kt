package com.vayunmathur.library.intents.news

import kotlinx.serialization.Serializable

/**
 * Shared wire DTOs for news's cross-app assistant intents
 * ([com.vayunmathur.library.util.AssistantIntent]): `SearchHeadlinesIntent`,
 * `TopStoriesIntent`, `GetStoryIntent` and `ReadArticleIntent` in
 * `com.vayunmathur.news.intents`, answered only for a co-signed caller behind
 * `com.vayunmathur.news.permissions.ACCESS_NEWS`.
 *
 * Thin and UI-free by design: category is the `NewsCategory` enum name
 * (`WORLD`, `US`, `TECHNOLOGY`, `SCIENCE`, `LOCAL`) as a plain string so this
 * package never depends on the news app's own types. Every field has a default
 * so older/newer callers can omit fields without breaking decode (library
 * DTO-compat rule). Caps named here are enforced provider-side in news's
 * `intents/` backend, not merely described to the model.
 */

/** Search cached headlines by [query] text; [category] optionally narrows by enum name. */
@Serializable
data class NewsSearchQuery(
    val query: String = "",
    val category: String? = null,
    val limit: Int = 5,
)

/** Top stories of the cached feed, feed-ranked; [category] optionally narrows by enum name. */
@Serializable
data class NewsTopQuery(
    val category: String? = null,
    val limit: Int = 5,
)

/** One story by [storyId] (a `Story.id` from a prior search/top result, or its raw server id). */
@Serializable
data class NewsStoryQuery(
    val storyId: String = "",
)

/** One 3,000-char page of an article body, starting at character [offset]. */
@Serializable
data class NewsArticleQuery(
    val url: String = "",
    val offset: Int = 0,
)

/**
 * One headline as the assistant sees it: a whole story (never a raw feed dump).
 * Provider caps: [title] ≤ 160 chars, [oneLiner] ≤ 200 chars when present.
 */
@Serializable
data class NewsHeadlineData(
    val storyId: String = "",
    val url: String = "",
    val title: String = "",
    val sourceName: String = "",
    val sourceCount: Int = 1,
    val publishedAtMillis: Long = 0L,
    val oneLiner: String? = null,
)

/** One member headline inside a [NewsStoryData]. Provider cap: [title] ≤ 160 chars. */
@Serializable
data class NewsStoryMemberData(
    val title: String = "",
    val sourceName: String = "",
    val publishedAtMillis: Long = 0L,
    val url: String = "",
)

/**
 * One story's coverage summary. Provider caps: [oneLiner] ≤ 300 chars,
 * [members] ≤ 8 headlines.
 */
@Serializable
data class NewsStoryData(
    val storyId: String = "",
    val title: String = "",
    val oneLiner: String? = null,
    val members: List<NewsStoryMemberData> = emptyList(),
)

/**
 * One page of extracted article text. Provider caps: [excerpt] ≤ 3,000 chars;
 * [nextOffset] is the offset to pass back for the next page, or null at the end.
 * The whole body never crosses in one result.
 */
@Serializable
data class NewsArticleExcerptData(
    val title: String = "",
    val byline: String? = null,
    val excerpt: String = "",
    val nextOffset: Int? = null,
)
