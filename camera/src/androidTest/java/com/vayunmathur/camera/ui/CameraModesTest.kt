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
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Camera mode journey: grants CAMERA plus MIC, launches onto the viewfinder,
 * switches Photo -> Video -> Photo using the bottom family picker, and verifies
 * mode labels in both families.
 */
@RunWith(AndroidJUnit4::class)
class CameraModesTest {
    @Test
    fun switchPhotoToVideoAndBack_showsBothModeFamilies() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        grantAllRequestedPermissions(
            instrumentation.uiAutomation,
            targetContext.packageManager,
            packageName,
        )

        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "photo mode never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(MODE_PHOTO_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "portrait mode chip missing in photo family",
            device.wait(Until.findObject(By.text("Portrait")), SHORT_TIMEOUT_MS),
        )

        // Flip to the video side with the bottom picker ("Video modes").
        val videoPicker =
            device.wait(Until.findObject(By.desc(VIDEO_MODES_DESC)), CONTENT_TIMEOUT_MS)
                ?: device.wait(Until.findObject(By.desc(VIDEO_PICKER_FALLBACK)), SHORT_TIMEOUT_MS)
        assertNotNull("video picker never appeared; viewfinder did not load", videoPicker)
        videoPicker!!.click()
        assertNotNull(
            "video mode never appeared; the mode switch did not land",
            device.wait(Until.findObject(By.text(MODE_VIDEO_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "cinematic mode missing in video family",
            device.wait(Until.findObject(By.text("Cinematic")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "timelapse mode missing in video family",
            device.wait(Until.findObject(By.text("Timelapse")), SHORT_TIMEOUT_MS),
        )

        // Flip back to the photo family ("Photo modes").
        val photoPicker =
            device.wait(Until.findObject(By.desc(PHOTO_MODES_DESC)), CONTENT_TIMEOUT_MS)
                ?: device.wait(Until.findObject(By.desc(PHOTO_PICKER_FALLBACK)), SHORT_TIMEOUT_MS)
        assertNotNull("photo picker never appeared", photoPicker)
        photoPicker!!.click()
        assertNotNull(
            "photo mode did not return after switching back",
            device.wait(Until.findObject(By.text(MODE_PHOTO_LABEL)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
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
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val MODE_PHOTO_LABEL = "Photo"
        private const val MODE_VIDEO_LABEL = "Video"
        private const val VIDEO_MODES_DESC = "Video modes"
        private const val VIDEO_PICKER_FALLBACK = "Video"
        private const val PHOTO_MODES_DESC = "Photo modes"
        private const val PHOTO_PICKER_FALLBACK = "Camera"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
