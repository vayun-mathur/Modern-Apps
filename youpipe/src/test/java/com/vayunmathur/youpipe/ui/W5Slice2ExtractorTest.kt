package com.vayunmathur.youpipe.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith

/**
 * Slice 2/3 (w5): pure video-ID / URL / branding helpers in util/Extractor.kt
 * (A-L root slice). Robolectric: URL helpers go through androidx.core Uri.
 */
@RunWith(AndroidJUnit4::class)
class W5Slice2ExtractorTest {

    @Test
    fun videoId_encodesAndDecodesRoundTrip() {
        val id = 123456789012345L
        val encoded = com.vayunmathur.youpipe.network.decodeVideoID(id)
        assertEquals(id, com.vayunmathur.youpipe.network.encodeVideoID(encoded))
    }

    @Test
    fun videoUrl_roundTripsThroughId() {
        val id = 987654321L
        val url = com.vayunmathur.youpipe.network.videoIDtoURL(id)
        assertTrue(url.startsWith("https://www.youtube.com/watch?v="), url)
        assertEquals(id, com.vayunmathur.youpipe.network.videoURLtoID(url))
    }

    @Test
    fun parseSharedVideoId_findsAllUrlShapes() {
        // 11-char id "dQw4w9WgXcQ" style
        val id11 = "dQw4w9WgXcQJ"
        val expected = com.vayunmathur.youpipe.network.encodeVideoID(id11)
        assertEquals(expected, com.vayunmathur.youpipe.network.parseSharedVideoId("https://www.youtube.com/watch?v=$id11"))
        assertEquals(expected, com.vayunmathur.youpipe.network.parseSharedVideoId("https://youtu.be/$id11"))
        assertEquals(expected, com.vayunmathur.youpipe.network.parseSharedVideoId("check this https://www.youtube.com/shorts/$id11 wow"))
        assertEquals(expected, com.vayunmathur.youpipe.network.parseSharedVideoId("https://www.youtube.com/embed/$id11"))
        assertNull(com.vayunmathur.youpipe.network.parseSharedVideoId("no link here"))
        assertNull(com.vayunmathur.youpipe.network.parseSharedVideoId("https://www.youtube.com/watch?v=short"))
    }

    @Test
    fun channelUrls_handleAndIdShapes() {
        assertEquals(
            "https://www.youtube.com/@SomeChannel",
            com.vayunmathur.youpipe.network.channelIDtoURL("@SomeChannel"),
        )
        assertEquals(
            "https://www.youtube.com/channel/UC12345",
            com.vayunmathur.youpipe.network.channelIDtoURL("UC12345"),
        )
        assertEquals("UC12345", com.vayunmathur.youpipe.network.channelURLtoID("https://www.youtube.com/channel/UC12345"))
    }

    @Test
    fun sponsorSegment_startEndMillis() {
        val seg = com.vayunmathur.youpipe.domain.AiSegment("sponsor", 12500, 67250, 0.9f)
        assertEquals(12_500L, seg.start)
        assertEquals(67_250L, seg.end)
    }


}
