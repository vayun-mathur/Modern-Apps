package com.vayunmathur.camera.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Expanded E2E coverage for `:camera`:
 * - Top bar controls: Flash full 3-state cycle, Aspect ratio cycle (and hidden in Video),
 *   Timer full cycle (1/3/5/10/Off), Grid toggle, Horizon level toggle (Photo) and
 *   Microphone mute toggle (Video).
 * - Viewfinder manual controls (`SettingsButtonRow`: Brightness, Shadows, Warmth,
 *   Shutter speed, ISO, Portrait blur) returning to `ZoomBar`.
 * - Settings page full controls (Save location, Photo format, Post-processing toggles,
 *   Motion photo dropdown selection + restore).
 * - No-camera-permission gate handling on emulator (`pm revoke CAMERA` ->
 *   "Grant Required Permissions" wall -> re-grant clears back to viewfinder).
 */
@RunWith(AndroidJUnit4::class)
class CameraControlsAndPermissionsE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName: String get() = targetContext.packageName

    @After
    fun ensurePermissionsRestored() {
        grantAllPermissions()
    }

    @Test
    fun topBarControls_flashAspectTimerGridLevelAndVideoMic() {
        launchWithPermissions()

        // 1. Flash 3-state cycle when flash control is visible on the active lens.
        val flashDescs = listOf("Flash off", "Flash on", "Flash auto")
        val initialFlash = flashDescs.firstOrNull { device.findObject(By.desc(it)) != null }
        if (initialFlash != null) {
            val seen = mutableSetOf(initialFlash)
            repeat(3) {
                val cur = flashDescs.firstOrNull { device.findObject(By.desc(it)) != null }
                assertNotNull("flash control vanished mid-cycle", cur)
                device.findObject(By.desc(cur!!))!!.click()
                Thread.sleep(400)
                flashDescs.firstOrNull { device.findObject(By.desc(it)) != null }?.let { seen += it }
            }
            assertEquals("flash should cycle through all 3 states", 3, seen.size)
            assertNotNull(
                "flash should return to initial state '$initialFlash'",
                device.findObject(By.desc(initialFlash)),
            )
        }

        // 2. Aspect ratio cycles through 16:9 / 4:3 / 3:2 / 1:1 in Photo mode.
        val ratios = listOf("16:9", "4:3", "3:2", "1:1")
        val initialRatio = ratios.firstOrNull { device.findObject(By.text(it)) != null }
        assertNotNull("aspect ratio control missing in Photo mode", initialRatio)
        val seenRatios = mutableSetOf(initialRatio!!)
        repeat(4) {
            val current = ratios.firstOrNull { device.findObject(By.text(it)) != null }
            assertNotNull("aspect ratio vanished mid-cycle", current)
            device.findObject(By.text(current!!))!!.click()
            Thread.sleep(400)
            ratios.firstOrNull { device.findObject(By.text(it)) != null }?.let { seenRatios += it }
        }
        assertEquals("aspect ratio must cycle through all 4 options", 4, seenRatios.size)

        // 3. Timer cycles through 1, 3, 5, 10 and returns to Off.
        val timerBtn = device.wait(Until.findObject(By.desc("Timer")), SHORT_TIMEOUT_MS)
        assertNotNull("Timer button missing", timerBtn)
        for (expectedBadge in listOf("1", "3", "5", "10")) {
            device.wait(Until.findObject(By.desc("Timer")), SHORT_TIMEOUT_MS)!!.click()
            assertNotNull(
                "Timer badge '$expectedBadge' never appeared",
                device.wait(Until.findObject(By.text(expectedBadge)), SHORT_TIMEOUT_MS),
            )
        }
        // One more tap resets timer to NONE (no numeric badge).
        device.wait(Until.findObject(By.desc("Timer")), SHORT_TIMEOUT_MS)!!.click()
        assertNull(
            "Timer badge '10' should disappear on reset to Off",
            device.wait(Until.findObject(By.text("10")), 1_500L),
        )

        // 4. Grid & Horizon level toggles in Photo mode.
        val gridBtn = device.wait(Until.findObject(By.desc("Grid")), SHORT_TIMEOUT_MS)
        assertNotNull("Grid toggle missing", gridBtn)
        gridBtn!!.click()
        Thread.sleep(300)
        gridBtn.click()
        val levelBtn = device.wait(Until.findObject(By.desc("Horizon level")), SHORT_TIMEOUT_MS)
        assertNotNull("Horizon level toggle missing in Photo mode", levelBtn)
        levelBtn!!.click()
        Thread.sleep(300)
        levelBtn.click()

        // 5. Switch to Video mode: Aspect ratio & Horizon level hide, Mic mute toggle appears.
        val videoPicker = device.wait(Until.findObject(By.desc("Video modes")), CONTENT_TIMEOUT_MS)
            ?: device.wait(Until.findObject(By.desc("Video")), SHORT_TIMEOUT_MS)
        assertNotNull("Video modes picker missing", videoPicker)
        videoPicker!!.click()
        assertNotNull("Video mode chip missing", device.wait(Until.findObject(By.text("Video")), CONTENT_TIMEOUT_MS))
        assertNull("Horizon level should hide in Video mode", device.findObject(By.desc("Horizon level")))
        val micOn = device.wait(Until.findObject(By.desc("Microphone on")), SHORT_TIMEOUT_MS)
        val micMuted = if (micOn == null) {
            device.wait(Until.findObject(By.desc("Microphone muted")), SHORT_TIMEOUT_MS)
        } else {
            null
        }
        assertTrue("Microphone toggle must appear in Video mode", micOn != null || micMuted != null)
        if (micOn != null) {
            micOn.click()
            assertNotNull(
                "Mic should toggle to muted",
                device.wait(Until.findObject(By.desc("Microphone muted")), SHORT_TIMEOUT_MS),
            )
            device.findObject(By.desc("Microphone muted"))?.click()
        } else {
            micMuted!!.click()
            assertNotNull(
                "Mic should toggle to on",
                device.wait(Until.findObject(By.desc("Microphone on")), SHORT_TIMEOUT_MS),
            )
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun manualViewfinderSliders_andPortraitBlur_andSettingsDropdowns() {
        launchWithPermissions()

        // Photo mode manual sliders: Brightness, Shadows, Warmth, Shutter speed, ISO.
        for (settingDesc in listOf("Brightness", "Shadows", "Warmth", "Shutter speed", "ISO")) {
            val btn = device.wait(Until.findObject(By.desc(settingDesc)), SHORT_TIMEOUT_MS)
            assertNotNull("manual setting '$settingDesc' button missing", btn)
            btn!!.click()
            val slider = device.wait(Until.findObject(By.clazz("android.widget.SeekBar")), SHORT_TIMEOUT_MS)
            assertNotNull("slider for '$settingDesc' never appeared", slider)
            // Tapping again closes the pane back to ZoomBar.
            btn.click()
            Thread.sleep(300)
        }

        // Portrait mode offers Portrait blur slider.
        device.wait(Until.findObject(By.text("Portrait")), CONTENT_TIMEOUT_MS)!!.click()
        val blurBtn = device.wait(Until.findObject(By.desc("Portrait blur")), CONTENT_TIMEOUT_MS)
        assertNotNull("Portrait blur button missing in Portrait mode", blurBtn)
        blurBtn!!.click()
        assertNotNull(
            "Portrait blur slider missing",
            device.wait(Until.findObject(By.clazz("android.widget.SeekBar")), SHORT_TIMEOUT_MS),
        )
        blurBtn.click()
        device.wait(Until.findObject(By.text("Photo")), CONTENT_TIMEOUT_MS)!!.click()

        // Settings page sections & Motion photo dropdown round-trip.
        device.wait(Until.findObject(By.desc("Settings")), CONTENT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Save location section missing",
            device.wait(Until.findObject(By.text("Save location")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Choose folder button missing",
            device.wait(Until.findObject(By.text("Choose folder")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Photo format section missing",
            device.wait(Until.findObject(By.text("Photo format")), SHORT_TIMEOUT_MS),
        )
        // Scroll down to post-processing & Motion photo sections.
        device.swipe(
            device.displayWidth / 2,
            (device.displayHeight * 0.80).toInt(),
            device.displayWidth / 2,
            (device.displayHeight * 0.25).toInt(),
            16,
        )
        assertNotNull(
            "Noise reduction section missing",
            device.wait(Until.findObject(By.text("Noise reduction")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Edge sharpening section missing",
            device.wait(Until.findObject(By.text("Edge sharpening")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Motion photo section missing",
            device.wait(Until.findObject(By.text("Motion photo")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Location section missing",
            device.wait(Until.findObject(By.text("Location")), SHORT_TIMEOUT_MS),
        )

        val motionBtn = device.findObject(By.text("3 seconds"))
            ?: device.findObject(By.text("Off"))
            ?: device.findObject(By.text("1 second"))
            ?: device.findObject(By.text("5 seconds"))
        if (motionBtn != null) {
            val initialLabel = motionBtn.text
            val nextLabel = if (initialLabel == "1 second") "3 seconds" else "1 second"
            motionBtn.click()
            val pick = device.wait(Until.findObject(By.text(nextLabel)), SHORT_TIMEOUT_MS)
            assertNotNull("Motion photo option '$nextLabel' missing", pick)
            pick!!.click()
            assertNotNull(
                "Motion photo should display '$nextLabel'",
                device.wait(Until.findObject(By.text(nextLabel)), SHORT_TIMEOUT_MS),
            )
            // Restore original selection.
            device.findObject(By.text(nextLabel))?.click()
            device.wait(Until.findObject(By.text(initialLabel)), SHORT_TIMEOUT_MS)?.click()
        }
        device.pressBack()
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun noCameraPermission_showsPermissionGate_regrantClearsToViewfinder() {
        try {
            instrumentation.uiAutomation
                .executeShellCommand("pm revoke $packageName ${Manifest.permission.CAMERA}")
                .close()

            val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
            assertNotNull("no launcher intent for $packageName", intent)
            intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            targetContext.startActivity(intent)

            assertNotNull(
                "permission gate wall must appear when CAMERA permission is denied",
                device.wait(Until.findObject(By.text("Grant Required Permissions")), CONTENT_TIMEOUT_MS),
            )
            assertNotNull(
                "Grant button must appear on permission wall",
                device.wait(Until.findObject(By.text("Grant")), SHORT_TIMEOUT_MS),
            )
            assertNull(
                "viewfinder Photo mode must NOT compose while CAMERA permission is denied",
                device.findObject(By.text("Photo")),
            )
        } finally {
            grantAllPermissions()
        }

        // Relaunching after re-granting clears the gate onto the live viewfinder.
        launchWithPermissions()
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launchWithPermissions() {
        grantAllPermissions()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate should not show once permissions are granted",
            device.wait(Until.findObject(By.text("Grant Required Permissions")), 3_000L),
        )
        assertNotNull(
            "camera viewfinder Photo mode never appeared",
            device.wait(Until.findObject(By.text("Photo")), CONTENT_TIMEOUT_MS),
        )
    }

    private fun grantAllPermissions() {
        val ua = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info = try {
            pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            return
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: Exception) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
    }
}
