package com.vayunmathur.home.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Fixed-volume actuation decisions. Fixtures use the field TV's shape: a
 * 0..25 music stream reported at full (Matter 254), where a level the user
 * asks for can never be read back from the stream.
 */
class TvVolumePolicyTest {
    @Test
    fun variableVolumeUsesTheStream() {
        assertEquals(
            TvVolumeStrategy.STREAM_VOLUME,
            TvVolumePolicy.strategy(isVolumeFixed = false, cecAvailable = false),
        )
        assertEquals(
            TvVolumeStrategy.STREAM_VOLUME,
            TvVolumePolicy.strategy(isVolumeFixed = false, cecAvailable = true),
        )
    }

    @Test
    fun fixedVolumeWithCecStepsDownstream() {
        assertEquals(
            TvVolumeStrategy.CEC_STEPS,
            TvVolumePolicy.strategy(isVolumeFixed = true, cecAvailable = true),
        )
    }

    @Test
    fun fixedVolumeWithoutCecIsReadbackOnly() {
        assertEquals(
            TvVolumeStrategy.READBACK_ONLY,
            TvVolumePolicy.strategy(isVolumeFixed = true, cecAvailable = false),
        )
    }

    @Test
    fun cecStepsFollowTheStreamDistance() {
        // 254 -> 124 over a 0..25 stream is 25 -> 12, thirteen steps down.
        assertEquals(-10, TvVolumePolicy.cecSteps(254, 124, 25))
        // A one-stream-step move (about 10 Matter levels at max 25) is one step.
        assertEquals(1, TvVolumePolicy.cecSteps(124, 134, 25))
        assertEquals(-1, TvVolumePolicy.cecSteps(134, 124, 25))
        assertEquals(0, TvVolumePolicy.cecSteps(124, 124, 25))
    }

    @Test
    fun cecStepsAreBoundedAndNeverFlood() {
        for (current in listOf(0, 64, 124, 254)) {
            for (requested in listOf(0, 64, 124, 254)) {
                val steps = TvVolumePolicy.cecSteps(current, requested, 25)
                assertTrue(
                    kotlin.math.abs(steps) <= TvVolumePolicy.MAX_CEC_STEPS,
                    "current $current requested $requested -> $steps",
                )
                assertEquals(kotlin.math.abs(steps), TvVolumePolicy.cecStepCount(current, requested, 25))
            }
        }
        // Even a full-range jump on a fine-grained stream stays bounded.
        assertEquals(TvVolumePolicy.MAX_CEC_STEPS, TvVolumePolicy.cecSteps(0, 254, 100))
        assertEquals(-TvVolumePolicy.MAX_CEC_STEPS, TvVolumePolicy.cecSteps(254, 0, 100))
    }

    @Test
    fun cecStepsHandleAUselessStreamMax() {
        assertEquals(0, TvVolumePolicy.cecSteps(254, 0, 0))
        assertEquals(0, TvVolumePolicy.cecSteps(254, 0, -1))
        assertEquals(0, TvVolumePolicy.cecStepCount(254, 0, 0))
    }

    @Test
    fun streamMuteFallbackOnlyWhenTheReadBackDisagrees() {
        // Off requested but still sounding, on requested but still muted:
        // ADJUST_MUTE/ADJUST_UNMUTE did not take, so the CEC toggle fires.
        assertTrue(TvVolumePolicy.shouldFallbackToCecMute(requestedOn = false, mutedAfterStreamAttempt = false))
        assertTrue(TvVolumePolicy.shouldFallbackToCecMute(requestedOn = true, mutedAfterStreamAttempt = true))
        // The stream took the command: no CEC key, which would toggle the
        // downstream device away from the requested state.
        assertFalse(TvVolumePolicy.shouldFallbackToCecMute(requestedOn = true, mutedAfterStreamAttempt = false))
        assertFalse(TvVolumePolicy.shouldFallbackToCecMute(requestedOn = false, mutedAfterStreamAttempt = true))
    }

    @Test
    fun cecMuteOnlyWhenItMovesTowardTheRequest() {
        // Off while sounding, and on while muted: the toggle helps.
        assertTrue(TvVolumePolicy.shouldSendCecMute(requestedOn = false, currentlyMuted = false))
        assertTrue(TvVolumePolicy.shouldSendCecMute(requestedOn = true, currentlyMuted = true))
        // Already in the requested state: a toggle would flip it wrong.
        assertFalse(TvVolumePolicy.shouldSendCecMute(requestedOn = true, currentlyMuted = false))
        assertFalse(TvVolumePolicy.shouldSendCecMute(requestedOn = false, currentlyMuted = true))
    }
}
