package com.vayunmathur.youpipe.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YouTubeRangeChunkingTest {
    @Test
    fun parseContentLengthFromUrl_handlesPresentMissingAndInvalid() {
        val base = "https://rr1---sn-abc.googlevideo.com/videoplayback"
        assertEquals(
            5_767_168L,
            YouTubeRangeChunking.parseContentLengthFromUrl("$base?itag=137&clen=5767168&expire=9999999999"),
        )
        assertEquals(
            1024L,
            YouTubeRangeChunking.parseContentLengthFromUrl("$base?CLEN=1024#frag"),
        )
        assertNull(YouTubeRangeChunking.parseContentLengthFromUrl("$base?itag=137&expire=9999999999"))
        assertNull(YouTubeRangeChunking.parseContentLengthFromUrl(base))
        assertNull(YouTubeRangeChunking.parseContentLengthFromUrl("$base?clen=notanumber"))
        assertNull(YouTubeRangeChunking.parseContentLengthFromUrl("$base?clen="))
        assertNull(YouTubeRangeChunking.parseContentLengthFromUrl("$base?clen=0"))
        assertNull(YouTubeRangeChunking.parseContentLengthFromUrl("$base?clen=-42"))
    }

    @Test
    fun isGoogleVideoUrl_matchesValidHostsAndRejectsOthers() {
        assertTrue(
            YouTubeRangeChunking.isGoogleVideoUrl(
                "https://rr2---sn-4g5ednsd.googlevideo.com/videoplayback?itag=140",
            ),
        )
        assertTrue(YouTubeRangeChunking.isGoogleVideoUrl("http://googlevideo.com/videoplayback"))
        assertTrue(YouTubeRangeChunking.isGoogleVideoUrl("https://RR1.GOOGLEVIDEO.COM:443/videoplayback"))

        assertFalse(YouTubeRangeChunking.isGoogleVideoUrl("https://evil-googlevideo.com/videoplayback"))
        assertFalse(YouTubeRangeChunking.isGoogleVideoUrl("https://example.com/?url=rr1.googlevideo.com"))
        assertFalse(YouTubeRangeChunking.isGoogleVideoUrl("file:///googlevideo.com/video.mp4"))
        assertFalse(YouTubeRangeChunking.isGoogleVideoUrl("sabr://abc123?v=137"))
        assertFalse(YouTubeRangeChunking.isGoogleVideoUrl(""))
    }

    @Test
    fun isLiveStreamUrl_detectsLiveParamsAndManifests() {
        assertTrue(
            YouTubeRangeChunking.isLiveStreamUrl(
                "https://rr1---sn-a.googlevideo.com/videoplayback?live=1&itag=95",
            ),
        )
        assertTrue(
            YouTubeRangeChunking.isLiveStreamUrl(
                "https://rr1---sn-a.googlevideo.com/videoplayback?source=yt_live_broadcast&itag=95",
            ),
        )
        assertTrue(
            YouTubeRangeChunking.isLiveStreamUrl(
                "https://manifest.googlevideo.com/api/manifest/hls_playlist/foo.m3u8",
            ),
        )
        assertFalse(
            YouTubeRangeChunking.isLiveStreamUrl(
                "https://rr1---sn-a.googlevideo.com/videoplayback?itag=137&clen=5767168",
            ),
        )
    }

    @Test
    fun planChunks_splitsIntoBoundedTwoMiBChunksAndClampsFinalEnd() {
        assertEquals(emptyList(), YouTubeRangeChunking.planChunks(0L))
        assertEquals(emptyList(), YouTubeRangeChunking.planChunks(-10L))

        val twoMiB = 2L * 1024L * 1024L
        val fiveAndHalfMiB = (5L * 1024L * 1024L) + (512L * 1024L)
        val chunks = YouTubeRangeChunking.planChunks(fiveAndHalfMiB)

        assertEquals(3, chunks.size)
        assertEquals(ByteRangeChunk(0, 0L, twoMiB - 1L), chunks[0])
        assertEquals(ByteRangeChunk(1, twoMiB, 2L * twoMiB - 1L), chunks[1])
        assertEquals(ByteRangeChunk(2, 2L * twoMiB, fiveAndHalfMiB - 1L), chunks[2])
        assertEquals(fiveAndHalfMiB, chunks.sumOf { it.length })

        val exactMultiple = YouTubeRangeChunking.planChunks(2L * twoMiB)
        assertEquals(2, exactMultiple.size)
        assertEquals(2L * twoMiB - 1L, exactMultiple.last().endInclusive)

        val tiny = YouTubeRangeChunking.planChunks(1L)
        assertEquals(listOf(ByteRangeChunk(0, 0L, 0L)), tiny)
    }

    @Test
    fun withRangeParam_replacesExistingRangeWithoutDuplicating() {
        val noQuery = "https://rr1.googlevideo.com/videoplayback"
        assertEquals(
            "$noQuery?range=0-2097151",
            YouTubeRangeChunking.withRangeParam(noQuery, 0L, 2_097_151L),
        )

        val withParams = "https://rr1.googlevideo.com/videoplayback?itag=137&clen=5767168"
        assertEquals(
            "$withParams&range=2097152-4194303",
            YouTubeRangeChunking.withRangeParam(withParams, 2_097_152L, 4_194_303L),
        )

        val staleRange =
            "https://rr1.googlevideo.com/videoplayback?range=0-100&itag=137&RANGE=200-300&clen=5767168#tail"
        assertEquals(
            "https://rr1.googlevideo.com/videoplayback?itag=137&clen=5767168&range=4194304-5767167#tail",
            YouTubeRangeChunking.withRangeParam(staleRange, 4_194_304L, 5_767_167L),
        )

        val onlyRange = "https://rr1.googlevideo.com/videoplayback?range=0-100"
        assertEquals(
            "https://rr1.googlevideo.com/videoplayback?range=50-99",
            YouTubeRangeChunking.withRangeParam(onlyRange, 50L, 99L),
        )
    }

    @Test
    fun buildChunkRequest_usesRangeParamForGoogleVideoAndHeaderForOtherHosts() {
        val chunk = ByteRangeChunk(index = 1, start = 2_097_152L, endInclusive = 4_194_303L)

        val ytReq =
            YouTubeRangeChunking.buildChunkRequest(
                "https://rr3---sn-xyz.googlevideo.com/videoplayback?itag=137&range=0-10",
                chunk,
            )
        assertTrue(ytReq.usesRangeQueryParam)
        assertEquals(emptyMap(), ytReq.headers)
        assertEquals(
            "https://rr3---sn-xyz.googlevideo.com/videoplayback?itag=137&range=2097152-4194303",
            ytReq.url,
        )

        val otherReq = YouTubeRangeChunking.buildChunkRequest("https://cdn.example.com/video.mp4", chunk)
        assertFalse(otherReq.usesRangeQueryParam)
        assertEquals("https://cdn.example.com/video.mp4", otherReq.url)
        assertEquals(mapOf("Range" to "bytes=2097152-4194303"), otherReq.headers)
    }

    @Test
    fun retryPolicy_classifiesTransientStatusesAndComputesBackoff() {
        assertTrue(YouTubeRangeChunking.isTransientHttpStatus(429))
        assertTrue(YouTubeRangeChunking.isTransientHttpStatus(408))
        assertTrue(YouTubeRangeChunking.isTransientHttpStatus(500))
        assertTrue(YouTubeRangeChunking.isTransientHttpStatus(503))

        assertFalse(YouTubeRangeChunking.isTransientHttpStatus(403))
        assertFalse(YouTubeRangeChunking.isTransientHttpStatus(404))
        assertFalse(YouTubeRangeChunking.isTransientHttpStatus(410))
        assertFalse(YouTubeRangeChunking.isTransientHttpStatus(200))

        assertEquals(300L, YouTubeRangeChunking.backoffDelayMs(retryIndex = 0, jitterFraction = 0.0))
        assertEquals(900L, YouTubeRangeChunking.backoffDelayMs(retryIndex = 1, jitterFraction = 0.0))
        assertEquals(360L, YouTubeRangeChunking.backoffDelayMs(retryIndex = 0, jitterFraction = 1.0))
        assertEquals(1_080L, YouTubeRangeChunking.backoffDelayMs(retryIndex = 1, jitterFraction = 1.0))
    }
}
