package com.vayunmathur.youpipe.network

import com.sun.net.httpserver.HttpServer
import com.vayunmathur.youpipe.domain.FramePicker
import com.vayunmathur.youpipe.domain.StoryboardFrameset
import com.vayunmathur.youpipe.domain.WatchFrameChoice
import kotlinx.coroutines.test.runTest
import java.net.InetSocketAddress
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DeArrowBrandingTest {
    @Test
    fun shard200MissingVideoIdReturnsNullWithZeroSecondRequest() =
        runTest {
            val videoIdString = "dQw4w9WgXcQ"
            val videoId = encodeVideoID(videoIdString)
            val expectedPath = "/sb/v1/branding/${deArrowShardPrefix(videoIdString)}.json"
            val requests = Collections.synchronizedList(mutableListOf<String>())
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                requests += exchange.requestURI.rawPath
                val body = """{"otherVideoId":{"thumbnails":[],"randomTime":0.0}}""".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            val prevStatic = DEARROW_STATIC
            DEARROW_STATIC = "http://127.0.0.1:${server.address.port}/sb/v1"
            try {
                assertNull(getDeArrowBranding(videoId))
                assertEquals(listOf(expectedPath), requests.toList())
            } finally {
                DEARROW_STATIC = prevStatic
                server.stop(0)
            }
        }

    @Test
    fun shard200MatchingVideoIdReturnsLocalYouTubeFrameWithSingleRequest() =
        runTest {
            val videoIdString = "dQw4w9WgXcQ"
            val videoId = encodeVideoID(videoIdString)
            val expectedPath = "/sb/v1/branding/${deArrowShardPrefix(videoIdString)}.json"
            val requests = Collections.synchronizedList(mutableListOf<String>())
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                requests += exchange.requestURI.rawPath
                val thumb = """{"timestamp":42.5,"original":false,"votes":3,"locked":false,"UUID":"u1"}"""
                val body =
                    """{"$videoIdString":{"thumbnails":[$thumb],"randomTime":10.0,"videoDuration":212.0}}"""
                        .toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            val prevStatic = DEARROW_STATIC
            DEARROW_STATIC = "http://127.0.0.1:${server.address.port}/sb/v1"
            try {
                val branding = assertNotNull(getDeArrowBranding(videoId))
                assertEquals(1, branding.thumbnails.size)
                assertEquals(42.5, branding.thumbnails.single().timestamp)
                // 42.5 / 212.0 = 0.200 < 0.375 -> hq1.jpg
                assertEquals(
                    "https://i.ytimg.com/vi/$videoIdString/hq1.jpg",
                    branding.trustedThumbnailUrl(videoId),
                )
                assertEquals(listOf(expectedPath), requests.toList())
            } finally {
                DEARROW_STATIC = prevStatic
                server.stop(0)
            }
        }

    @Test
    fun shard404ReturnsNullWithSingleRequest() =
        runTest {
            val videoIdString = "dQw4w9WgXcQ"
            val videoId = encodeVideoID(videoIdString)
            val expectedPath = "/sb/v1/branding/${deArrowShardPrefix(videoIdString)}.json"
            val requests = Collections.synchronizedList(mutableListOf<String>())
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                requests += exchange.requestURI.rawPath
                val body = "not found".toByteArray()
                exchange.sendResponseHeaders(404, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            val prevStatic = DEARROW_STATIC
            DEARROW_STATIC = "http://127.0.0.1:${server.address.port}/sb/v1"
            try {
                assertNull(getDeArrowBranding(videoId))
                assertEquals(listOf(expectedPath), requests.toList())
            } finally {
                DEARROW_STATIC = prevStatic
                server.stop(0)
            }
        }

    @Test
    fun deArrowBrandingFromShardReturnsNullWhenAbsent() {
        assertNull(deArrowBrandingFromShard("{}", "dQw4w9WgXcQ"))
    }

    @Test
    fun trustedThumbnailUrlKeepsOriginalWhenFlaggedOrDownvoted() {
        val videoId = encodeVideoID("dQw4w9WgXcQ")
        val originalBranding = DeArrowBranding(
            thumbnails = listOf(DeArrowThumbnail(timestamp = 50.0, original = true, votes = 10, locked = false, uuid = "u1")),
            randomTime = 0.0,
            videoDuration = 100.0,
        )
        assertNull(originalBranding.trustedThumbnailUrl(videoId))

        val downvotedUnlocked = DeArrowBranding(
            thumbnails = listOf(DeArrowThumbnail(timestamp = 50.0, original = false, votes = -1, locked = false, uuid = "u2")),
            randomTime = 0.0,
            videoDuration = 100.0,
        )
        assertNull(downvotedUnlocked.trustedThumbnailUrl(videoId))

        val downvotedLocked = DeArrowBranding(
            thumbnails = listOf(DeArrowThumbnail(timestamp = 50.0, original = false, votes = -1, locked = true, uuid = "u3")),
            randomTime = 0.0,
            videoDuration = 100.0,
        )
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hq2.jpg",
            downvotedLocked.trustedThumbnailUrl(videoId),
        )
    }

    @Test
    fun trustedThumbnailUrlMapsTimestampBucketsToHq1Hq2Hq3() {
        val idString = "dQw4w9WgXcQ"
        val videoId = encodeVideoID(idString)
        fun brandingAt(timestamp: Double, shardDuration: Double? = 100.0) = DeArrowBranding(
            thumbnails = listOf(DeArrowThumbnail(timestamp = timestamp, original = false, votes = 2, locked = false, uuid = "u1")),
            randomTime = 0.0,
            videoDuration = shardDuration,
        )

        assertEquals("https://i.ytimg.com/vi/$idString/hq1.jpg", brandingAt(0.0).trustedThumbnailUrl(videoId))
        assertEquals("https://i.ytimg.com/vi/$idString/hq1.jpg", brandingAt(37.4).trustedThumbnailUrl(videoId))
        assertEquals("https://i.ytimg.com/vi/$idString/hq2.jpg", brandingAt(37.5).trustedThumbnailUrl(videoId))
        assertEquals("https://i.ytimg.com/vi/$idString/hq2.jpg", brandingAt(50.0).trustedThumbnailUrl(videoId))
        assertEquals("https://i.ytimg.com/vi/$idString/hq2.jpg", brandingAt(62.5).trustedThumbnailUrl(videoId))
        assertEquals("https://i.ytimg.com/vi/$idString/hq3.jpg", brandingAt(62.6).trustedThumbnailUrl(videoId))
        assertEquals("https://i.ytimg.com/vi/$idString/hq3.jpg", brandingAt(95.0).trustedThumbnailUrl(videoId))

        // Unknown duration falls back to hq2.jpg; explicit duration overrides missing shard duration.
        val missingDuration = brandingAt(80.0, shardDuration = null)
        assertEquals("https://i.ytimg.com/vi/$idString/hq2.jpg", missingDuration.trustedThumbnailUrl(videoId))
        assertEquals(
            "https://i.ytimg.com/vi/$idString/hq3.jpg",
            missingDuration.trustedThumbnailUrl(videoId, durationSeconds = 100.0),
        )
    }

    @Test
    fun pickChapterPreviewNearSelectsClosestWithinWindow() {
        val previews = listOf(
            0 to "https://i.ytimg.com/vi/abc/ch0.jpg",
            40_000 to "https://i.ytimg.com/vi/abc/ch40.jpg",
            90_000 to "https://i.ytimg.com/vi/abc/ch90.jpg",
        )
        assertEquals(
            "https://i.ytimg.com/vi/abc/ch40.jpg",
            FramePicker.pickChapterPreviewNear(previews, targetTimestampMs = 45_000L),
        )
        assertNull(FramePicker.pickChapterPreviewNear(previews, targetTimestampMs = 65_000L))
    }

    @Test
    fun pickStoryboardCropChoosesHighestResAndComputesNonSquareGridBounds() {
        val lowRes = StoryboardFrameset(
            urls = listOf("https://i.ytimg.com/sb/abc/L1_M0.jpg"),
            frameWidth = 80,
            frameHeight = 45,
            totalCount = 40,
            durationPerFrameMs = 2_000,
            framesPerPageX = 10,
            framesPerPageY = 10,
        )
        val highRes = StoryboardFrameset(
            urls = listOf(
                "https://i.ytimg.com/sb/abc/L2_M0.jpg",
                "https://i.ytimg.com/sb/abc/L2_M1.jpg",
            ),
            frameWidth = 160,
            frameHeight = 90,
            totalCount = 40,
            durationPerFrameMs = 2_000,
            framesPerPageX = 5,
            framesPerPageY = 4,
        )
        // 42_500ms / 2_000ms = frame 21; framesPerSheet = 20 -> sheet 1, relative 1 -> row 0, col 1.
        val crop = assertNotNull(FramePicker.pickStoryboardCrop(listOf(lowRes, highRes), targetTimestampMs = 42_500L))
        assertEquals("https://i.ytimg.com/sb/abc/L2_M1.jpg", crop.sheetUrl)
        assertEquals(160, crop.left)
        assertEquals(0, crop.top)
        assertEquals(160, crop.width)
        assertEquals(90, crop.height)

        // Frame 6 on sheet 0: row = 6 / 5 = 1, col = 6 % 5 = 1 (verifies % framesPerPageX on non-square X != Y).
        val cropSheet0 = assertNotNull(FramePicker.pickStoryboardCrop(listOf(highRes), targetTimestampMs = 12_000L))
        assertEquals("https://i.ytimg.com/sb/abc/L2_M0.jpg", cropSheet0.sheetUrl)
        assertEquals(160, cropSheet0.left)
        assertEquals(90, cropSheet0.top)
    }

    @Test
    fun pickWatchFramePrioritizesChapterThenStoryboardThenHqFallback() {
        val storyboard = listOf(
            StoryboardFrameset(
                urls = listOf("https://i.ytimg.com/sb/dQw4w9WgXcQ/L2_M0.jpg"),
                frameWidth = 160,
                frameHeight = 90,
                totalCount = 25,
                durationPerFrameMs = 5_000,
                framesPerPageX = 5,
                framesPerPageY = 5,
            ),
        )
        val chapters = listOf(
            0 to "https://i.ytimg.com/vi/dQw4w9WgXcQ/ch0.jpg",
            40_000 to "https://i.ytimg.com/vi/dQw4w9WgXcQ/ch40.jpg",
        )

        // Near chapter wins.
        val chapterChoice = assertIs<WatchFrameChoice.DirectUrl>(
            FramePicker.pickWatchFrame("dQw4w9WgXcQ", 42_500L, 120.0, chapters, storyboard),
        )
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/ch40.jpg", chapterChoice.url)

        // Far from chapter, storyboard tile wins with hq3.jpg fallback (80 / 120 = 0.667 > 0.625).
        val sbChoice = assertIs<WatchFrameChoice.StoryboardTile>(
            FramePicker.pickWatchFrame("dQw4w9WgXcQ", 80_000L, 120.0, chapters, storyboard),
        )
        assertEquals("https://i.ytimg.com/sb/dQw4w9WgXcQ/L2_M0.jpg", sbChoice.crop.sheetUrl)
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq3.jpg", sbChoice.fallbackUrl)

        // No nearby chapter and no storyboard falls back cleanly to hq{1,2,3}.jpg.
        val fallbackChoice = assertIs<WatchFrameChoice.DirectUrl>(
            FramePicker.pickWatchFrame("dQw4w9WgXcQ", 80_000L, 120.0, chapters, emptyList()),
        )
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq3.jpg", fallbackChoice.url)
    }

    @Test
    fun storyboardFrameCacheKeyIsHashedAndDistinctPerCrop() {
        val videoId = encodeVideoID("dQw4w9WgXcQ")
        val cropA = assertNotNull(
            FramePicker.pickStoryboardCrop(
                listOf(
                    StoryboardFrameset(
                        urls = listOf("https://i.ytimg.com/sb/dQw4w9WgXcQ/L2_M0.jpg"),
                        frameWidth = 160,
                        frameHeight = 90,
                        totalCount = 25,
                        durationPerFrameMs = 5_000,
                        framesPerPageX = 5,
                        framesPerPageY = 5,
                    ),
                ),
                targetTimestampMs = 10_000L,
            ),
        )
        val cropB = cropA.copy(left = cropA.left + cropA.width)
        val keyA = storyboardFrameCacheKey(videoId, cropA)
        val keyB = storyboardFrameCacheKey(videoId, cropB)
        assertEquals(64, keyA.length)
        assertFalse(keyA.contains("dQw4w9WgXcQ"))
        assertNotEquals(keyA, keyB)
    }
}
