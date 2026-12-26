package com.vayunmathur.games.kart.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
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
import java.io.IOException

/**
 * Effect tests for kart: starting a race must move the HUD (countdown numbers burn
 * down, then the lap/standings readout takes over and keeps changing as karts run),
 * and leaving the lobby must actually remove the lobby from the screen.
 *
 * There is no car/colour picker in the lobby UI — the garage is a cup summary plus
 * the Start Race action — so no selection-state test is written for it; the lobby
 * effect asserted here is the lobby → countdown transition itself.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on hidden
 * InputManager APIs that no longer exist on current releases.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Test
    fun startRace_countdownBurnsDown_hudTakesOver() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        launch(device, targetContext, packageName, instrumentation.uiAutomation)

        val start = device.wait(Until.findObject(By.text(START_RACE_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("Start Race never appeared in the lobby", start)
        start!!.click()

        // The countdown announces "3, Get ready…" (merged content description) and
        // paints the bare number; either must give way to the racing HUD.
        val countdown = device.wait(Until.findObject(By.descContains(COUNTDOWN_HINT)), CONTENT_TIMEOUT_MS)
        val racing = device.wait(Until.findObject(By.text(RACE_LAP_FIRST)), CONTENT_TIMEOUT_MS)
        assertTrue(
            "neither the countdown nor the race HUD appeared after Start Race",
            countdown != null || racing != null,
        )
        if (racing == null) {
            assertNotNull(
                "race HUD never appeared after the countdown",
                device.wait(Until.findObject(By.text(RACE_LAP_FIRST)), CONTENT_TIMEOUT_MS),
            )
        }
        // Lobby is gone: starting the race had a visible effect, not a no-op tap.
        assertTrue(
            "Start Race is still showing; the lobby never left",
            device.wait(Until.gone(By.text(START_RACE_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun raceHud_standingsChangeOverTime() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        launch(device, targetContext, packageName, instrumentation.uiAutomation)

        val start = device.wait(Until.findObject(By.text(START_RACE_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("Start Race never appeared in the lobby", start)
        start!!.click()
        assertNotNull(
            "race HUD never appeared; tapping start may not have begun the race",
            device.wait(Until.findObject(By.text(RACE_LAP_FIRST)), CONTENT_TIMEOUT_MS),
        )

        // Sample the whole HUD (lap readout, standings rows, touch controls), hold
        // Gas so the player kart is definitely driving, then require the tree to
        // move: standings order/text or a lap-time line must differ. A frozen HUD
        // (placeholder race never ticking) fails here even though "Lap 1 of 3"
        // stayed visible.
        val before = hudSnapshot(device)
        assertTrue("race HUD snapshot is empty", before.isNotEmpty())
        device.findObject(By.desc(GAS_DESC))?.longClick()
        val changed = waitUntil(HUD_CHANGE_TIMEOUT_MS) { hudSnapshot(device) != before }
        assertTrue(
            "race HUD never changed while racing; before=$before after=${hudSnapshot(device)}",
            changed,
        )
        assertNotNull(
            "race HUD left while sampling it",
            device.findObject(By.text(RACE_LAP_FIRST)),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launch(
        device: UiDevice,
        targetContext: android.content.Context,
        packageName: String,
        uiAutomation: UiAutomation,
    ) {
        grantAllRequestedPermissions(uiAutomation, targetContext.packageManager, packageName)
        val intent =
            requireNotNull(
                targetContext.packageManager.getLaunchIntentForPackage(packageName),
            ) { "no launcher intent for $packageName" }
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
    }

    /** All visible text + descriptions owned by the app: the HUD as TalkBack sees it. */
    private fun hudSnapshot(device: UiDevice): List<String> =
        device
            .findObjects(By.pkg(device.currentPackageName))
            .flatMap { node ->
                listOfNotNull(node.text, node.contentDescription)
            }.filter { it.isNotBlank() }

    private fun waitUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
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
        private const val HUD_CHANGE_TIMEOUT_MS = 30_000L
        private const val POLL_MS = 250L
        private const val START_RACE_LABEL = "Start Race"
        private const val RACE_LAP_FIRST = "Lap 1 of 3"
        private const val COUNTDOWN_HINT = "Get ready"
        private const val GAS_DESC = "Accelerate"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
