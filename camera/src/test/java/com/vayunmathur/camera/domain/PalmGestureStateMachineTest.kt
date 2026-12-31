package com.vayunmathur.camera.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PalmGestureStateMachineTest {
    private fun openPalm(
        score: Float = 0.88f,
        x: Float = 0.5f,
        y: Float = 0.5f,
        palmPx: Float = 42f,
        handSize: Float = 0.30f,
        upright: Float = 0.95f,
        isOpenPalm: Boolean = true,
    ) = PalmObservation(
        score = score,
        centerX = x,
        centerY = y,
        palmPx = palmPx,
        handSize = handSize,
        upright = upright,
        isOpenPalm = isOpenPalm,
    )

    @Test
    fun triggersAtExactHalfSecondHoldAndAdvancesProgressSmoothly() {
        val sm = PalmGestureStateMachine()
        val palm = listOf(openPalm())

        val s0 = sm.onFrame(1_000L, palm)
        assertTrue(s0.detected)
        assertEquals(0f, s0.progress, 1e-4f)
        assertFalse(s0.triggered)

        val s1 = sm.onFrame(1_250L, palm)
        assertTrue(s1.detected)
        assertEquals(0.5f, s1.progress, 1e-4f)
        assertFalse(s1.triggered)

        val s2 = sm.onFrame(1_450L, palm)
        assertTrue(s2.detected)
        assertEquals(0.9f, s2.progress, 1e-4f)
        assertFalse(s2.triggered)

        val s3 = sm.onFrame(1_500L, palm)
        assertTrue(s3.detected)
        assertEquals(1f, s3.progress, 1e-4f)
        assertTrue(s3.triggered)
    }

    @Test
    fun toleratesBriefSingleFrameDropWithinGraceWindow() {
        val sm = PalmGestureStateMachine()
        val palm = listOf(openPalm())

        sm.onFrame(1_000L, palm)
        val mid = sm.onFrame(1_200L, palm)
        assertEquals(0.4f, mid.progress, 1e-4f)

        // Single missed frame 150 ms later (within DROP_GRACE_MS = 180 ms) keeps progress alive.
        val grace = sm.onFrame(1_350L, emptyList())
        assertTrue(grace.detected)
        assertEquals(0.4f, grace.progress, 1e-4f)
        assertFalse(grace.triggered)

        // Next hit 180 ms after lastHitMs (1_200 + 180 = 1_380) continues the same hold!
        val resumed = sm.onFrame(1_380L, palm)
        assertTrue(resumed.detected)
        assertEquals(0.76f, resumed.progress, 1e-4f)
        assertFalse(resumed.triggered)

        // Reaching 500 ms total triggers.
        val fired = sm.onFrame(1_500L, palm)
        assertTrue(fired.triggered)
    }

    @Test
    fun resetsHoldWhenDropExceedsGraceWindow() {
        val sm = PalmGestureStateMachine()
        val palm = listOf(openPalm())

        sm.onFrame(1_000L, palm)
        sm.onFrame(1_250L, palm)

        // 200 ms gap > 180 ms grace resets hold back to idle.
        val expired = sm.onFrame(1_450L, emptyList())
        assertFalse(expired.detected)
        assertEquals(0f, expired.progress, 1e-4f)
        assertFalse(expired.triggered)

        // Re-raising palm starts fresh from 0f.
        val fresh = sm.onFrame(1_600L, palm)
        assertTrue(fresh.detected)
        assertEquals(0f, fresh.progress, 1e-4f)
        assertFalse(fresh.triggered)
    }

    @Test
    fun rejectsNonOpenLowScoreTiltedAndTinyPalms() {
        val sm = PalmGestureStateMachine()
        assertFalse(sm.qualifies(openPalm(isOpenPalm = false)))
        assertFalse(sm.qualifies(openPalm(score = 0.50f)))
        assertFalse(sm.qualifies(openPalm(upright = 0.2f)))
        assertFalse(sm.qualifies(openPalm(palmPx = 8f)))

        val snap =
            sm.onFrame(
                1_000L,
                listOf(
                    openPalm(isOpenPalm = false),
                    openPalm(score = 0.50f),
                    openPalm(upright = 0.1f),
                ),
            )
        assertFalse(snap.detected)
        assertFalse(snap.triggered)
    }

    @Test
    fun largeSpatialJumpRestartsHold() {
        val sm = PalmGestureStateMachine()
        sm.onFrame(1_000L, listOf(openPalm(x = 0.2f, y = 0.5f, handSize = 0.20f)))
        sm.onFrame(1_250L, listOf(openPalm(x = 0.22f, y = 0.5f, handSize = 0.20f)))

        // Jump of 0.55 (> 1.0 * 0.20) is treated as a different hand position, restarting hold.
        val jumped = sm.onFrame(1_380L, listOf(openPalm(x = 0.77f, y = 0.5f, handSize = 0.20f)))
        assertTrue(jumped.detected)
        assertEquals(0f, jumped.progress, 1e-4f)
        assertFalse(jumped.triggered)
    }

    @Test
    fun suppressesDuringCooldownAndBusyThenResetsCleanlyAfterCapture() {
        val sm = PalmGestureStateMachine()
        val palm = listOf(openPalm())

        // First trigger at 1_500 ms.
        sm.onFrame(1_000L, palm)
        sm.onFrame(1_250L, palm)
        assertTrue(sm.onFrame(1_500L, palm).triggered)

        // Immediately after trigger, cooldown prevents double-triggering.
        val duringCooldown = sm.onFrame(1_700L, palm)
        assertFalse(duringCooldown.detected)
        assertEquals(0f, duringCooldown.progress, 1e-4f)
        assertFalse(duringCooldown.triggered)

        // While countdown/capture is active (`busy = true`), detection stays suppressed.
        val duringCountdown = sm.onFrame(4_000L, palm, busy = true)
        assertFalse(duringCountdown.detected)
        assertEquals(0f, duringCountdown.progress, 1e-4f)
        assertFalse(duringCountdown.triggered)

        // Once capture completes, state resets cleanly so a new 0.5 s hold can trigger immediately.
        sm.onCaptureCompleted()
        val nextStart = sm.onFrame(4_200L, palm, busy = false)
        assertTrue(nextStart.detected)
        assertEquals(0f, nextStart.progress, 1e-4f)
        sm.onFrame(4_450L, palm, busy = false)
        assertTrue(sm.onFrame(4_700L, palm, busy = false).triggered)
    }
}
