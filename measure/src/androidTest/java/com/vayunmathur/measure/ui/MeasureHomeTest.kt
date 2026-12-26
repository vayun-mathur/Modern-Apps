package com.vayunmathur.measure.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Core home journey: launch onto Compass, switch to the Ruler bottom-bar tab,
 * and verify the always-composed ruler hint and scale canvas appear cleanly.
 */
@RunWith(AndroidJUnit4::class)
class MeasureHomeTest {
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
    fun rulerTab_opensFromCompass_showsRulerHint() {
        harness.launch()

        harness.assertNoTextImmediate(MeasureE2eHarness.PERMISSION_GATE_TITLE)
        harness.assertText("Compass")

        harness.clickBottomTab("Ruler")

        harness.assertText("Drag the line; read against either edge")
        harness.assertDesc("On-screen ruler, drag vertically to measure")
        harness.assertInForeground()
    }
}
