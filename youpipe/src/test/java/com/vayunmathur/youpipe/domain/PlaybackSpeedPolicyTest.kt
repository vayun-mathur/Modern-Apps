package com.vayunmathur.youpipe.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackSpeedPolicyTest {

    @Test
    fun snapRoundsToFixedZeroPointZeroFiveIntervals() {
        assertEquals(1.0f, PlaybackSpeedPolicy.snap(1.0f))
        assertEquals(1.05f, PlaybackSpeedPolicy.snap(1.03f))
        assertEquals(1.0f, PlaybackSpeedPolicy.snap(1.02f))
        assertEquals(1.25f, PlaybackSpeedPolicy.snap(1.24f))
        assertEquals(1.3f, PlaybackSpeedPolicy.snap(1.29f))
        assertEquals(0.25f, PlaybackSpeedPolicy.snap(0.1f))
        assertEquals(2.0f, PlaybackSpeedPolicy.snap(3.5f))
        assertEquals(1.0f, PlaybackSpeedPolicy.snap(Float.NaN))
    }

    @Test
    fun stepMovesByZeroPointZeroFiveAndClamps() {
        assertEquals(1.05f, PlaybackSpeedPolicy.step(1.0f, +1))
        assertEquals(0.95f, PlaybackSpeedPolicy.step(1.0f, -1))
        assertEquals(0.25f, PlaybackSpeedPolicy.step(0.25f, -1))
        assertEquals(2.0f, PlaybackSpeedPolicy.step(2.0f, +1))
        assertEquals(1.2f, PlaybackSpeedPolicy.step(1.15f, +1))
    }

    @Test
    fun normalPitchIsAlwaysOne() {
        assertEquals(1.0f, PlaybackSpeedPolicy.NORMAL_PITCH)
        assertEquals(34, PlaybackSpeedPolicy.SLIDER_STEPS)
    }
}
