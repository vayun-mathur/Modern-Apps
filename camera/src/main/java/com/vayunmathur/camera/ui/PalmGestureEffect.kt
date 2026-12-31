package com.vayunmathur.camera.ui

import android.hardware.camera2.CameraMetadata
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import com.vayunmathur.camera.platform.CameraMode
import com.vayunmathur.camera.platform.CameraViewModel
import com.vayunmathur.camera.platform.PalmGestureAnalyzer
import com.vayunmathur.camera.platform.triggerPalmCountdown

/**
 * Lifecycle-managed host for [PalmGestureAnalyzer]: attaches to `viewModel.palmAnalysisTap` only
 * while the user has enabled palm gesture shutter in PHOTO or PORTRAIT mode, and tears down both
 * tap and native [com.vayunmathur.library.ml.PalmDetector] cleanly on disable or screen dispose.
 */
@Composable
internal fun PalmGestureEffect(
    state: CameraScreenState,
    viewModel: CameraViewModel,
    onCountdownCapture: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val latestCapture by rememberUpdatedState(onCountdownCapture)
    val eligibleMode = state.cameraMode == CameraMode.PHOTO || state.cameraMode == CameraMode.PORTRAIT
    val active = state.palmGestureEnabled && eligibleMode

    LaunchedEffect(active) {
        if (!active) {
            viewModel.palmHoldProgressMutable.value = 0f
        }
    }

    DisposableEffect(active, viewModel) {
        if (!active) {
            viewModel.palmAnalysisTap = null
            onDispose {}
        } else {
            val analyzer =
                PalmGestureAnalyzer(
                    appContext = context.applicationContext,
                    executor = viewModel.palmExecutor,
                    isFrontFacing = { viewModel.lensFacing.value == CameraMetadata.LENS_FACING_FRONT },
                    isEnabled = { viewModel.palmGestureEnabled.value },
                    isModeEligible = {
                        val m = viewModel.cameraMode.value
                        m == CameraMode.PHOTO || m == CameraMode.PORTRAIT
                    },
                    isBusy = {
                        viewModel.timerCountdown.value > 0 ||
                            viewModel.isCapturing.value ||
                            viewModel.burstActive.value
                    },
                    onProgress = { progress ->
                        viewModel.palmHoldProgressMutable.value = progress
                    },
                    onTriggered = {
                        mainHandler.post {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            val custom = latestCapture
                            if (custom != null) {
                                viewModel.triggerPalmCountdown(onCapture = custom)
                            } else {
                                viewModel.triggerPalmCountdown()
                            }
                        }
                    },
                )
            viewModel.palmAnalysisTap = { frame -> analyzer.offerFrame(frame) }
            onDispose {
                viewModel.palmAnalysisTap = null
                analyzer.close()
                viewModel.palmHoldProgressMutable.value = 0f
            }
        }
    }
}
