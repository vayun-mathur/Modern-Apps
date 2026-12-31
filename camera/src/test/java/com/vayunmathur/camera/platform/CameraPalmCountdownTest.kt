package com.vayunmathur.camera.platform

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.camera.data.setTimerDuration
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class CameraPalmCountdownTest {
    private fun vm() = CameraViewModel(ApplicationProvider.getApplicationContext())

    @Test
    fun triggerPalmCountdownStartsThreeSecondTimerWithoutChangingManualTimerSetting() {
        val viewModel = vm()
        try {
            viewModel.setTimerDuration(TimerDuration.NONE)
            viewModel.cameraModeMutable.value = CameraMode.PHOTO
            viewModel.palmHoldProgressMutable.value = 0.85f

            viewModel.triggerPalmCountdown()
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertEquals(PALM_COUNTDOWN_SECONDS, viewModel.timerCountdown.value)
            assertEquals(0f, viewModel.palmHoldProgress.value)
            // Manual timer setting must stay untouched!
            assertEquals(TimerDuration.NONE, viewModel.timerDuration.value)

            // Second trigger while countdown is armed must not replace the active countdown.
            viewModel.timerCountdownMutable.value = 2
            viewModel.triggerPalmCountdown()
            assertEquals(2, viewModel.timerCountdown.value)

            // User can cancel mid-countdown normally.
            viewModel.cancelTimerCountdown()
            assertEquals(0, viewModel.timerCountdown.value)
            assertEquals(TimerDuration.NONE, viewModel.timerDuration.value)
        } finally {
            viewModel.cancelTimerCountdown()
        }
    }

    @Test
    fun triggerPalmCountdownIsIgnoredOutsidePhotoAndPortraitModes() {
        val viewModel = vm()
        try {
            for (mode in listOf(CameraMode.VIDEO, CameraMode.PANORAMA, CameraMode.PHOTOSPHERE, CameraMode.SLOW_MO)) {
                viewModel.cameraModeMutable.value = mode
                viewModel.triggerPalmCountdown()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                assertEquals(0, viewModel.timerCountdown.value, "palm countdown must not start in $mode")
            }

            // Allowed in PORTRAIT mode too.
            viewModel.cameraModeMutable.value = CameraMode.PORTRAIT
            viewModel.triggerPalmCountdown()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(PALM_COUNTDOWN_SECONDS, viewModel.timerCountdown.value)
        } finally {
            viewModel.cancelTimerCountdown()
        }
    }
}
