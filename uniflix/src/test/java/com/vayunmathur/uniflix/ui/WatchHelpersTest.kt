package com.vayunmathur.uniflix.ui

import com.vayunmathur.uniflix.domain.DrmInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Pure player helpers: time labels and sidecar subtitle MIME inference. */
class WatchHelpersTest {

    @Test
    fun formats_minutes_and_seconds() {
        assertEquals("0:00", formatWatchTime(0L))
        assertEquals("1:05", formatWatchTime(65_000L))
        assertEquals("12:34", formatWatchTime(754_000L))
    }

    @Test
    fun formats_hours_without_dropping_minutes() {
        assertEquals("1:02:03", formatWatchTime(3_723_000L))
    }

    @Test
    fun clamps_negative_positions() {
        assertEquals("0:00", formatWatchTime(-500L))
    }

    @Test
    fun infers_vtt_by_default() {
        assertEquals("text/vtt", subtitleMime("https://subs.example.com/sub/en.vtt"))
        assertEquals("text/vtt", subtitleMime("https://subs.example.com/sub/en.vtt?token=abc"))
        assertEquals("text/vtt", subtitleMime("https://subs.example.com/sub/en"))
    }

    @Test
    fun pins_adaptive_mime_from_url_suffix() {
        assertEquals("application/dash+xml", streamMimeType("https://cdn.example.com/movie.mpd"))
        assertEquals("application/dash+xml", streamMimeType("https://cdn.example.com/movie.MPD?token=abc"))
        assertEquals("application/x-mpegURL", streamMimeType("https://cdn.example.com/master.m3u8"))
        assertEquals("application/vnd.ms-sstr+xml", streamMimeType("https://cdn.example.com/movie.ism/manifest"))
    }

    @Test
    fun leaves_unknown_stream_mime_to_media3() {
        assertNull(streamMimeType("https://cdn.example.com/manifest?token=abc"))
        assertNull(streamMimeType("https://cdn.example.com/movie.mp4"))
    }

    @Test
    fun licence_headers_merge_media_then_licence_wins() {
        val drm = DrmInfo(
            licenseUrl = "https://lic.example/wv",
            headers = mapOf("authorization" to "Bearer licence", "X-Api-Key" to "k"),
        )
        val merged = licenseRequestHeaders(
            drm,
            mapOf("Authorization" to "Bearer media", "Cookie" to "sess=1", "X-Blank" to ""),
        )
        assertEquals(mapOf("Cookie" to "sess=1", "authorization" to "Bearer licence", "X-Api-Key" to "k"), merged)
    }

    @Test
    fun licence_headers_empty_without_drm() {
        assertEquals(emptyMap(), licenseRequestHeaders(null, mapOf("Cookie" to "sess=1")))
    }

    @Test
    fun playback_errors_distinguish_licence_from_stream() {
        val licence = playbackErrorText(6003, 401, isDrm = true)
        assertEquals(true, licence.contains("licence") && licence.contains("401"))
        val stream = playbackErrorText(2004, 403, isDrm = false)
        assertEquals(true, stream.contains("stream") && stream.contains("403"))
        assertEquals(true, playbackErrorText(2004, 503, isDrm = false).contains("503"))
        assertEquals(
            "This provider returned a stream format this player cannot read.",
            playbackErrorText(3004, null, isDrm = false),
        )
    }

    @Test
    fun infers_srt_and_ttml() {
        assertEquals("application/x-subrip", subtitleMime("https://subs.example.com/sub/en.srt"))
        assertEquals("application/ttml+xml", subtitleMime("https://subs.example.com/sub/en.ttml"))
    }
}
