package com.vayunmathur.tuner.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.tuner.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Honest feature-boundary and headless-silence E2E tests for `:tuner`.
 *
 * `:tuner` deliberately has:
 * - Fixed concert pitch (A4 = 440 Hz; no user-facing A4 calibration picker).
 * - No reference-tone generator / Play-Stop audio output.
 * - No metronome.
 * - No separate Settings screen.
 * - Instrument selection on the Chord tab only (Note pitch detection is instrument-agnostic).
 *
 * These tests assert those exact boundaries and verify honest silence/unavailable states on a
 * headless `-no-audio` emulator instead of looking for nonexistent controls or phantom shapes.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Before
    fun resetPrefsBefore() {
        TunerE2eHarness.resetInstrumentPref()
    }

    @After
    fun resetPrefsAfter() {
        TunerE2eHarness.resetInstrumentPref()
    }

    @Test
    fun noteTab_honestBoundaries_noToneGeneratorMetronomeSettingsOrInstrumentPicker() {
        TunerE2eHarness.launchMainActivity(grantPermissions = true)

        assertNotNull(
            "Note tab never appeared",
            TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.tab_note)),
        )
        assertNotNull(
            "Note tab must show honest listening/unavailable state",
            TunerE2eHarness.waitAnyText(TunerE2eHarness.noteIdleStates()),
        )

        // Note tab has no instrument picker, tone player, metronome, settings, or A4 calibration.
        assertNull(
            "InstrumentMenu must not appear on the Note tab",
            TunerE2eHarness.waitDescContains("Instrument:", TunerE2eHarness.ABSENCE_TIMEOUT_MS),
        )
        assertNull(
            "no Play reference-tone button exists",
            TunerE2eHarness.waitDesc("Play", TunerE2eHarness.ABSENCE_TIMEOUT_MS),
        )
        assertNull(
            "no Play reference tone label exists",
            TunerE2eHarness.waitText("Play reference tone", TunerE2eHarness.ABSENCE_TIMEOUT_MS),
        )
        assertNull(
            "no Metronome control exists",
            TunerE2eHarness.waitText("Metronome", TunerE2eHarness.ABSENCE_TIMEOUT_MS),
        )
        assertNull(
            "no Settings screen entry exists on Note tab",
            TunerE2eHarness.waitDesc("Settings", TunerE2eHarness.ABSENCE_TIMEOUT_MS),
        )
        assertNull(
            "must not fabricate an In tune verdict on silence",
            TunerE2eHarness.waitText(
                TunerE2eHarness.str(R.string.in_tune),
                TunerE2eHarness.ABSENCE_TIMEOUT_MS,
            ),
        )

        // If the headless emulator cannot open AudioRecord, Retry must be clickable without crashing.
        val unavailable = TunerE2eHarness.str(R.string.capture_unavailable)
        if (TunerE2eHarness.waitText(unavailable, TunerE2eHarness.ABSENCE_TIMEOUT_MS) != null) {
            TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.retry))
            assertNotNull(
                "Note tab should remain in a valid state after Retry",
                TunerE2eHarness.waitAnyText(TunerE2eHarness.noteIdleStates()),
            )
        }

        assertEquals(TunerE2eHarness.packageName, TunerE2eHarness.device.currentPackageName)
    }

    @Test
    fun chordTab_honestSilenceOrUnavailableState_noPhantomShapes_andReturnsToNoteTab() {
        TunerE2eHarness.launchMainActivity(grantPermissions = true)

        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.tab_chord))
        val observedState = TunerE2eHarness.waitAnyText(TunerE2eHarness.chordIdleStates())
        assertNotNull(
            "Chord tab must show honest prompt, not-listening, or capture-unavailable state",
            observedState,
        )

        // No Settings button exists on Chord tab either, and silence must not render phantom diagrams.
        assertNull(
            "no Settings entry exists on Chord tab",
            TunerE2eHarness.waitDesc("Settings", TunerE2eHarness.ABSENCE_TIMEOUT_MS),
        )
        assertNull(
            "must not render chord shapes heading on silence",
            TunerE2eHarness.waitText(
                TunerE2eHarness.str(R.string.shapes_heading),
                TunerE2eHarness.ABSENCE_TIMEOUT_MS,
            ),
        )
        assertNull(
            "must not render a fret diagram on silence",
            TunerE2eHarness.waitDesc(
                TunerE2eHarness.str(R.string.diagram_description),
                TunerE2eHarness.ABSENCE_TIMEOUT_MS,
            ),
        )

        if (observedState == TunerE2eHarness.str(R.string.capture_unavailable)) {
            TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.retry))
            assertNotNull(
                "Chord tab should remain in a valid state after Retry",
                TunerE2eHarness.waitAnyText(TunerE2eHarness.chordIdleStates()),
            )
        }

        // Return via the Note bottom-nav tab (pressing Back on a root sibling tab exits the app).
        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.tab_note))
        assertNotNull(
            "Note tab status never returned",
            TunerE2eHarness.waitAnyText(TunerE2eHarness.noteIdleStates()),
        )
        assertEquals(TunerE2eHarness.packageName, TunerE2eHarness.device.currentPackageName)
    }
}
