package com.vayunmathur.camera.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests for [MotionClipTiming]: playback timing equals captured timing. */
class MotionClipTimingTest {

    private fun stamps(startNs: Long, intervalsNs: List<Long>): List<Long> {
        val out = mutableListOf(startNs)
        for (interval in intervalsNs) out.add(out.last() + interval)
        return out
    }

    @Test fun uniformFramesPlayOverCapturedSpanPlusOneInterval() {
        // 24 frames at a steady 125 ms (8 fps) over 2.875 s.
        val timing = MotionClipTiming.fromTimestamps(
            stamps(1_000_000_000L, List(23) { 125_000_000L })
        )!!
        assertEquals(0L, timing.ptsUs.first())
        assertEquals(2_875_000L, timing.ptsUs.last())
        assertEquals(3_000_000L, timing.durationUs, "duration is span plus one interval")
        assertEquals(8, timing.frameRate)
    }

    @Test fun irregularDeliveryKeepsEachFramesCapturedOffset() {
        // Bursts and gaps in analysis delivery stay bursts and gaps:
        // no uniform re-stamping over an averaged, rounded rate.
        val timing = MotionClipTiming.fromTimestamps(
            stamps(5_000L, listOf(10_000_000L, 400_000_000L, 20_000_000L, 570_000_000L))
        )!!
        assertEquals(listOf(0L, 10_000L, 410_000L, 430_000L, 1_000_000L), timing.ptsUs)
        assertEquals(1_250_000L, timing.durationUs)
    }

    @Test fun slowAnalysisRateIsNotClampedUpToFiveFps() {
        // Four frames over 3 s (~1.3 fps as delivered): the old clamp
        // to >=5 fps played this span in under a second. Per-frame
        // stamps keep the full 3 s (plus one interval).
        val timing = MotionClipTiming.fromTimestamps(
            stamps(0L, listOf(1_000_000_000L, 1_000_000_000L, 1_000_000_000L))
        )!!
        assertEquals(4_000_000L, timing.durationUs)
        assertEquals(1, timing.frameRate)
    }

    @Test fun fastRateIsNotClampedDownToThirtyFps() {
        // 40 fps capture (25 ms intervals): the old clamp to <=30 fps
        // stretched 1 s of capture over ~1.33 s of playback.
        val timing = MotionClipTiming.fromTimestamps(
            stamps(0L, List(40) { 25_000_000L })
        )!!
        assertEquals(1_025_000L, timing.durationUs)
        assertEquals(40, timing.frameRate)
    }

    @Test fun nonMonotonicSampleNeverMovesPtsBackwards() {
        val timing = MotionClipTiming.fromTimestamps(
            listOf(1_000_000_000L, 1_500_000_000L, 1_200_000_000L, 2_000_000_000L)
        )!!
        assertEquals(listOf(0L, 500_000L, 500_000L, 1_000_000L), timing.ptsUs)
        assertTrue(timing.durationUs > timing.ptsUs.last())
    }

    @Test fun untimeableInputsReturnNull() {
        assertNull(MotionClipTiming.fromTimestamps(emptyList()))
        assertNull(MotionClipTiming.fromTimestamps(listOf(42L)))
        assertNull(MotionClipTiming.fromTimestamps(listOf(42L, 42L)))
    }
}
