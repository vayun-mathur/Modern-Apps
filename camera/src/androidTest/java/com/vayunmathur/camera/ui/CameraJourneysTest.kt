package com.vayunmathur.camera.ui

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
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Emulator journeys through the capture modes: each mode switch rebinds a
 * Camera2 session on the emulator's virtual camera, exercising the session
 * and capture code paths end to end.
 */
@RunWith(AndroidJUnit4::class)
class CameraJourneysTest {
    private fun launch(device: UiDevice): String {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)!!
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(
            "photo mode never appeared",
            device.wait(Until.findObject(By.text("Photo")), TIMEOUT_MS),
        )
        return packageName
    }

    private fun tapText(
        device: UiDevice,
        text: String,
    ): Boolean {
        val node = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS) ?: return false
        node.click()
        return true
    }

    private fun tapShutter(
        device: UiDevice,
        vararg preferredDescs: String,
    ) {
        for (desc in preferredDescs) {
            val node = device.wait(Until.findObject(By.desc(desc)), SHORT_TIMEOUT_MS)
            if (node != null) {
                node.click()
                return
            }
        }
        device.click(device.displayWidth / 2, (device.displayHeight * 0.82).toInt())
    }

    @Test
    fun modeJourneyAcrossPhotoFamily() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val pkg = launch(device)
        tapText(device, "Portrait")
        assertNotNull(device.wait(Until.findObject(By.text("Portrait")), TIMEOUT_MS))
        tapText(device, "Sphere")
        assertNotNull(device.wait(Until.findObject(By.text("Sphere")), TIMEOUT_MS))
        tapText(device, "Pano")
        assertNotNull(device.wait(Until.findObject(By.text("Pano")), TIMEOUT_MS))
        tapText(device, "Photo")
        assertNotNull(device.wait(Until.findObject(By.text("Photo")), TIMEOUT_MS))
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun photoCaptureJourney() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val pkg = launch(device)
        tapShutter(device, "Take photo")
        assertNotNull(device.wait(Until.findObject(By.text("Photo")), TIMEOUT_MS))
        assertEquals(pkg, device.currentPackageName)
    }

    @Test
    fun videoRecordJourney() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val pkg = launch(device)
        val picker =
            device.wait(Until.findObject(By.desc("Video modes")), TIMEOUT_MS)
                ?: device.wait(Until.findObject(By.desc("Video")), SHORT_TIMEOUT_MS)
        assertNotNull("video picker missing", picker)
        picker!!.click()
        assertNotNull(device.wait(Until.findObject(By.text("Video")), TIMEOUT_MS))
        tapText(device, "Timelapse")
        tapText(device, "Cinematic")
        tapText(device, "Video")
        tapShutter(device, "Start recording")
        Thread.sleep(2_000)
        tapShutter(device, "Stop recording")
        assertNotNull(device.wait(Until.findObject(By.text("Video")), TIMEOUT_MS))
        assertEquals(pkg, device.currentPackageName)
    }

    private fun grantAll(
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
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
    }
}
