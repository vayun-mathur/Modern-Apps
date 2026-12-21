package com.vayunmathur.camera.ui

import android.content.ComponentName
import android.content.pm.ActivityInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.camera.MainActivity
import com.vayunmathur.camera.domain.CaptureRotation
import com.vayunmathur.camera.domain.LensFacing
import com.vayunmathur.camera.domain.PreviewTransform
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * Guards the rotation-in-place behaviour: the camera is portrait-locked, so
 * rotating the phone never rearranges the capture controls — only their icons
 * rotate (`deviceRotationForOrientation`), which equals the physical
 * `DisplayRotation` consumed by `CaptureRotation`.
 */
@RunWith(AndroidJUnit4::class)
class OrientationLayoutGuardTest {
    @Test
    fun activityStaysPortraitLockedSoLayoutNeverRotates() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val info =
            context.packageManager.getActivityInfo(
                ComponentName(context, MainActivity::class.java),
                0,
            )
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, info.screenOrientation)
    }

    @Test
    fun sensorAngleMapsToIconAndDisplayQuadrant() {
        // Upright, including the dead zones either side of 0/360.
        assertEquals(0, deviceRotationForOrientation(0))
        assertEquals(0, deviceRotationForOrientation(44))
        assertEquals(0, deviceRotationForOrientation(315))
        assertEquals(0, deviceRotationForOrientation(359))
        // 90° CW (right edge down) -> icon 270° CW == DisplayRotation.ROTATION_270
        assertEquals(270, deviceRotationForOrientation(45))
        assertEquals(270, deviceRotationForOrientation(90))
        assertEquals(270, deviceRotationForOrientation(134))
        // 180° (upside down) -> icon 180° == DisplayRotation.ROTATION_180
        assertEquals(180, deviceRotationForOrientation(135))
        assertEquals(180, deviceRotationForOrientation(180))
        assertEquals(180, deviceRotationForOrientation(224))
        // 90° CCW (left edge down) -> icon 90° CW == DisplayRotation.ROTATION_90
        assertEquals(90, deviceRotationForOrientation(225))
        assertEquals(90, deviceRotationForOrientation(270))
        assertEquals(90, deviceRotationForOrientation(314))
    }

    @Test
    fun unknownSensorAngleKeepsPreviousRotation() {
        assertNull(deviceRotationForOrientation(-1))
    }

    @Test
    fun stableIconRotationHoldsQuadrantAcrossBoundaryAndUnknown() {
        var icon = 0
        for (angle in listOf(40, 50, -1, 42, 48)) {
            icon = stableDeviceRotationForOrientation(angle, icon)!!
            assertEquals(0, icon, "angle=$angle")
        }
        // 55° CW is 10° past the 45° boundary -> commits 270° (ROTATION_270).
        icon = stableDeviceRotationForOrientation(55, icon)!!
        assertEquals(270, icon)
        icon = stableDeviceRotationForOrientation(40, icon)!!
        assertEquals(270, icon)
        icon = stableDeviceRotationForOrientation(-1, icon)!!
        assertEquals(270, icon)
        // 35° CW is 10° back inside portrait -> commits 0°.
        icon = stableDeviceRotationForOrientation(35, icon)!!
        assertEquals(0, icon)
    }

    @Test
    fun iconRotationMatchesCaptureDisplayRotationAndViewfinderAddsNoExtraTurn() {
        for ((angle, expectedDisplay) in listOf(0 to 0, 90 to 270, 180 to 180, 270 to 90)) {
            val icon = deviceRotationForOrientation(angle)!!
            assertEquals(expectedDisplay, icon, "angle=$angle")
            assertEquals(
                CaptureRotation.displayRotationForOrientationAngle(angle),
                CaptureRotation.displayRotationDegrees(icon),
                "capture display rotation must equal icon rotation at angle=$angle",
            )
            for (facing in LensFacing.entries) {
                val applied =
                    PreviewTransform.computeTextureAffine(
                        1600,
                        1200,
                        1200,
                        1600,
                        90,
                        expectedDisplay,
                        facing,
                    )
                assertEquals(
                    0,
                    applied?.rotationDegrees,
                    "viewfinder applied rotation at angle=$angle facing=$facing",
                )
            }
        }
    }

    @Test
    fun controlPlacementIdenticalAcrossOrientations() {
        for (rotation in listOf(0, 90, 180, 270)) {
            assertFalse(
                captureControlsSideBySide(rotation),
                "controls must stack identically at deviceRotation=$rotation",
            )
        }
    }
}
