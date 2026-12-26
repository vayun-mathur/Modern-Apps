package com.vayunmathur.measure.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive live-activity E2E tests for `:measure`:
 * - Bottom-bar navigation across all four tools (Compass, Level, Ruler, AR Measure)
 * - State preservation across tab switches (Compass held bearing, Level calibration)
 * - Ruler drag gesture interaction in metric units
 * - AR Measure honest emulator state (unavailable + Open ruler fallback or active banner)
 * - Settings -> Saved measurements navigation and top-bar Back stack unwinding
 * - Exported `ACTION_APPLICATION_PREFERENCES` intent routing directly to Settings
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    private val harness = MeasureE2eHarness()

    @Before
    fun setUp() {
        harness.resetPreferences()
    }

    @After
    fun tearDown() {
        harness.resetPreferences()
    }

    @Test
    fun bottomBarNavigation_allFourTabsAndStatePreservation() {
        harness.launch()

        // 1. Compass: default tab, dial semantics, and hold/release bearing.
        harness.assertText("Compass")
        harness.assertDescContains("Compass dial pointing")
        assertNotNull(
            "expected compass north caption",
            harness.anyOfTexts(listOf("True north", "Magnetic north")),
        )
        harness.clickText("Hold bearing")
        harness.assertText("Release bearing")
        harness.assertDescContains("held bearing")

        // 2. Level: orientation caption is honest for whichever posture the emulator reports
        //    (e.g. upright "Portrait" on headless Medium_Phone or "Surface level" when flat).
        harness.clickBottomTab("Level")
        assertNotNull(
            "expected a valid Level orientation caption",
            harness.anyOfTexts(LEVEL_ORIENTATION_CAPTIONS),
        )
        assertNotNull(
            "expected Level bubble accessibility description",
            harness.anyOfDescs(listOf("Surface level bubble", "Edge level bubble")),
        )
        harness.clickText("Set zero here")
        harness.assertText("Clear calibration")
        harness.assertText("Zeroed to reference surface")

        // 3. Ruler: hint, scale semantics, metric readout, and vertical drag gesture.
        harness.clickBottomTab("Ruler")
        harness.assertText("Drag the line; read against either edge")
        val scale = harness.assertDesc("On-screen ruler, drag vertically to measure")
        assertNotNull(
            "expected metric ruler reading (mm or m)",
            harness.anyOfTexts(listOf(" mm", " m")),
        )
        val bounds = scale.visibleBounds
        harness.device.swipe(
            bounds.centerX(),
            bounds.top + bounds.height() / 2,
            bounds.centerX(),
            bounds.top + bounds.height() / 4,
            16,
        )
        harness.device.waitForIdle(MeasureE2eHarness.IDLE_TIMEOUT_MS)
        assertNotNull(
            "ruler metric reading missing after drag",
            harness.anyOfTexts(listOf(" mm", " m")),
        )

        // 4. AR Measure: honest emulator behaviour (unavailable notice with Open ruler
        //    exit, or live tracking coaching banner when camera + native VIO are present).
        harness.clickBottomTab("Measure")
        val arSurface = harness.anyOfTexts(AR_HONEST_STATES)
        assertNotNull("expected AR unavailable notice or tracking coaching banner", arSurface)
        if (harness.waitText("Open ruler", timeoutMs = 1_500L) != null) {
            harness.clickText("Open ruler")
            harness.assertText("Drag the line; read against either edge")
        }

        // 5. Return to Compass: held bearing survived tab switches; release it cleanly.
        harness.clickBottomTab("Compass")
        harness.assertText("Release bearing")
        harness.clickText("Release bearing")
        harness.assertText("Hold bearing")

        // 6. Return to Level: zero calibration survived tab switches; clear it cleanly.
        harness.clickBottomTab("Level")
        harness.assertText("Clear calibration")
        harness.assertText("Zeroed to reference surface")
        harness.clickText("Clear calibration")
        harness.assertText("Set zero here")
        harness.assertNoText("Zeroed to reference surface")
        harness.assertInForeground()
    }

    @Test
    fun settingsSavedAndBackNavigationFlow() {
        harness.launch()
        harness.assertText("Compass")

        // Saved measurements lives inside Settings (there is no Saved bottom-bar tab).
        harness.openSettingsFromTopBar()
        harness.scrollToText("Saved measurements").click()
        harness.device.waitForIdle(MeasureE2eHarness.IDLE_TIMEOUT_MS)

        harness.assertText("Saved")
        harness.assertText("No saved measurements")
        harness.assertText("Measure something in AR and tap save")

        // Top-bar Back pops Saved -> Settings -> Compass cleanly.
        harness.pressTopBarBack()
        harness.assertText("Settings")
        harness.pressTopBarBack()
        harness.assertText("Compass")
        harness.assertDescContains("Compass dial pointing")
        harness.assertInForeground()
    }

    @Test
    fun applicationPreferencesIntent_opensSettingsDirectly() {
        harness.launchAction(Intent.ACTION_APPLICATION_PREFERENCES)

        harness.assertText("Settings")
        harness.assertText("Units")
        harness.assertText("Imperial units")

        harness.pressTopBarBack()
        assertTrue(
            "expected back navigation from Settings to land on Compass",
            harness.waitText("Compass") != null,
        )
        harness.assertInForeground()
    }

    private companion object {
        val LEVEL_ORIENTATION_CAPTIONS =
            listOf(
                "Surface level",
                "Portrait",
                "Portrait, upside down",
                "Landscape, left edge down",
                "Landscape, right edge down",
                "Flat",
            )

        val AR_HONEST_STATES =
            listOf(
                "AR measure unavailable",
                "Move sideways to start tracking",
                "Move slowly sideways to scan",
                "Weak tracking — move slowly",
                "Point at a surface",
                "Tap to place a point",
                "Ready — tap to place points",
                "Ready — no surface found yet",
                "Tracking lost — point at a textured surface",
                "No tracking — check light and texture",
            )
    }
}
