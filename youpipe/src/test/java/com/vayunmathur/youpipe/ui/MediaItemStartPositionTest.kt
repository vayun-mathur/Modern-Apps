package com.vayunmathur.youpipe.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression test for the phone player's media-item rebuilds: changing quality
 * or audio language re-runs the media-item effect, and the pre-fix effect
 * restarted playback at the stored history progress (`timeWatched`). That
 * value lags the live playhead (history is upserted every 5 s and only while
 * playing), so a rebuild seeked backwards — furthest after a seek made while
 * paused, which is never persisted until playback resumes. The first build
 * must still resume from history, and later builds must keep the playhead,
 * matching `TvPlayerMediaItemEffect`.
 */
class MediaItemStartPositionTest {

    @Test
    fun `first build starts at the stored resume point`() {
        assertEquals(
            30_000L,
            mediaItemStartPositionMs(started = false, resumePositionMs = 30_000L, currentPositionMs = 0L),
        )
    }

    @Test
    fun `rebuild keeps the live playhead instead of the stale resume point`() {
        // Paused seek to 90 s with history still at 30 s, then a quality change.
        assertEquals(
            90_000L,
            mediaItemStartPositionMs(started = true, resumePositionMs = 30_000L, currentPositionMs = 90_000L),
        )
        // Mid-playback rebuild, playhead between history upserts.
        assertEquals(
            47_300L,
            mediaItemStartPositionMs(started = true, resumePositionMs = 45_000L, currentPositionMs = 47_300L),
        )
    }

    @Test
    fun `negative positions clamp to zero`() {
        assertEquals(
            0L,
            mediaItemStartPositionMs(started = false, resumePositionMs = -1L, currentPositionMs = 5_000L),
        )
        assertEquals(
            0L,
            mediaItemStartPositionMs(started = true, resumePositionMs = 5_000L, currentPositionMs = -1L),
        )
    }
}
