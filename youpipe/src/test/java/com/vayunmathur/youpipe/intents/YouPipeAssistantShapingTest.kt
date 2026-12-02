package com.vayunmathur.youpipe.intents

import com.vayunmathur.youpipe.data.SubscriptionCategory
import com.vayunmathur.youpipe.data.SubscriptionVideo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Pins the provider-side caps of the YouPipe assistant intents: list limits
 * clamp to 10, titles to 120 chars, channel names to 80 chars, and latest
 * videos come back newest-first with metadata only.
 */
class YouPipeAssistantShapingTest {

    private fun video(id: Long, title: String, author: String, channelId: Long, epochSec: Long) =
        SubscriptionVideo(
            id = id,
            name = title,
            duration = 60,
            views = 3,
            uploadDate = Instant.fromEpochSeconds(epochSec),
            thumbnailURL = "http://x/thumb",
            author = author,
            channelID = channelId,
        )

    @Test
    fun clampLimitPinsDefaultAndHardMax() {
        assertEquals(YouPipeAssistantShaping.DEFAULT_LIMIT, YouPipeAssistantShaping.clampLimit(0))
        assertEquals(YouPipeAssistantShaping.DEFAULT_LIMIT, YouPipeAssistantShaping.clampLimit(-3))
        assertEquals(1, YouPipeAssistantShaping.clampLimit(1))
        assertEquals(10, YouPipeAssistantShaping.clampLimit(10))
        assertEquals(10, YouPipeAssistantShaping.clampLimit(99))
    }

    @Test
    fun latestVideosAreNewestFirstCappedAndTruncated() {
        val videos = (1..15).map {
            video(it.toLong(), "T".repeat(200) + it, "A".repeat(200), 1, 1_700_000_000L + it)
        }
        val shaped = YouPipeAssistantShaping.shapeLatestVideos(videos, emptyList(), null, null, limit = 99)
        assertEquals(10, shaped.size)
        assertEquals(15L, shaped.first().videoId)
        assertEquals(1_700_000_015_000L, shaped.first().publishedAtMillis)
        assertEquals(60L, shaped.first().durationSec)
        assertTrue(shaped.all { it.title.length <= 120 }, shaped.toString())
        assertTrue(shaped.all { it.channelName.length <= 80 }, shaped.toString())
    }

    @Test
    fun latestVideosFilterByQueryAndCategory() {
        val videos = listOf(
            video(1, "Kotlin Tips", "DevChan", 1, 100),
            video(2, "Cooking Show", "FoodChan", 2, 200),
            video(3, "kotlin advanced", "OtherChan", 2, 300),
        )
        val categories = listOf(
            SubscriptionCategory(subscriptionID = 1, category = "Tech"),
            SubscriptionCategory(subscriptionID = 2, category = "Food"),
        )
        val byQuery = YouPipeAssistantShaping.shapeLatestVideos(videos, categories, "KOTLIN", null, 10)
        assertEquals(listOf(3L, 1L), byQuery.map { it.videoId })
        val byCategory = YouPipeAssistantShaping.shapeLatestVideos(videos, categories, null, "tech", 10)
        assertEquals(listOf(1L), byCategory.map { it.videoId })
        val both = YouPipeAssistantShaping.shapeLatestVideos(videos, categories, "kotlin", "Food", 10)
        assertEquals(listOf(3L), both.map { it.videoId })
        assertEquals(
            emptyList(),
            YouPipeAssistantShaping.shapeLatestVideos(videos, categories, "zzz", null, 10),
        )
    }

    @Test
    fun latestVideosBlankQueryAndCategoryMatchAllAndZeroDurationIsNull() {
        val videos = listOf(
            SubscriptionVideo(
                id = 7, name = "Live", duration = 0, views = 0,
                uploadDate = Instant.fromEpochSeconds(50), thumbnailURL = "",
                author = "Chan", channelID = 1,
            ),
        )
        val shaped = YouPipeAssistantShaping.shapeLatestVideos(videos, emptyList(), "  ", " ", 5)
        assertEquals(1, shaped.size)
        assertEquals(null, shaped.single().durationSec)
    }
}
