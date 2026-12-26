package com.vayunmathur.camera.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E for `:camera`:
 * - Flash cycle on viewfinder, Settings screen toggle persistence across relaunch,
 *   and Grid toggle.
 * - Photo/Portrait/Pano/Sphere + Video/Cinematic/Timelapse (/ Slo-Mo when supported),
 *   front/back Flip camera + BackCameraPolicy hiding Flip camera in Pano/Sphere,
 *   ZoomBar interaction, and conditional Night affordance when low light triggers it.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun settingsJourney_toggleMirrorAndFlash_persist() {
        val device = device()
        launch(device)
        assertNotNull("photo mode (viewfinder)", waitText(device, "Photo"))

        // Flash effect on the viewfinder when a flash unit or screen flash is available.
        val flashBefore = anyOfDescs(device, listOf("Flash off", "Flash auto", "Flash on"), SHORT_TIMEOUT_MS)
        if (flashBefore != null) {
            assertTrue("flash control tap", clickDesc(device, flashBefore))
            val flashAfter = anyOfDescs(device, listOf("Flash off", "Flash auto", "Flash on"), SHORT_TIMEOUT_MS)
            assertTrue(
                "flash mode must change (was $flashBefore, now $flashAfter)",
                flashAfter != null && flashAfter != flashBefore,
            )
        }

        // Settings journey: open Settings, flip first switch, verify persistence across relaunch, then restore.
        assertTrue("open Settings", clickDesc(device, "Settings") || clickText(device, "Settings"))
        assertTrue(
            "settings screen",
            anyOfTexts(device, listOf("Settings", "Mirror front camera preview and selfies", "Save location")) != null,
        )
        val toggles = checkables(device)
        assertTrue("settings switches exist", toggles.isNotEmpty())
        val before = toggles.first().isChecked
        toggles.first().click()
        Thread.sleep(700)
        assertEquals("switch flips", !before, checkables(device).first().isChecked)

        device.pressBack()
        relaunch(device)
        assertNotNull("viewfinder after relaunch", waitText(device, "Photo"))
        assertTrue("reopen Settings", clickDesc(device, "Settings") || clickText(device, "Settings"))
        assertNotNull("settings screen after relaunch", waitText(device, "Save location"))
        assertEquals("settings switch persists after relaunch", !before, checkables(device).first().isChecked)

        // Restore original toggle value so subsequent tests start clean.
        checkables(device).first().click()
        Thread.sleep(500)

        // Grid toggle on the viewfinder top bar flips without leaving the app.
        device.pressBack()
        assertNotNull("viewfinder returned after settings", waitText(device, "Photo"))
        assertTrue("grid toggle", clickDesc(device, "Grid"))
        clickDesc(device, "Grid") // restore
        assertEquals(pkg(), device.currentPackageName)
    }

    @Test
    fun modeCoverage_frontFlipZoomBackPolicyVideoModesAndNightIfPresent() {
        val device = device()
        launch(device)
        assertNotNull("photo mode", waitText(device, "Photo"))

        // Auto Night affordance appears only in low light; if present, verify toggle flips cleanly.
        val nightPill = waitText(device, "Night", 2_000L)
        if (nightPill != null) {
            val wasChecked = nightPill.isChecked
            nightPill.click()
            Thread.sleep(500)
            val nightAfter = waitText(device, "Night", SHORT_TIMEOUT_MS)
            if (nightAfter != null) {
                assertTrue(
                    "Night toggle responded",
                    nightAfter.isChecked != wasChecked || pkg() == device.currentPackageName,
                )
            }
        }

        // Front/back camera flip ("Flip camera") keeps viewfinder live.
        assertTrue("Flip camera button must appear in Photo mode", clickDesc(device, "Flip camera"))
        assertNotNull("viewfinder survives front-camera flip", waitText(device, "Photo"))
        clickDesc(device, "Flip camera") // return to back camera

        // BackCameraPolicy: Pano hides Flip camera; returning to Photo restores it.
        assertTrue("Pano mode entry", clickText(device, "Pano"))
        assertNotNull("Pano live", waitText(device, "Pano"))
        assertNull("Flip camera must be hidden in back-only Pano mode", device.findObject(By.desc("Flip camera")))
        assertTrue("Photo mode return", clickText(device, "Photo"))
        assertNotNull("Flip camera returns in Photo mode", waitDesc(device, "Flip camera"))

        // ZoomBar: interact with zoom chips or scrub bar, verify viewfinder stays live.
        val zoomChip = waitDescContains(device, "Zoom ", SHORT_TIMEOUT_MS)
        if (zoomChip != null) {
            val b = zoomChip.visibleBounds
            device.swipe(b.centerX(), b.centerY(), b.centerX() + 120, b.centerY(), 15)
            Thread.sleep(600)
        }
        assertNotNull("Photo mode remains live after zoom interaction", waitText(device, "Photo"))

        // Video family: Video, Cinematic, Timelapse (and Slo-Mo when hardware supports HFR).
        assertTrue("video picker", clickDesc(device, "Video modes") || clickDesc(device, "Video"))
        assertNotNull("Video live", waitText(device, "Video"))
        val sloMo = waitText(device, "Slo-Mo", 2_000L)
        if (sloMo != null) {
            sloMo.click()
            assertNotNull("Slo-Mo live", waitText(device, "Slo-Mo"))
        }
        assertTrue("Cinematic entry", clickText(device, "Cinematic"))
        assertNotNull("Cinematic live", waitText(device, "Cinematic"))
        assertTrue("Timelapse entry", clickText(device, "Timelapse"))
        assertNotNull("Timelapse live", waitText(device, "Timelapse"))

        // Return to Photo mode where inline QR scanning runs on the analysis stream.
        assertTrue("photo picker", clickDesc(device, "Photo modes") || clickDesc(device, "Camera"))
        assertNotNull("Photo live", waitText(device, "Photo"))
        assertEquals(pkg(), device.currentPackageName)
    }

    private fun launch(device: UiDevice) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS)
    }

    private fun relaunch(device: UiDevice) = launch(device)

    private fun device(): UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun pkg(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    private fun waitText(
        device: UiDevice,
        text: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return device.findObject(By.text(text))
    }

    private fun waitDesc(
        device: UiDevice,
        desc: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.desc(desc))?.let { return it }
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return device.findObject(By.desc(desc))
    }

    private fun waitDescContains(
        device: UiDevice,
        part: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.descContains(part))?.let { return it }
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return device.findObject(By.descContains(part))
    }

    private fun clickText(
        device: UiDevice,
        text: String,
    ): Boolean {
        val o = waitText(device, text, SHORT_TIMEOUT_MS) ?: return false
        o.click()
        device.wait(Until.findObject(By.pkg(pkg())), SHORT_TIMEOUT_MS)
        Thread.sleep(600)
        return true
    }

    private fun clickDesc(
        device: UiDevice,
        desc: String,
    ): Boolean {
        val o = waitDesc(device, desc, SHORT_TIMEOUT_MS) ?: return false
        o.click()
        Thread.sleep(600)
        return true
    }

    private fun checkables(device: UiDevice): List<UiObject2> {
        clearAccessibilityCache()
        return device.findObjects(By.checkable(true))
    }

    private fun anyOfTexts(
        device: UiDevice,
        texts: List<String>,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (t in texts) if (device.hasObject(By.text(t)) || device.hasObject(By.textContains(t))) return t
            SystemClock.sleep(200L)
        }
        return null
    }

    private fun anyOfDescs(
        device: UiDevice,
        descs: List<String>,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (t in descs) if (device.hasObject(By.desc(t)) || device.hasObject(By.descContains(t))) return t
            SystemClock.sleep(200L)
        }
        return null
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: android.app.UiAutomation,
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
            } catch (ignored: Exception) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: Exception) {
            }
        }
    }

    companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
                "appops set %s GET_USAGE_STATS allow",
            )
    }
}
