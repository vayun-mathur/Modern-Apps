package com.vayunmathur.youpipe.intents

import com.vayunmathur.library.intents.youpipe.VideoHitData
import com.vayunmathur.youpipe.data.SubscriptionCategory
import com.vayunmathur.youpipe.data.SubscriptionVideo

/**
 * Pure provider-side shaping for the YouPipe assistant intents: every cap
 * the OpenAssistant audit requires is enforced here, in the target app,
 * before anything crosses the wire — list limits clamp to 1..[MAX_LIMIT],
 * titles truncate to [MAX_TITLE_CHARS], channel names to
 * [MAX_CHANNEL_CHARS]. No transcript, description, thumbnail or stream
 * field exists in the DTOs, so none can leak through shaping.
 */
object YouPipeAssistantShaping {
    const val MAX_LIMIT = 10
    const val DEFAULT_LIMIT = 5
    const val MAX_TITLE_CHARS = 120
    const val MAX_CHANNEL_CHARS = 80
    const val MAX_QUERY_CHARS = 200

    /** Clamps a requested limit into 1..[MAX_LIMIT]; non-positive means default. */
    fun clampLimit(limit: Int): Int = if (limit <= 0) DEFAULT_LIMIT else limit.coerceAtMost(MAX_LIMIT)

    /**
     * Latest subscription videos, newest first, capped. [query] filters
     * title/author substring (blank = no filter, truncated to
     * [MAX_QUERY_CHARS]); [category] restricts to subscriptions whose
     * category set contains it (case-insensitive). Reads only the local
     * cached feed — never triggers a refresh.
     */
    fun shapeLatestVideos(
        videos: List<SubscriptionVideo>,
        categories: List<SubscriptionCategory>,
        query: String?,
        category: String?,
        limit: Int,
    ): List<VideoHitData> {
        val needle = query.orEmpty().trim().take(MAX_QUERY_CHARS).lowercase()
        val wantedCategory = category.orEmpty().trim().takeIf { it.isNotBlank() }
        val idsInCategory = wantedCategory?.let { wanted ->
            categories.filter { it.category.equals(wanted, ignoreCase = true) }
                .map { it.subscriptionID }
                .toSet()
        }
        val filtered = videos.filter { video ->
            val inCategory = idsInCategory == null || video.channelID in idsInCategory
            val matches = needle.isEmpty() || video.name.lowercase().contains(needle) ||
                video.author.lowercase().contains(needle)
            inCategory && matches
        }
        return filtered.sortedByDescending { it.uploadDate }.take(clampLimit(limit)).map { video ->
            VideoHitData(
                videoId = video.id,
                title = video.name.take(MAX_TITLE_CHARS),
                channelName = video.author.take(MAX_CHANNEL_CHARS),
                publishedAtMillis = video.uploadDate.toEpochMilliseconds(),
                durationSec = video.duration.takeIf { d -> d > 0 },
            )
        }
    }
}
