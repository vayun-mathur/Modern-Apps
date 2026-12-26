package com.vayunmathur.games.kart.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Comprehensive E2E coverage for `:games:kart` driving controls, accessibility targets,
 * non-gamepad key pass-through, orientation changes (compact portrait vs wide landscape),
 * and background/foreground lifecycle resilience.
 */
@RunWith(AndroidJUnit4::class)
class KartControlsAndLifecycleE2eTest {
    @Test
    fun racing_allSixTouchControls_presentAccessibleAndMeetMinimumTouchTarget() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        val density = targetContext.resources.displayMetrics.density

        KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)
        KartE2eHarness.startRaceToRacingHud(device)

        KartE2eHarness.assertStandingsGridPresent(device)
        KartE2eHarness.assertAllTouchControlsPresent(device, density)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun racing_exerciseAllSixDrivingControls_keepsRaceLiveAndMovesHud() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)
        KartE2eHarness.startRaceToRacingHud(device)

        // Hold/tap every driving control exposed by KartTouchControls.
        for (control in KartE2eHarness.TOUCH_CONTROLS) {
            val button =
                device.wait(
                    Until.findObject(By.desc(control.contentDescription)),
                    KartE2eHarness.CONTENT_TIMEOUT_MS,
                )
            assertNotNull("control ${control.label} disappeared mid-race", button)
            if (control.contentDescription == KartE2eHarness.ITEM_DESC) {
                button!!.click()
            }
            button!!.longClick()
        }

        // Verify the race is still live and responsive: sampling HUD around an Accelerate hold
        // must observe progress/standings movement (or race completion).
        val stillRacing = device.findObject(By.text(KartE2eHarness.LAP_HEADER_PATTERN)) != null
        val finished = device.findObject(By.text(KartE2eHarness.RESULTS_TITLE)) != null
        assertTrue("race left both racing HUD and results after exercising touch controls", stillRacing || finished)

        if (stillRacing) {
            val before = KartE2eHarness.hudSnapshot(device)
            assertTrue("race HUD snapshot is empty", before.isNotEmpty())
            device.findObject(By.desc(KartE2eHarness.GAS_DESC))?.longClick()
            val changed =
                KartE2eHarness.waitUntil(KartE2eHarness.HUD_CHANGE_TIMEOUT_MS) {
                    KartE2eHarness.hudSnapshot(device) != before
                }
            assertTrue("race HUD stopped updating after exercising all controls", changed)
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun racing_nonGamepadHardwareKeys_fallThroughSafelyWithoutLeavingRace() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)
        KartE2eHarness.startRaceToRacingHud(device)

        // Non-gamepad D-pad keys flow through MainActivity.onKeyDown/onKeyUp → GamepadDirect
        // (ignored because no gamepad device owns them) and must not crash or drop the race.
        device.pressDPadLeft()
        device.pressDPadRight()
        device.pressDPadUp()
        device.pressDPadDown()
        device.waitForIdle()

        val active =
            device.wait(
                Until.findObject(By.text(KartE2eHarness.LAP_HEADER_PATTERN)),
                KartE2eHarness.CONTENT_TIMEOUT_MS,
            ) ?: device.findObject(By.text(KartE2eHarness.RESULTS_TITLE))
        assertNotNull("race HUD disappeared after non-gamepad key events", active)
        assertNull(
            "non-gamepad D-pad keys unexpectedly popped race back to lobby",
            device.findObject(By.text(KartE2eHarness.START_RACE_LABEL)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun orientationChange_lobbyAndMidRace_adaptsControlLayoutAndPreservesRace() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        val density = targetContext.resources.displayMetrics.density

        try {
            device.setOrientationNatural()
            device.waitForIdle()
            KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)
            KartE2eHarness.waitText(device, KartE2eHarness.TRACKS_LABEL)

            // Rotate to landscape while in Lobby: wide lobby chrome stays visible.
            device.setOrientationLeft()
            device.waitForIdle()
            KartE2eHarness.waitText(device, KartE2eHarness.START_RACE_LABEL)
            KartE2eHarness.waitText(device, KartE2eHarness.TRACKS_LABEL)
            KartE2eHarness.waitText(device, KartE2eHarness.OPEN_LAN_LABEL)

            // Start race in landscape and verify all 6 touch controls + wide single-row cluster.
            KartE2eHarness.startRaceToRacingHud(device)
            KartE2eHarness.assertAllTouchControlsPresent(device, density)
            assertControlClusterGeometry(device, density)

            // Rotate back to portrait mid-race: active race must survive without resetting to Lobby.
            device.setOrientationNatural()
            device.waitForIdle()
            val raceAfterRotation =
                device.wait(
                    Until.findObject(By.text(KartE2eHarness.LAP_HEADER_PATTERN)),
                    KartE2eHarness.CONTENT_TIMEOUT_MS,
                )
            val finishedAfterRotation = device.findObject(By.text(KartE2eHarness.RESULTS_TITLE))
            assertTrue(
                "mid-race orientation change dropped the active race",
                raceAfterRotation != null || finishedAfterRotation != null,
            )
            assertNull(
                "mid-race orientation change reset back to Lobby",
                device.findObject(By.text(KartE2eHarness.START_RACE_LABEL)),
            )
            if (raceAfterRotation != null) {
                KartE2eHarness.assertAllTouchControlsPresent(device, density)
                assertControlClusterGeometry(device, density)
            }
            assertEquals(packageName, device.currentPackageName)
        } finally {
            device.setOrientationNatural()
            device.unfreezeRotation()
            device.waitForIdle()
        }
    }

    @Test
    fun backgroundAndResume_lobbyAndActiveRace_restoresForegroundWithoutCrash() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        KartE2eHarness.launchToGarage(device, targetContext, packageName, instrumentation.uiAutomation)

        // Background from Lobby and resume existing task.
        device.pressHome()
        assertTrue(
            "app never left foreground on pressHome from lobby",
            device.wait(Until.gone(By.pkg(packageName)), KartE2eHarness.CONTENT_TIMEOUT_MS),
        )
        KartE2eHarness.bringAppToFront(targetContext, packageName)
        KartE2eHarness.waitText(device, KartE2eHarness.START_RACE_LABEL)
        assertNull(
            "permission gate reappeared after resuming from background",
            device.findObject(By.text(KartE2eHarness.PERMISSION_GATE_TITLE)),
        )
        assertEquals(packageName, device.currentPackageName)

        // Start a race, background mid-race, and resume existing task.
        KartE2eHarness.startRaceToRacingHud(device)
        device.pressHome()
        assertTrue(
            "app never left foreground on pressHome from race",
            device.wait(Until.gone(By.pkg(packageName)), KartE2eHarness.CONTENT_TIMEOUT_MS),
        )
        KartE2eHarness.bringAppToFront(targetContext, packageName)

        val resumedInRace =
            KartE2eHarness.waitUntil(KartE2eHarness.CONTENT_TIMEOUT_MS) {
                device.currentPackageName == packageName &&
                    (
                        device.findObject(By.text(KartE2eHarness.LAP_HEADER_PATTERN)) != null ||
                            device.findObject(By.text(KartE2eHarness.RESULTS_TITLE)) != null
                    )
            }
        assertTrue("active race did not restore cleanly after background/resume", resumedInRace)
        assertNull(
            "permission gate appeared after resuming active race",
            device.findObject(By.text(KartE2eHarness.PERMISSION_GATE_TITLE)),
        )

        // Back from resumed race returns cleanly to Lobby.
        device.pressBack()
        KartE2eHarness.waitText(device, KartE2eHarness.START_RACE_LABEL)
        assertEquals(packageName, device.currentPackageName)
    }

    /**
     * Checks `KartTouchControls`'s responsive right cluster geometry against the 520dp breakpoint:
     * narrow widths stack `Drift` above `Gas`; wide widths place them on a single horizontal row.
     */
    private fun assertControlClusterGeometry(
        device: UiDevice,
        density: Float,
    ) {
        val drift = device.findObject(By.desc(KartE2eHarness.DRIFT_DESC))
        val gas = device.findObject(By.desc(KartE2eHarness.GAS_DESC))
        assertNotNull("Drift button missing when checking cluster geometry", drift)
        assertNotNull("Gas button missing when checking cluster geometry", gas)
        val driftBounds = drift!!.visibleBounds
        val gasBounds = gas!!.visibleBounds
        val widthDp = device.displayWidth / density
        if (widthDp >= KartE2eHarness.COMPACT_CONTROLS_BREAKPOINT_DP) {
            assertTrue(
                "wide layout (${widthDp}dp) should align Drift and Gas on one row: drift=$driftBounds gas=$gasBounds",
                abs(driftBounds.centerY() - gasBounds.centerY()) < driftBounds.height(),
            )
        } else {
            assertTrue(
                "compact layout (${widthDp}dp) should stack Drift above Gas: drift=$driftBounds gas=$gasBounds",
                driftBounds.centerY() < gasBounds.centerY(),
            )
        }
    }
}
