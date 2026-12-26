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
 * Full smoke E2E test: launches `:tuner` with clean preferences and granted runtime permissions,
 * verifies the permission gate clears onto the Note tab, switches to the Chord tab (where the
 * instrument selector lives), and returns cleanly to the Note tab.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
    @Before
    fun resetPrefsBefore() {
        TunerE2eHarness.resetInstrumentPref()
    }

    @After
    fun resetPrefsAfter() {
        TunerE2eHarness.resetInstrumentPref()
    }

    @Test
    fun launch_grantsPermissions_showsNoteAndChordTabs() {
        TunerE2eHarness.launchMainActivity(grantPermissions = true)

        assertNull(
            "permission gate is showing; grants did not clear it",
            TunerE2eHarness.waitText(
                TunerE2eHarness.PERMISSION_GATE_TITLE,
                TunerE2eHarness.GATE_TIMEOUT_MS,
            ),
        )
        assertNotNull(
            "note tab never appeared; the app may have crashed on launch",
            TunerE2eHarness.waitText(TunerE2eHarness.str(R.string.tab_note)),
        )
        assertNotNull(
            "idle tuning meter never appeared on Note tab",
            TunerE2eHarness.waitDesc(TunerE2eHarness.str(R.string.meter_description_idle)),
        )
        assertNotNull(
            "Note tab never settled on a valid listening/unavailable state",
            TunerE2eHarness.waitAnyText(TunerE2eHarness.noteIdleStates()),
        )
        assertNull(
            "InstrumentMenu must not appear on the Note tab",
            TunerE2eHarness.waitDescContains("Instrument:", TunerE2eHarness.ABSENCE_TIMEOUT_MS),
        )

        // Core interaction: Note -> Chord -> Note. Handles both silence ("Play a chord")
        // and headless-emulator capture unavailability ("The microphone could not be opened").
        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.tab_chord))
        assertNotNull(
            "Chord tab never settled on a valid prompt/unavailable state",
            TunerE2eHarness.waitAnyText(TunerE2eHarness.chordIdleStates()),
        )
        assertNotNull(
            "InstrumentMenu with default Guitar never appeared on Chord tab",
            TunerE2eHarness.waitDesc(
                TunerE2eHarness.str(
                    R.string.instrument_selector_description,
                    TunerE2eHarness.str(R.string.instrument_guitar),
                ),
            ),
        )

        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.tab_note))
        assertNotNull(
            "Note tab status never returned after switching from Chord",
            TunerE2eHarness.waitAnyText(TunerE2eHarness.noteIdleStates()),
        )
        assertEquals(TunerE2eHarness.packageName, TunerE2eHarness.device.currentPackageName)
    }
}
