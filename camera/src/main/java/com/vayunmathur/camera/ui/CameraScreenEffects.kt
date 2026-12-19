package com.vayunmathur.camera.ui

import android.content.Context
import com.vayunmathur.library.log.Log
import android.view.OrientationEventListener
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.vayunmathur.camera.platform.BokehAnalyzer
import com.vayunmathur.camera.platform.CameraMode
import com.vayunmathur.camera.platform.CameraViewModel
import com.vayunmathur.camera.platform.PhotoAnalyzer
import com.vayunmathur.camera.platform.addMotionFrame
import com.vayunmathur.camera.platform.applyExposureCompensation
import com.vayunmathur.camera.platform.clearBindFailuresOnResume
import com.vayunmathur.camera.platform.clearCamera2Fallback
import com.vayunmathur.camera.platform.clearCamera2NightFallback
import com.vayunmathur.camera.platform.applyImageCaptureFlashMode
import com.vayunmathur.camera.platform.enableTorch
import com.vayunmathur.camera.platform.onLuminance
import com.vayunmathur.camera.platform.onSessionBound
import com.vayunmathur.camera.platform.registerLevelSensor
import com.vayunmathur.camera.platform.refreshNightExtensionUsable
import com.vayunmathur.camera.platform.runSessionBindWithRetry
import com.vayunmathur.camera.platform.setCaptureDisplayRotationDegrees
import com.vayunmathur.camera.platform.setQrResult
import com.vayunmathur.camera.platform.setAnalysisSink
import com.vayunmathur.camera.platform.onSceneMotionSample
import com.vayunmathur.camera.platform.camera2.toBitmapFromPlanes
import com.vayunmathur.camera.platform.teardownSession
import com.vayunmathur.camera.platform.unregisterLevelSensor
import com.vayunmathur.camera.data.updateLocation
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

/**
 * All side-effects owned by [CameraScreen]: orientation tracking, one-shot VM sync,
 * analyzer selection, the PORTRAIT bokeh segmenter lifecycle, and unified session binding.
 * Behavior is identical to the previously inline effects; only the location moved.
 */
