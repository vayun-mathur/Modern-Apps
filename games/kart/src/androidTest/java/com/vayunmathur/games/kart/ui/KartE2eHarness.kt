package com.vayunmathur.games.kart.ui

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import java.util.regex.Pattern

/**
 * Shared UiAutomator helpers and deterministic fixtures for `:games:kart` E2E tests.
 *
 * Uses `UiDevice` polling rather than `createAndroidComposeRule`: Compose's Espresso
 * idle-sync reflects on hidden `InputManager` APIs absent on current Android releases,
 * whereas UiAutomator observes the live accessibility tree across both Compose HUD
 * chrome and the native Vulkan/GLES surface.
 */
internal object KartE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val GATE_TIMEOUT_MS = 5_000L
    const val HUD_CHANGE_TIMEOUT_MS = 30_000L
    const val COUNTDOWN_ELAPSE_GUARD_MS = 4_000L
    const val LOBBY_STABILITY_WAIT_MS = 2_000L
    const val POLL_MS = 250L
    const val MIN_TOUCH_TARGET_DP = 48f
    const val TOUCH_TARGET_TOLERANCE_PX = 2
    const val COMPACT_CONTROLS_BREAKPOINT_DP = 520f

    const val START_RACE_LABEL = "Start Race"
    const val TRACKS_LABEL = "4 tracks"
    const val OPEN_LAN_LABEL = "Open on Wi-Fi — join from Games Hub"
    const val COUNTDOWN_HINT = "Get ready…"
    const val COUNTDOWN_HINT_SHORT = "Get ready"
    const val RACE_LAP_FIRST = "Lap 1 of 3"
    const val RESULTS_TITLE = "Final Standings"
    const val BACK_TO_LOBBY_LABEL = "Back to Lobby"
    const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

    const val GAS_DESC = "Accelerate"
    const val DRIFT_DESC = "Drift"
    const val ITEM_DESC = "Use item"
    const val BRAKE_DESC = "Brake"
    const val STEER_LEFT_DESC = "Steer left"
    const val STEER_RIGHT_DESC = "Steer right"

    val LAP_HEADER_PATTERN: Pattern = Pattern.compile("^Lap [1-3] of 3$")
    val LOBBY_SEATS_PATTERN: Pattern = Pattern.compile("^\\d+ drivers?$")
    val LOBBY_DRIVERS_YOU_PATTERN: Pattern = Pattern.compile("^In lobby: .*You.*$")

    val CUP_NAMES = listOf("Mushroom Cup", "Flower Cup", "Star Cup")
    val EXPECTED_DRIVERS = listOf("You", "Rival 0", "Rival 1", "Rival 2")

    data class TouchControlSpec(
        val label: String,
        val contentDescription: String,
    )

    val TOUCH_CONTROLS =
        listOf(
            TouchControlSpec(label = "Left", contentDescription = STEER_LEFT_DESC),
            TouchControlSpec(label = "Right", contentDescription = STEER_RIGHT_DESC),
            TouchControlSpec(label = "Brake", contentDescription = BRAKE_DESC),
            TouchControlSpec(label = "Drift", contentDescription = DRIFT_DESC),
            TouchControlSpec(label = "Item", contentDescription = ITEM_DESC),
            TouchControlSpec(label = "Gas", contentDescription = GAS_DESC),
        )

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun launchToGarage(
        device: UiDevice,
        targetContext: Context,
        packageName: String,
        uiAutomation: UiAutomation,
    ) {
        grantAllRequestedPermissions(uiAutomation, targetContext.packageManager, packageName)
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
        assertEquals(packageName, device.currentPackageName)
    }

    fun bringAppToFront(
        targetContext: Context,
        packageName: String,
    ) {
        val intent =
            requireNotNull(targetContext.packageManager.getLaunchIntentForPackage(packageName)) {
                "no launcher intent for $packageName"
            }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
    }

    /**
     * Sends the app to the background via Home. On fresh headless AVDs where
     * `user_setup_complete=0`, `device.pressHome()` can be ignored by WindowManager,
     * so fall back to launching `ACTION_MAIN`/`CATEGORY_HOME` explicitly.
     */
    fun pressHomeWithFallback(
        device: UiDevice,
        targetContext: Context,
        packageName: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): Boolean {
        device.pressHome()
        if (waitUntil(3_000L) { device.currentPackageName != packageName }) {
            return true
        }
        val homeIntent =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(homeIntent)
        return waitUntil(timeoutMs) { device.currentPackageName != packageName }
    }

    fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    fun startRaceToRacingHud(device: UiDevice) {
        val start = waitText(device, START_RACE_LABEL)
        start.click()
        assertNotNull(
            "race HUD never appeared after tapping Start Race",
            device.wait(Until.findObject(By.text(RACE_LAP_FIRST)), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Start Race stayed visible after entering the race",
            device.wait(Until.gone(By.text(START_RACE_LABEL)), CONTENT_TIMEOUT_MS),
        )
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        val node = device.wait(Until.findObject(By.text(text)), 500L)
        assertNotNull("never appeared: $text", node)
        return node!!
    }

    fun assertStandingsGridPresent(device: UiDevice) {
        for (place in 1..EXPECTED_DRIVERS.size) {
            val rankPattern = Pattern.compile("^$place\\. .+$")
            assertNotNull(
                "standings row for place $place missing",
                device.wait(Until.findObject(By.text(rankPattern)), CONTENT_TIMEOUT_MS),
            )
        }
        for (driver in EXPECTED_DRIVERS) {
            val driverPattern = Pattern.compile("^\\d+\\. ${Pattern.quote(driver)}$")
            assertNotNull(
                "standings row for driver $driver missing",
                device.wait(Until.findObject(By.text(driverPattern)), CONTENT_TIMEOUT_MS),
            )
        }
    }

    fun assertAllTouchControlsPresent(
        device: UiDevice,
        density: Float,
    ) {
        val minPx = (MIN_TOUCH_TARGET_DP * density).toInt() - TOUCH_TARGET_TOLERANCE_PX
        for (control in TOUCH_CONTROLS) {
            val byDesc = device.wait(Until.findObject(By.desc(control.contentDescription)), CONTENT_TIMEOUT_MS)
            assertNotNull("touch control missing accessibility description: ${control.contentDescription}", byDesc)
            assertNotNull(
                "touch control missing visible label: ${control.label}",
                device.wait(Until.findObject(By.text(control.label)), CONTENT_TIMEOUT_MS),
            )
            val bounds = byDesc!!.visibleBounds
            assertTrue(
                "touch control ${control.label} width ${bounds.width()}px < min ${minPx}px",
                bounds.width() >= minPx,
            )
            assertTrue(
                "touch control ${control.label} height ${bounds.height()}px < min ${minPx}px",
                bounds.height() >= minPx,
            )
        }
    }

    /** All visible text + content descriptions owned by the app in foreground. */
    fun hudSnapshot(device: UiDevice): List<String> =
        device
            .findObjects(By.pkg(device.currentPackageName))
            .flatMap { node -> listOfNotNull(node.text, node.contentDescription) }
            .filter { it.isNotBlank() }

    fun waitUntil(
        timeoutMs: Long,
        pollMs: Long = POLL_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (condition()) return true
            SystemClock.sleep(pollMs)
        }
        clearAccessibilityCache()
        return condition()
    }

    fun grantAllRequestedPermissions(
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
                // Shell pipe failed: the permission stays ungranted and gate assertions report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: gate assertions report it.
            } catch (ignored: IOException) {
                // Shell pipe failed: gate assertions report it.
            }
        }
    }
}
