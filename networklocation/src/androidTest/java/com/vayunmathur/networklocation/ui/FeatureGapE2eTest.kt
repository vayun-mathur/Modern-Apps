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
 * Feature-gap e2e for Network Location: DB-download status + Setup retry.
 *
 * Mirrors ComprehensiveEffectE2eTest (UiDevice polling, explicit
 * MainActivity component, airplane mode always restored). The multi-GB
 * databases are never downloaded to completion here: offline, the honest
 * states are "Download failed." / "Could not start offline database
 * download." / pending "Downloading over Wi-Fi…" / "Retry download", and
 * "All databases installed." must never appear. Online, the same pending
 * or failure states are honest — an instant installed claim after one tap
 * would be a fake success, so it is asserted only if it was already true
 * before the tap (the pre-installed Status branch).
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @After
    fun restoreAirplaneMode() {
        try {
            setAirplaneMode(on = false)
        } catch (_: Exception) {
            // Best effort; each offline test also restores in its finally.
        }
    }

    @Test
    fun statusAfterDownloadAttempt_offline_honestFailedOrPending_neverInstalled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        try {
            setAirplaneMode(on = true)
            assertTrue(
                "airplane mode did not engage",
                readShell(instrumentation.uiAutomation, AIRPLANE_GET).contains("1"),
            )
            val device = launchMain()
            waitText(device, OFFLINE_TITLE)
            if (device.findObject(By.text(INSTALLED)) != null) {
                // Pre-installed device: offline download is moot; Status is the honest state.
                waitAny(device, LIVE_CHECK, GPS, NETWORK)
                return
            }
            clickAny(device, DOWNLOAD, RETRY)
            waitAny(device, DOWNLOAD_FAILED, START_FAILED, DOWNLOADING, RETRY)
            assertNull(
                "offline download must not claim the databases are installed",
                device.findObject(By.text(INSTALLED)),
            )
            assertEquals(packageName(), device.currentPackageName)
        } finally {
            setAirplaneMode(on = false)
        }
        assertTrue(
            "airplane mode was not restored off",
            readShell(instrumentation.uiAutomation, AIRPLANE_GET).contains("0"),
        )
    }

    @Test
    fun statusAfterDownloadAttempt_online_honestPendingOrPreinstalledStatus() {
        setAirplaneMode(on = false)
        val device = launchMain()
        waitText(device, OFFLINE_TITLE)
        waitTextContains(device, GEOCODER_DB)
        waitTextContains(device, WIFI_DB)
        waitTextContains(device, CELL_DB)
        if (device.findObject(By.text(INSTALLED)) != null) {
            // Pre-installed branch: Route.Status live-check cards are the honest status.
            waitAny(device, LIVE_CHECK, GPS, NETWORK)
            assertEquals(packageName(), device.currentPackageName)
            return
        }
        clickAny(device, DOWNLOAD, RETRY)
        // Online honest status: queued/downloading, a verbatim failure, or
        // (only after real work) retry. Never an instant installed claim.
        val state = waitAny(device, DOWNLOADING, DOWNLOAD_FAILED, START_FAILED, RETRY, DOWNLOAD)
        assertTrue(state.isNotEmpty())
        assertNull(
            "one online tap must not instantly claim multi-GB databases are installed",
            device.findObject(By.text(INSTALLED)),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun setupRetry_afterOfflineFailure_showsRetryOrStaysPendingWifi() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        try {
            setAirplaneMode(on = true)
            val device = launchMain()
            waitText(device, OFFLINE_TITLE)
            if (device.findObject(By.text(INSTALLED)) != null) {
                waitAny(device, LIVE_CHECK, GPS, NETWORK)
                return
            }
            clickAny(device, DOWNLOAD, RETRY)
            val first = waitAny(device, RETRY, DOWNLOAD_FAILED, START_FAILED, DOWNLOADING)
            if (first == RETRY) {
                // Setup retry: tapping Retry while still offline must fail/pend again honestly.
                clickText(device, RETRY)
                waitAny(device, DOWNLOAD_FAILED, START_FAILED, DOWNLOADING, RETRY)
            }
            // If no Retry surfaced, WorkManager's Wi-Fi constraint left the
            // download pending ("Downloading over Wi-Fi…") — also honest.
            assertNull(device.findObject(By.text(INSTALLED)))
            assertEquals(packageName(), device.currentPackageName)
        } finally {
            setAirplaneMode(on = false)
        }
    }

    private fun setAirplaneMode(on: Boolean) {
        val ua = InstrumentationRegistry.getInstrumentation().uiAutomation
        val value = if (on) "1" else "0"
        ua.executeShellCommand("settings put global airplane_mode_on $value").close()
        ua.executeShellCommand("am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $on").close()
        Thread.sleep(1_000)
    }

    private fun readShell(ua: UiAutomation, command: String): String {
        val fd: ParcelFileDescriptor = ua.executeShellCommand(command)
        return FileInputStream(fd.fileDescriptor).use { String(it.readBytes()) }
    }

    private fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchMain(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)
        val intent = Intent()
            .setComponent(ComponentName(pkg, "$pkg.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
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
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(device: UiDevice, text: String) {
        val obj = waitText(device, text)
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    private fun clickAny(device: UiDevice, vararg texts: String) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                val obj = device.findObject(By.text(t))
                if (obj != null) {
                    val bounds = obj.visibleBounds
                    device.click(bounds.centerX(), bounds.centerY())
                    Thread.sleep(600)
                    return
                }
            }
            Thread.sleep(250)
        }
        throw AssertionError("none clickable: ${texts.joinToString()}")
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val AIRPLANE_GET = "settings get global airplane_mode_on"
        const val OFFLINE_TITLE = "Offline databases"
        const val INSTALLED = "All databases installed."
        const val DOWNLOAD = "Download offline databases"
        const val RETRY = "Retry download"
        const val DOWNLOADING = "Downloading over Wi-Fi…"
        const val DOWNLOAD_FAILED = "Download failed."
        const val START_FAILED = "Could not start offline database download."
        const val LIVE_CHECK = "Live check"
        const val GPS = "GPS"
        const val NETWORK = "Network location"
        const val GEOCODER_DB = "Offline geocoder"
        const val WIFI_DB = "Wi-Fi beacon store"
        const val CELL_DB = "Cell beacon store"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