@Composable
internal fun CameraScreenEffects(
    state: CameraScreenState,
    viewModel: CameraViewModel,
    onCapture: () -> Unit,
) {
    val context = LocalContext.current
    val cameraMode = state.cameraMode
    val lensFacing = state.lensFacing
    val selectedLens = state.selectedLens
    val sessionKind = state.sessionKind
    val useNightPreview = state.useNightPreview
    val useCamera2Preview = state.useCamera2Preview
    val useCamera2NightPreview = state.useCamera2NightPreview
    val useCamera2SloMoPreview = state.useCamera2SloMoPreview

    // Publish the foreground route so MainActivity's hardware shutter and
    // WearCameraSync's remote ops work immediately on launch (SettingsPage
    // overrides to "settings" while open and restores "camera" on dispose).
    DisposableEffect(viewModel) {
        viewModel.foregroundRoute = "camera"
        onDispose {
            if (viewModel.foregroundRoute == "camera") viewModel.foregroundRoute = null
        }
    }

    // Collect hardware-shutter events (volume keys, Space, Esc) emitted by
    // MainActivity.onKeyDown and route them through the current mode's capture.
    val latestOnCapture by rememberUpdatedState(onCapture)
    LaunchedEffect(viewModel) {
        viewModel.shutterEvents.collect { latestOnCapture() }
    }

    // Tracks physical orientation to rotate the on-screen control icons, and
    // feeds the same quadrant to capture orientation: the activity is
    // portrait-locked, so this listener is the only live source of how the
    // user holds the phone (the window display rotation is always 0).
    DisposableEffect(Unit) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                // Unknown angle keeps the last rotation (helper returns
                // null); a boundary-straddling angle keeps the committed
                // quadrant until the device is well inside the next one.
                val iconRotation = stableDeviceRotationForOrientation(
                    orientation, state.deviceRotation,
                ) ?: return
                state.deviceRotation = iconRotation
                viewModel.setCaptureDisplayRotationDegrees(
                    com.vayunmathur.camera.domain.CaptureRotation
                        .displayRotationDegrees(iconRotation)
                )
            }
        }
        listener.enable()
        onDispose { listener.disable() }
    }

    LaunchedEffect(Unit) {
        viewModel.updateLocation()
    }

    // Lens facing / flash-unit changes flip the resolution (hardware <-> screen)
    // without a flashMode change, so they re-apply too; the session rebind that
    // follows picks the same resolution up in its ImageCapture builder.
    LaunchedEffect(state.flashMode, state.lensFacing, state.hasFlashUnit) {
        viewModel.applyImageCaptureFlashMode()
    }

    LaunchedEffect(state.torchEnabled) {
        viewModel.enableTorch(state.torchEnabled)
    }

    LaunchedEffect(state.exposureComp) {
        viewModel.applyExposureCompensation(state.exposureComp)
    }

    // Re-render (not close) the settings pane on mode switch: keep compatible panes, clear photo-only ones.
    LaunchedEffect(cameraMode) {
        if (effectiveSettingForMode(state.activeSetting, cameraMode) != state.activeSetting) {
            state.activeSetting = null
        }
    }

    // Recompute NIGHT extension usability off-main on lens/mode change.
    LaunchedEffect(lensFacing, selectedLens, cameraMode) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            viewModel.refreshNightExtensionUsable(cameraMode)
        }
    }
    LaunchedEffect(selectedLens, cameraMode) {
        viewModel.clearCamera2NightFallback()
    }

    // Analyzer selection for photo/pano/video modes (re-applied after session binds).
    LaunchedEffect(cameraMode, lensFacing, selectedLens, state.photoSessionActive) {
        when {
            cameraMode == CameraMode.SLOW_MO -> {
                state.maskBitmap = null
                viewModel.setAnalysisSink(null)
                viewModel.setQrResult(null)
            }
            cameraMode == CameraMode.PORTRAIT -> {
                // Bokeh sink lifecycle (create/close) managed by DisposableEffect below.
            }
            cameraMode == CameraMode.PANORAMA || cameraMode == CameraMode.PHOTOSPHERE -> {
                state.maskBitmap = null
                // Converted bitmaps off the Camera2 analysis stream;
                // offerFrame takes ownership and recycles undelivered
                // previous bitmaps (no leak across threads).
                viewModel.setAnalysisSink { frame ->
                    frame.toBitmapFromPlanes()?.let { bmp ->
                        viewModel.panoramaEngine.offerFrame(bmp, frame.rotationDegrees)
                    }
                }
            }
            state.isVideoType -> {
                state.maskBitmap = null
                val motion = com.vayunmathur.camera.platform.VideoMotionAnalyzer { sample ->
                    viewModel.onSceneMotionSample(sample)
                }
                viewModel.setAnalysisSink { frame -> motion.onYPlane(frame.yPlane) }
            }
            state.isPhotoType -> {
                state.maskBitmap = null
                // QR/barcode scanning lives inside PHOTO (stock-camera
                // style; also the pre-Camera2-removal CameraX behaviour):
                // the QrBarcodeScanner core decodes off the same Camera2
                // analysis stream, throttled on the analysis executor —
                // never the capture thread, never blocking the shutter.
                // A hit lands in the shared qrResult flow, so the
                // non-modal open/copy chip and the FIDO/eSIM/Wi-Fi action
                // cards render exactly as before, dismissible, above the
                // shutter row. PhotoAnalyzer keeps luma (night detection)
                // and Motion-Photo copies; its own QR decode is off here
                // so each frame is binarized once.
                val scanner = com.vayunmathur.camera.platform.QrBarcodeScanner(
                    scanIntervalMs = {
                        if (viewModel.wearPreviewActive.value) {
                            com.vayunmathur.camera.platform.QR_SCAN_INTERVAL_WEAR_PREVIEW_MS
                        } else {
                            com.vayunmathur.camera.platform.QR_SCAN_INTERVAL_MS
                        }
                    },
                ) { text, _ ->
                    viewModel.setQrResult(text)
                }
                val analyzer = PhotoAnalyzer(
                    onLuminance = { viewModel.onLuminance(it) },
                    onQrDetected = { viewModel.setQrResult(it) },
                    // Motion-Photo ring buffer only in plain PHOTO mode, gated
                    // on Motion Photo actually being enabled so we never convert
                    // full analysis bitmaps only to immediately recycle them.
                    onMotionFrame = if (cameraMode == CameraMode.PHOTO) {
                        { bmp, ts, rot -> viewModel.addMotionFrame(bmp, ts, rot) }
                    } else null,
                    decodeQr = false,
                    isMotionPhotoEnabled = { viewModel.motionPhotoDuration.value.isEnabled },
                )
                viewModel.setAnalysisSink { frame ->
                    analyzer.onAnalysisFrame(frame)
                    // Scanner only in plain PHOTO: PORTRAIT/PANORAMA keep
                    // their capture-first framing (and PANORAMA installs
                    // its own sink above), matching the old ambient scope.
                    if (cameraMode == CameraMode.PHOTO) {
                        scanner.onAnalysisFrame(frame)
                    }
                }
            }
            else -> {
                state.maskBitmap = null
                viewModel.setAnalysisSink(null)
                viewModel.setQrResult(null)
            }
        }
    }

    // Owns the PORTRAIT bokeh segmenter so it is closed (and its mask recycled) on mode change.
    // Keyed on photoSessionActive (re-attach after a rebind) and lensFacing (front/back changes
    // the frame orientation/mirroring the analyzer must apply).
    // Runs on dedicated bokeh executor so main thread stays free for preview rendering.
    // Final capture ImageCapture is still max-res – only analysis is capped.
    // Mask callback comes from bokeh thread; post recycle+set to main to avoid racing with
    // the RenderEffect reading the previous Bitmap on the UI thread.
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    DisposableEffect(cameraMode, state.photoSessionActive, lensFacing, selectedLens) {
        val analyzer = if (cameraMode == CameraMode.PORTRAIT) {
            BokehAnalyzer(
                context,
                isFrontFacing = lensFacing == android.hardware.camera2.CameraMetadata.LENS_FACING_FRONT
            ) { mask ->
                Log.dev("BokehDebug", "mask arrived ${mask.width}x${mask.height} recycled=${mask.isRecycled}")
                if (mask.isRecycled) return@BokehAnalyzer
                mainHandler.post {
                    // If mask was recycled while message queued, drop it
                    if (mask.isRecycled) {
                        Log.dev("BokehDebug", "mask recycled before post ran")
                        return@post
                    }
                    val prev = state.maskBitmap
                    if (prev != null && prev !== mask && !prev.isRecycled) {
                        try {
                            prev.recycle()
                        } catch (e: IllegalStateException) {
                            Log.dev("BokehDebug", "Failed to recycle previous mask bitmap", e)
                        }
                    }
                    state.maskBitmap = mask
                    Log.dev("BokehDebug", "mask stored ${mask.width}x${mask.height}")
                }
            }.also { bokeh ->
                // Converted bitmaps off the Camera2 analysis stream,
                // rotated by the frame's metadata (BokehAnalyzer.onFrame).
                viewModel.setAnalysisSink { frame ->
                    frame.toBitmapFromPlanes()?.let { bmp ->
                        bokeh.onFrame(bmp, frame.rotationDegrees)
                    }
                }
            }
        } else null
        onDispose {
            // Only detach what this effect attached. It also keys on lensFacing, which the
            // analyzer-selection effect above does not, so an unconditional clear stripped
            // PhotoAnalyzer off the photo stream on every camera flip.
            if (analyzer != null) {
                viewModel.setAnalysisSink(null)
                analyzer.close()
            }
            // Post recycle to avoid racing with graphicsLayer reading maskBitmap
            mainHandler.post {
                state.maskBitmap?.let { bmp ->
                    if (!bmp.isRecycled) {
                        try {
                            bmp.recycle()
                        } catch (e: IllegalStateException) {
                            Log.dev("BokehDebug", "Failed to recycle disposed mask bitmap", e)
                        }
                    }
                }
                state.maskBitmap = null
            }
        }
    }

    // Unified session binding, made lifecycle-aware so the camera is released on background.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, state.levelEnabled) {
        if (!state.levelEnabled) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.registerLevelSensor()
            try { awaitCancellation() } finally { viewModel.unregisterLevelSensor() }
        }
    }
    // Each STARTED entry re-arms bind failures so a latched failure never sticks across resume.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.clearBindFailuresOnResume()
            awaitCancellation()
        }
    }
    // Codec/audio-device/mirror are fixed at bind time (held in bindTimeSettings while recording);
    // ZSL capture mode is also bind-time for PHOTO.
    val zslCompatible by viewModel.zslCompatible.collectAsState()
    val zslKey = if (sessionKind == SessionKind.PHOTO) zslCompatible else null
    val bindSettings by viewModel.bindTimeSettings.collectAsState()
    LaunchedEffect(cameraMode, lensFacing, selectedLens, sessionKind, useNightPreview, useCamera2Preview, useCamera2NightPreview, useCamera2SloMoPreview, zslKey, bindSettings, state.sessionBindRetry, lifecycleOwner) {
        if (useCamera2Preview || useCamera2NightPreview || useCamera2SloMoPreview) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.sessionBindFailedMutable.value = false
                viewModel.clearCamera2Fallback()
                viewModel.teardownSession()
                viewModel.photoSessionActiveMutable.value =
                    sessionKind == SessionKind.PHOTO || sessionKind == SessionKind.PORTRAIT ||
                    sessionKind == SessionKind.PANORAMA
                viewModel.onSessionBound()
                viewModel.videoSessionActiveMutable.value = sessionKind == SessionKind.VIDEO
                viewModel.highSpeedActiveMutable.value = sessionKind == SessionKind.HIGH_SPEED
                viewModel.nightPreviewActiveMutable.value = useCamera2NightPreview
                try { awaitCancellation() } finally { viewModel.teardownSession() }
            }
            Log.dev("NightPreview", "CameraScreen repeatOnLifecycle block EXIT – lifecycle dropped below STARTED")
            return@LaunchedEffect
        }
    }
}
