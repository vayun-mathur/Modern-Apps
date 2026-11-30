package com.vayunmathur.youpipe.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression test for the phone resume bars: persisted watch positions are
 * milliseconds and [VideoInfo] durations are seconds, so the fraction must
 * convert before dividing. The pre-fix phone call sites divided ms by
 * seconds directly (e.g. 30_000 ms into a 300 s video gave 100f, not 0.1f),
 * and the thumbnail bar then rendered fully watched.
 */
class WatchedPercentTest {

    @Test
    fun `milliseconds progress over seconds duration`() {
        assertEquals(0.1f, watchedPercent(progressMs = 30_000L, durationSeconds = 300L))
        assertEquals(0.5f, watchedPercent(progressMs = 60_000L, durationSeconds = 120L))
        assertEquals(0.0167f, watchedPercent(progressMs = 2_000L, durationSeconds = 120L), absoluteTolerance = 0.0001f)
    }

    @Test
    fun `unstarted and unknown duration show no bar`() {
        assertEquals(0f, watchedPercent(progressMs = 0L, durationSeconds = 300L))
        assertEquals(0f, watchedPercent(progressMs = -1L, durationSeconds = 300L))
        assertEquals(0f, watchedPercent(progressMs = 30_000L, durationSeconds = 0L))
        assertEquals(0f, watchedPercent(progressMs = 30_000L, durationSeconds = -5L))
    }

    @Test
    fun `position past the end clamps to complete`() {
        assertEquals(1f, watchedPercent(progressMs = 301_000L, durationSeconds = 300L))
        assertEquals(1f, watchedPercent(progressMs = 300_000L, durationSeconds = 300L))
    }
}
