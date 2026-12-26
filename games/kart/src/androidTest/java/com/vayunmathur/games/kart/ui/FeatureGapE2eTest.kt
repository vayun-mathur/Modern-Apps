package com.vayunmathur.games.kart.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.games.kart.data.KartDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Feature-gap e2e for games/kart: the Results screen after a race finishes.
 *
 * There is no fast-forward seam: KartUiContract exposes only startRace() and
 * backToLobby(), KartViewModel has no debug/test finish hook, and saved
 * results cannot be injected from UiAutomator. So the results test starts a
 * real race from the garage and waits for the field to finish on its own.
 * With no touch input the local kart stays parked; the AI karts finish the
 * 3 laps by themselves (PlaceholderRace: AI pace ~0.78 x top speed, a lap is
 * ~25-35 s, so 3 laps land near 100 s; the native engine's AI finishes on a
 * similar order). RESULTS_TIMEOUT_MS gives that a wide, honest margin.
 *
 * Custom-canvas honesty: the Vulkan/GLES race surface and the in-race kart
 * positions are not in the accessibility tree. This test asserts only
 * Compose chrome around it: the countdown/racing text the screen publishes
 * ("Get ready…" / "Lap 1 of 3") and the Results chrome ("Final Standings",
 * "Back to Lobby"). It never asserts a winner, a place order, or lap times,
 * which depend on the live sim.
 *
 * UiDevice polling, not compose-test (same rationale as FullE2eTest here).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test
    fun garage_startRace_showsCountdownThenRacingChrome() {
        val device = launch()

        clickText(device, START_RACE_LABEL)
        // Route.Race opens on the in-screen countdown, then racing chrome.
        val countdown = device.wait(Until.findObject(By.text(COUNTDOWN_HINT)), CONTENT_TIMEOUT_MS)
        val lap = device.wait(Until.findObject(By.text(FIRST_LAP_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull(
            "race showed neither the countdown hint nor the first-lap header",
            countdown ?: lap,
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun results_afterRaceFinishes_showsFinalStandings() {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val dataStore = KartDataStore(targetContext)
        val originalCup = runBlocking { dataStore.currentCup.first() }
        try {
            runBlocking { dataStore.saveCup(0) }
            val device = launch()
            waitText(device, KartE2eHarness.CUP_NAMES[0])

            clickText(device, START_RACE_LABEL)
            assertNotNull(
                "racing chrome never appeared after Start Race",
                device.wait(Until.findObject(By.text(FIRST_LAP_LABEL)), CONTENT_TIMEOUT_MS),
            )
            // No seam to finish faster (see class doc): poll for the Results
            // destination replacing Race while the AI field completes 3 laps.
            waitText(device, RESULTS_TITLE, RESULTS_TIMEOUT_MS)
            waitText(device, BACK_TO_LOBBY_LABEL, RESULTS_TIMEOUT_MS)
            KartE2eHarness.assertStandingsGridPresent(device)

            clickText(device, BACK_TO_LOBBY_LABEL)
            // Back from Results lands on the garage with the next cup banked.
            waitText(device, START_RACE_LABEL)
            waitText(device, KartE2eHarness.CUP_NAMES[1])
            assertEquals(packageName(), device.currentPackageName)
        } finally {
            runBlocking { dataStore.saveCup(originalCup) }
        }
    }

    // -- Journey helpers (UiAutomator pattern copied from FullE2eTest) --

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launch(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)

        val intent =
            requireNotNull(targetContext.packageManager.getLaunchIntentForPackage(packageName)) {
                "no launcher intent for $packageName"
            }
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "kart garage never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(START_RACE_LABEL)), CONTENT_TIMEOUT_MS),
        )
        return device
    }

    private fun waitText(device: UiDevice, text: String, timeoutMs: Long = CONTENT_TIMEOUT_MS): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), timeoutMs)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun clickText(device: UiDevice, text: String) {
        waitText(device, text).click()
        device.waitForIdle()
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the permission stays ungranted and the
                // content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L

        // A no-input race finishes only when an AI kart completes 3 laps
        // (~100 s in the placeholder model). 4 minutes is the honest poll
        // budget for slower/native runs; it is a wait, not a fast-forward.
        private const val RESULTS_TIMEOUT_MS = 240_000L
        private const val START_RACE_LABEL = "Start Race"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private const val COUNTDOWN_HINT = "Get ready…"
        private const val FIRST_LAP_LABEL = "Lap 1 of 3"
        private const val RESULTS_TITLE = "Final Standings"
        private const val BACK_TO_LOBBY_LABEL = "Back to Lobby"

        /**
         * Special access behind some apps' gates: exact alarms + full-screen intent
         * have no pm-grantable permission, but the shell can flip their appops.
         * Ignored where the appop does not exist; the gate assertion reports it.
         */
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
