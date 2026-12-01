package com.vayunmathur.tuner.domain

import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The display smoother, and specifically what it must not do across a note change.
 *
 * Cents are relative to the nearest note, so the smoothed state is only meaningful for the
 * note it was measured against. Before the fix the smoother keyed solely on the cents jump:
 * a previous note at +18 cents followed by a new note measured exactly in tune (a jump of
 * 18, inside the 20-cent snap threshold) displayed about +15.8 cents - band OUT - for the
 * new note, and stayed outside the in-tune band for roughly twenty frames while it decayed,
 * even though the detector had measured 0 cents on every one of those frames.
 */
class CentsSmootherTest {

    /** One Note-tab hop: 512 samples at 48 kHz, as the ViewModel feeds it. */
    private val hopSeconds = 512.0 / 48_000.0

    @Test
    fun aNewNoteDoesNotInheritThePreviousNotesDeviation() {
        val smoother = CentsSmoother()
        // Settle on A4 played 18 cents sharp.
        repeat(5) { smoother.update(69, 18.0, hopSeconds) }
        // The player moves to B4, measured exactly in tune. The display must say so at once:
        // this is a new note, not the old one drifting.
        assertEquals(0.0, smoother.update(71, 0.0, hopSeconds), 1e-9)
        assertEquals(TuningBand.IN_TUNE, bandFor(smoother.update(71, 0.0, hopSeconds)))
    }

    @Test
    fun aNewNoteAlsoStartsCleanWhenItsDeviationIsCloseToTheOldOne() {
        val smoother = CentsSmoother()
        repeat(5) { smoother.update(69, -14.0, hopSeconds) }
        // C5 at +6 cents: exactly 20 cents from the old reading, so the old strictly-greater
        // snap test would not fire either; a note change must return the measured value,
        // not a blend of two notes.
        assertEquals(6.0, smoother.update(72, 6.0, hopSeconds), 1e-9)
    }

    @Test
    fun theSameNoteStillSmoothsSmallJitter() {
        val smoother = CentsSmoother()
        assertEquals(18.0, smoother.update(69, 18.0, hopSeconds), 1e-9)
        // Same note, next frame measured in tune: one-pole glide, not a snap. This is the
        // behaviour the smoother exists for, and a note change must not be confused with it.
        val alpha = 1.0 - exp(-hopSeconds / 0.080)
        val expected = 18.0 + alpha * (0.0 - 18.0)
        val displayed = smoother.update(69, 0.0, hopSeconds)
        assertEquals(expected, displayed, 1e-9)
        assertTrue(displayed > 5.0, "same-note jitter was snapped instead of smoothed: $displayed")
    }

    @Test
    fun aLargeJumpOnTheSameNoteStillSnaps() {
        val smoother = CentsSmoother()
        repeat(3) { smoother.update(69, 2.0, hopSeconds) }
        assertEquals(30.0, smoother.update(69, 30.0, hopSeconds), 1e-9)
    }

    @Test
    fun resetForgetsTheNoteAsWellAsTheValue() {
        val smoother = CentsSmoother()
        repeat(5) { smoother.update(69, 18.0, hopSeconds) }
        smoother.reset()
        // After a reset the next reading is taken at face value, whichever note it is.
        assertEquals(0.0, smoother.update(69, 0.0, hopSeconds), 1e-9)
    }
}
