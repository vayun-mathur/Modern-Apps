package com.vayunmathur.camera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.vayunmathur.camera.R
import com.vayunmathur.camera.platform.CameraViewModel
import com.vayunmathur.camera.platform.camera2.StillResolutionTarget
import com.vayunmathur.camera.platform.camera2AnalysisConsumer
import com.vayunmathur.camera.platform.dispatchWearPreviewBitmap
import com.vayunmathur.camera.platform.noteCamera2BindRequested
import com.vayunmathur.camera.platform.onCamera2NightPreviewFailed
import com.vayunmathur.camera.platform.onCamera2PreviewFailed
import com.vayunmathur.camera.platform.onCamera2SloMoFailed
import com.vayunmathur.camera.platform.registerCamera2ExtensionSession
import com.vayunmathur.camera.platform.registerCamera2HighSpeedSession
import com.vayunmathur.camera.platform.registerCamera2Session
import com.vayunmathur.camera.platform.registerCamera2SloMoControl
import com.vayunmathur.camera.platform.retrySessionBind
import com.vayunmathur.camera.platform.still.toCameraAspectRatio
import com.vayunmathur.library.ui.ErrorState

/**
 * The viewfinder surface itself: the gated Camera2 preview when the
 * Camera2 engine serves, otherwise the CameraX viewfinder (or the
 * bind-failed / black fallback box). Extracted verbatim from
 * [CameraPreviewBox]; overlays, effects and gestures stay with the caller.
 *
 * [screenshotFakePreview] is the screenshot/preview fake-provider seam: when
 * non-null it is drawn instead of every live surface and no Camera2/CameraX
 * session is touched. It defaults to null and no production caller passes it
 * — only `src/screenshotTest` fixtures (and Studio previews) may supply a
 * deterministic fake scene, so a fake frame can never appear on device.
 */
