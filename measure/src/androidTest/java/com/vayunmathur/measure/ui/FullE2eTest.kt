package com.vayunmathur.measure.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Full E2E smoke test: launches the app, grants requested permissions, and
 * asserts it lands cleanly on the default Compass screen without a permission gate.
 */
@RunWith(AndroidJUnit4::class)
class FullE2eTest {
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
    fun launch_grantsPermissions_showsCompass() {
        harness.launch()

        // Measure has no launch-time permission gate: verify no gate wall appears.
        harness.assertNoTextImmediate(MeasureE2eHarness.PERMISSION_GATE_TITLE)
        // Main compass screen, dial semantics, and hold control are visible.
        harness.assertText("Compass")
        harness.assertDescContains("Compass dial pointing")
        harness.assertText("Hold bearing")
        harness.assertInForeground()
    }
}
