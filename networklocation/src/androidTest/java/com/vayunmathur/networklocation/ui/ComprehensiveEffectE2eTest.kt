package com.vayunmathur.networklocation.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.FileInputStream
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect e2e for Network Location: assertions are effects
 * visible in the accessibility tree after a real interaction, not launch
 * smoke.
 *
 * Offline download: with airplane mode ON, tapping Download must never
 * claim success — the honest outcomes in src/main are "Download failed.",
 * "Could not start offline database download." (messenger), or the pending
 * "Downloading over Wi-Fi…" state while WorkManager's unmetered constraint
 * cannot be met. Airplane mode is restored in a finally block AND in
 * [restoreAirplaneMode] so a failed assertion cannot strand the device.
 * Note the enqueue itself is real: once connectivity returns the system
 * may run the queued multi-GB download, exactly as a user's tap would.
 *
 * Status: this app has no last-updated field (verified in src/main — the
 * database rows show presence/progress only), so the status test asserts
 * the fields that do exist: per-database state (labels + not-downloaded
 * Download action, or "All databases installed.") and, when databases are
 * present and the live Status route renders, the provider cards (Live
 * check / GPS / Network location).
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why). Entry is an
 * explicit MainActivity component intent (no launcher intent by design).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    @After
    fun restoreAirplaneMode() {
        // Belt and braces beside each test's finally: never leave the
        // device in airplane mode, even when an assertion failed midway.
        try {
            setAirplaneMode(on = false)
        } catch (_: Exception) {
            // Best effort only; the test's own finally already restored it.
        }
    }

    @Test
    fun downloadWithAirplaneModeOn_neverClaimsInstalled_restoresAirplaneOff() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        try {
            setAirplaneMode(on = true)
            assertTrue(
                "airplane mode did not engage",
                readShell(instrumentation.uiAutomation, "settings get global airplane_mode_on")
                    .contains("1"),
            )

            val device = launchMain()
            waitText(device, "Offline databases")
            clickText(device, "Download offline databases")

            // Honest offline effect: a failure/start-failure surfaces, or
            // the download sits in its pending Wi-Fi state. Success is the
            // one outcome that must never appear while offline.
            waitAny(
                device,
                "Download failed.",
                "Could not start offline database download.",
                "Downloading over Wi-Fi…",
                "Retry download",
            )
            assertNull(
                "offline download must not claim the databases are installed",
                device.findObject(By.text("All databases installed.")),
            )
            assertEquals(packageName(), device.currentPackageName)
        } finally {
            setAirplaneMode(on = false)
        }
        assertTrue(
            "airplane mode was not restored off",
            readShell(instrumentation.uiAutomation, "settings get global airplane_mode_on")
                .contains("0"),
        )
    }

    @Test
    fun statusPage_showsDatabaseStateAndProviderState() {
        val device = launchMain()

        waitText(device, "Network Location")
        waitText(device, "Offline databases")
        // Per-database state rows render with their real names in both the
        // Setup (not downloaded) and Status (installed) layouts.
        waitTextContains(device, "Offline geocoder")
        waitTextContains(device, "Wi-Fi beacon store")
        waitTextContains(device, "Cell beacon store")

        if (device.findObject(By.text("All databases installed.")) != null) {
            // Installed branch: the live Status route shows provider state.
            waitAny(device, "Live check", "GPS", "Network location")
        } else {
            // Not-downloaded branch: the download action is the honest
            // state, and nothing claims the databases are present.
            waitText(device, "Download offline databases")
            waitText(device, "Downloads over Wi-Fi for offline location and geocoding.")
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Device settings / shell ----------------------------------------------

    private fun setAirplaneMode(on: Boolean) {
        val ua = InstrumentationRegistry.getInstrumentation().uiAutomation
        val value = if (on) "1" else "0"
        ua.executeShellCommand("settings put global airplane_mode_on $value").close()
        ua.executeShellCommand(
            "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $on",
        ).close()
        Thread.sleep(1_000)
    }

    private fun readShell(ua: UiAutomation, command: String): String {
        val fd: ParcelFileDescriptor = ua.executeShellCommand(command)
        return FileInputStream(fd.fileDescriptor).use { input ->
            String(input.readBytes())
        }
    }

    // -- Launch / permissions -------------------------------------------------

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchMain(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val pkg = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, pkg)
        val intent = Intent()
            .setComponent(ComponentName(pkg, "$pkg.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
        return device
    }

    private fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
                // Privileged/signature permissions are not shell-grantable.
            } catch (_: IOException) {
                // Shell pipe failed; content assertions report any gate.
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    // -- UiAutomator helpers (same pattern as CoreJourneyTest) ----------------

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        return checkNotNull(obj) { "never appeared: $text" }
    }

    private fun waitTextContains(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.textContains(text)), TIMEOUT_MS)
        return checkNotNull(obj) { "never appeared (contains): $text" }
    }

    private fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                device.findObject(By.text(t))?.let { return t }
            }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(device: UiDevice, text: String) {
        val obj = waitText(device, text)
        // Text itself may not be the clickable node; click its centre hits the parent.
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
