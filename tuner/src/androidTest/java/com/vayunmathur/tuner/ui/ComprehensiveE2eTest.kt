package com.vayunmathur.tuner.ui

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.tuner.R
import com.vayunmathur.tuner.data.TunerPrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive end-to-end journeys for `:tuner`:
 * - Full `InstrumentMenu` cycling across every bundled catalog instrument (Guitar, Ukulele, Piano)
 *   with `TunerPrefs` DataStore persistence verified across fresh Activity relaunches.
 * - `TunerPrefs` corruption recovery on cold launch.
 * - Route-backed Note <-> Chord tab navigation, non-swiping tab host verification, and state
 *   preservation across tab switches and background/foreground resume.
 * - Orientation change (configuration handling) preserving active tab and selected instrument.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    @Before
    fun resetPrefsBefore() {
        TunerE2eHarness.resetInstrumentPref()
    }

    @After
    fun restoreStateAfter() {
        TunerE2eHarness.resetInstrumentPref()
        TunerE2eHarness.grantAllRequestedPermissions()
        runCatching {
            TunerE2eHarness.device.setOrientationNatural()
            TunerE2eHarness.device.unfreezeRotation()
        }
    }

    @Test
    fun instrumentMenu_cyclesAllCatalogInstruments_andPersistsAcrossRelaunch() {
        TunerE2eHarness.launchMainActivity(grantPermissions = true)

        // InstrumentMenu lives exclusively on the Chord tab.
        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.tab_chord))
        val guitarName = TunerE2eHarness.str(R.string.instrument_guitar)
        val ukuleleName = TunerE2eHarness.str(R.string.instrument_ukulele)
        val pianoName = TunerE2eHarness.str(R.string.instrument_piano)

        val guitarDesc = TunerE2eHarness.str(R.string.instrument_selector_description, guitarName)
        val ukuleleDesc = TunerE2eHarness.str(R.string.instrument_selector_description, ukuleleName)
        val pianoDesc = TunerE2eHarness.str(R.string.instrument_selector_description, pianoName)

        assertNotNull("default Guitar selector missing", TunerE2eHarness.waitDesc(guitarDesc))

        // Open menu and verify all three bundled instruments appear, then pick Ukulele.
        TunerE2eHarness.clickDesc(guitarDesc)
        assertNotNull("Guitar menu item missing", TunerE2eHarness.waitText(guitarName))
        assertNotNull("Ukulele menu item missing", TunerE2eHarness.waitText(ukuleleName))
        assertNotNull("Piano menu item missing", TunerE2eHarness.waitText(pianoName))
        TunerE2eHarness.clickText(ukuleleName)
        assertNotNull("selector did not update to Ukulele", TunerE2eHarness.waitDesc(ukuleleDesc))

        // Relaunch fresh Activity to prove DataStore cold-start hydration restores Ukulele.
        TunerE2eHarness.launchMainActivity(grantPermissions = true)
        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.tab_chord))
        assertNotNull("Ukulele did not persist across relaunch", TunerE2eHarness.waitDesc(ukuleleDesc))
        assertEquals("ukulele-gcea", TunerE2eHarness.readInstrumentPrefAwait())

        // Switch to Piano and verify persistence across relaunch.
        TunerE2eHarness.clickDesc(ukuleleDesc)
        TunerE2eHarness.clickText(pianoName)
        assertNotNull("selector did not update to Piano", TunerE2eHarness.waitDesc(pianoDesc))

        TunerE2eHarness.launchMainActivity(grantPermissions = true)
        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.tab_chord))
        assertNotNull("Piano did not persist across relaunch", TunerE2eHarness.waitDesc(pianoDesc))
        assertEquals("piano", TunerE2eHarness.readInstrumentPrefAwait())

        // Switch back to Guitar and verify persistence.
        TunerE2eHarness.clickDesc(pianoDesc)
        TunerE2eHarness.clickText(guitarName)
        assertNotNull("selector did not return to Guitar", TunerE2eHarness.waitDesc(guitarDesc))
        assertEquals(TunerPrefs.DEFAULT_INSTRUMENT_ID, TunerE2eHarness.readInstrumentPrefAwait())
        assertEquals(TunerE2eHarness.packageName, TunerE2eHarness.device.currentPackageName)
    }

    @Test
    fun corruptInstrumentPref_recoversToDefaultGuitarOnColdLaunch() {
        TunerE2eHarness.seedInstrumentPref("corrupt-unknown-banjo-tuning")
        TunerE2eHarness.launchMainActivity(grantPermissions = true)

        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.tab_chord))
        val guitarDesc =
            TunerE2eHarness.str(
                R.string.instrument_selector_description,
                TunerE2eHarness.str(R.string.instrument_guitar),
            )
        assertNotNull(
            "corrupt persisted instrument must fall back to default Guitar",
            TunerE2eHarness.waitDesc(guitarDesc),
        )
        assertEquals(TunerE2eHarness.packageName, TunerE2eHarness.device.currentPackageName)
    }

    @Test
    fun tabNavigation_doesNotSwipeBetweenTabs_andPreservesInstrumentAcrossTabsAndBackground() {
        TunerE2eHarness.launchMainActivity(grantPermissions = true)
        assertNotNull(TunerE2eHarness.waitAnyText(TunerE2eHarness.noteIdleStates()))

        // Route-backed TabbedPagerScaffold intentionally has no horizontal swipe between tabs.
        val device = TunerE2eHarness.device
        device.swipe(
            (device.displayWidth * 0.85).toInt(),
            device.displayHeight / 2,
            (device.displayWidth * 0.15).toInt(),
            device.displayHeight / 2,
            18,
        )
        SystemClock.sleep(400L)
        assertNotNull(
            "horizontal swipe should stay on Note tab",
            TunerE2eHarness.waitDesc(TunerE2eHarness.str(R.string.meter_description_idle)),
        )

        // Switch to Chord, pick Ukulele, switch to Note and back to Chord.
        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.tab_chord))
        val guitarDesc =
            TunerE2eHarness.str(
                R.string.instrument_selector_description,
                TunerE2eHarness.str(R.string.instrument_guitar),
            )
        val ukuleleDesc =
            TunerE2eHarness.str(
                R.string.instrument_selector_description,
                TunerE2eHarness.str(R.string.instrument_ukulele),
            )
        TunerE2eHarness.clickDesc(guitarDesc)
        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.instrument_ukulele))
        assertNotNull(TunerE2eHarness.waitDesc(ukuleleDesc))

        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.tab_note))
        assertNotNull(TunerE2eHarness.waitAnyText(TunerE2eHarness.noteIdleStates()))

        // Background via Home (triggers onStop -> viewModel.onBackground) then return to app.
        TunerE2eHarness.pressHomeOrLaunchHome()
        SystemClock.sleep(500L)
        TunerE2eHarness.launchMainActivity(grantPermissions = true)
        assertNotNull(TunerE2eHarness.waitAnyText(TunerE2eHarness.noteIdleStates()))

        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.tab_chord))
        assertNotNull(
            "Ukulele selection should remain active after tab switch and foreground resume",
            TunerE2eHarness.waitDesc(ukuleleDesc),
        )
    }

    @Test
    fun orientationChange_preservesChordTabAndInstrument() {
        TunerE2eHarness.launchMainActivity(grantPermissions = true)
        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.tab_chord))

        val guitarDesc =
            TunerE2eHarness.str(
                R.string.instrument_selector_description,
                TunerE2eHarness.str(R.string.instrument_guitar),
            )
        val pianoDesc =
            TunerE2eHarness.str(
                R.string.instrument_selector_description,
                TunerE2eHarness.str(R.string.instrument_piano),
            )
        TunerE2eHarness.clickDesc(guitarDesc)
        TunerE2eHarness.clickText(TunerE2eHarness.str(R.string.instrument_piano))
        assertNotNull(TunerE2eHarness.waitDesc(pianoDesc))

        // MainActivity handles orientation configChanges in-place; verify state survives landscape.
        TunerE2eHarness.device.setOrientationLeft()
        SystemClock.sleep(700L)
        assertNotNull(
            "Chord tab status missing in landscape",
            TunerE2eHarness.waitAnyText(TunerE2eHarness.chordIdleStates()),
        )
        assertNotNull("Piano instrument lost in landscape", TunerE2eHarness.waitDesc(pianoDesc))

        TunerE2eHarness.device.setOrientationNatural()
        TunerE2eHarness.device.unfreezeRotation()
        SystemClock.sleep(700L)
        assertNotNull("Piano instrument lost returning to portrait", TunerE2eHarness.waitDesc(pianoDesc))
        assertEquals(TunerE2eHarness.packageName, TunerE2eHarness.device.currentPackageName)
    }
}