@Composable
internal fun CameraPreviewSurface(
    state: CameraScreenState,
    viewModel: CameraViewModel,
    previewModifier: Modifier,
    screenshotFakePreview: (@Composable (Modifier) -> Unit)? = null,
) {
    // No view-layer rotation: the preview stream's own texture transform
    // (PreviewTransform.computeTextureAffine, rotation 0 in view space)
    // is the single preview rotation, derived once from sensor vs window
    // display rotation. Rotating this surface again with the physical
    // device quadrant double-rotates the viewfinder — the phone's
    // holding already changed what the sensor sees, and the stream
    // already accounts for the window. Only the chrome glyphs rotate
    // with the device; captures keep their CaptureRotation decision.
    if (screenshotFakePreview != null) {
        screenshotFakePreview(previewModifier)
        return
    }
    val useCamera2Preview = state.useCamera2Preview
    val useCamera2NightPreview = state.useCamera2NightPreview
    val useCamera2SloMoPreview = state.useCamera2SloMoPreview
    val wearPreviewActive by viewModel.wearPreviewActive.collectAsState()
    val stillResolution =
        StillResolutionTarget(
            tier = state.bindPhotoResolution,
            aspectRatio = state.aspectRatio.toCameraAspectRatio(),
        )

    if (
        com.vayunmathur.camera.platform.camera2.RecordingPreviewPolicy
            .viewfinder(state.camera2Recording) ==
        com.vayunmathur.camera.platform.camera2.RecordingViewfinder.RECORDING
    ) {
        // The recording engine owns the camera; the recording preview's
        // own TextureView surface is the engine's preview target.
        Camera2RecordingPreview(viewModel = viewModel, modifier = previewModifier)
        return
    }

    if (useCamera2SloMoPreview) {
        // Camera2 slo-mo preview (piece 4): behind the slo-mo gate and
        // SloMoRecordingReadiness — not composed live until piece 6.
        val sloMoCamera2Id = state.selectedLens?.logicalCameraId.orEmpty()
        if (sloMoCamera2Id.isNotEmpty()) {
            Camera2SloMoPreview(
                cameraId = sloMoCamera2Id,
                lensFacing = state.selectedLens?.facing,
                onSessionChanged = { session ->
                    viewModel.registerCamera2HighSpeedSession(session)
                },
                onControlChanged = { control ->
                    viewModel.registerCamera2SloMoControl(control)
                },
                onError = { viewModel.onCamera2SloMoFailed(sloMoCamera2Id) },
                wearPreviewActive = wearPreviewActive,
                onWearPreviewBitmap = { bmp, rot -> viewModel.dispatchWearPreviewBitmap(bmp, rot) },
                modifier = previewModifier,
            )
        } else {
            Box(modifier = previewModifier.background(Color.Black), contentAlignment = Alignment.Center) {
                ErrorState(
                    title = stringResource(R.string.camera_bind_failed_title),
                    message = stringResource(R.string.camera_bind_failed_message),
                    retryLabel = stringResource(R.string.retry),
                    onRetry = { viewModel.retrySessionBind() },
                )
            }
        }
    }

    if (useCamera2NightPreview) {
        // Camera2 NIGHT extension preview: registers the live extension
        // session so the night shutter can serve from Camera2. Takes
        // precedence over both regular previews; a probe/configure
        // failure latches the bind and the branch below serves instead.
        val nightCamera2Id = state.selectedLens?.logicalCameraId.orEmpty()
        if (nightCamera2Id.isNotEmpty()) {
            Camera2NightPreview(
                cameraId = nightCamera2Id,
                lensFacing = state.selectedLens?.facing,
                onSessionChanged = { session ->
                    viewModel.registerCamera2ExtensionSession(session)
                },
                onError = { viewModel.onCamera2NightPreviewFailed(nightCamera2Id) },
                wearPreviewActive = wearPreviewActive,
                onWearPreviewBitmap = { bmp, rot -> viewModel.dispatchWearPreviewBitmap(bmp, rot) },
                stillResolution = stillResolution,
                modifier = previewModifier,
            )
        } else {
            Box(modifier = previewModifier.background(Color.Black), contentAlignment = Alignment.Center) {
                ErrorState(
                    title = stringResource(R.string.camera_bind_failed_title),
                    message = stringResource(R.string.camera_bind_failed_message),
                    retryLabel = stringResource(R.string.retry),
                    onRetry = { viewModel.retrySessionBind() },
                )
            }
        }
    }
    if (useCamera2Preview && !useCamera2NightPreview && !useCamera2SloMoPreview) {
        // Camera2 preview behind gate (CameraScreenState.useCamera2Preview, PHOTO only).
        // TextureView-backed, same overlay tree / RenderEffects below.
        // Guard: never compose with empty cameraId — fall back to CameraX black/error branch below.
        val camera2Id = state.selectedLens?.logicalCameraId.orEmpty()
        if (camera2Id.isNotEmpty()) {
            Camera2Preview(
                cameraId = camera2Id,
                lensFacing = state.selectedLens?.facing,
                zoomRatio = state.zoomRatio,
                torchOn = state.torchEnabled,
                exposureCompEv = state.exposureComp,
                flashSetting =
                    when (state.flashMode) {
                        com.vayunmathur.camera.platform.FlashMode.ON ->
                            com.vayunmathur.camera.domain.FlashSetting.ON
                        com.vayunmathur.camera.platform.FlashMode.AUTO ->
                            com.vayunmathur.camera.domain.FlashSetting.AUTO
                        com.vayunmathur.camera.platform.FlashMode.OFF ->
                            com.vayunmathur.camera.domain.FlashSetting.OFF
                    },
                onSessionChanged = { session ->
                    viewModel.registerCamera2Session(session)
                },
                // Analysis wiring: the stable dispatching consumer;
                // the per-mode sink behind it (luma/QR/motion, bokeh,
                // panorama, video motion) is installed by the screen
                // effects — see Camera2AnalysisGlue.
                analysisConsumer = viewModel.camera2AnalysisConsumer(),
                stillResolution = stillResolution,
                rawRingEnabled =
                    state.cameraMode == com.vayunmathur.camera.platform.CameraMode.PHOTO &&
                        state.bindNightModeActive,
                onError = { viewModel.onCamera2PreviewFailed(camera2Id) },
                onBindRequested = { viewModel.noteCamera2BindRequested() },
                modifier = previewModifier,
            )
        } else {
            Box(modifier = previewModifier.background(Color.Black), contentAlignment = Alignment.Center) {
                ErrorState(
                    title = stringResource(R.string.camera_bind_failed_title),
                    message = stringResource(R.string.camera_bind_failed_message),
                    retryLabel = stringResource(R.string.retry),
                    onRetry = { viewModel.retrySessionBind() },
                )
            }
        }
    }
    if (!useCamera2Preview && !useCamera2NightPreview && !useCamera2SloMoPreview) {
        if (state.sessionBindFailed) {
            // Bind exhausted its retries: a visible, retryable error instead
            // of parking on a black preview until the next mode/lens change.
            Box(modifier = previewModifier.background(Color.Black), contentAlignment = Alignment.Center) {
                ErrorState(
                    title = stringResource(R.string.camera_bind_failed_title),
                    message = stringResource(R.string.camera_bind_failed_message),
                    retryLabel = stringResource(R.string.retry),
                    onRetry = { viewModel.retrySessionBind() },
                )
            }
        } else {
            // Brief gap between a mode's teardown and the next session's first frame.
            // Show a plain black fill (no debug text) so the switch reads as instant.
            Box(modifier = previewModifier.background(Color.Black))
        }
    }
}
