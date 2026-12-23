package com.vayunmathur.camera.platform

import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.vayunmathur.camera.R
import com.vayunmathur.camera.data.setLastCaptureUri
import com.vayunmathur.camera.domain.FlashSetting
import com.vayunmathur.camera.domain.StillDimensionParser
import com.vayunmathur.camera.domain.StillDimensions
import com.vayunmathur.camera.domain.StillFormat
import com.vayunmathur.camera.domain.StillFormatRouting
import com.vayunmathur.camera.domain.UltraHdrIntentPolicy
import com.vayunmathur.camera.domain.still.PixelOrientation
import com.vayunmathur.camera.domain.still.StillSaveStage
import com.vayunmathur.camera.domain.still.planStillPipeline
import com.vayunmathur.camera.platform.camera2.Camera2Session
import com.vayunmathur.camera.platform.camera2.CapturedStill
import com.vayunmathur.camera.platform.camera2.ReprocessRingGate
import com.vayunmathur.camera.platform.camera2.StillEngineInput
import com.vayunmathur.camera.platform.camera2.StillEnginePolicy
import com.vayunmathur.camera.platform.camera2.StillOutputTag
import com.vayunmathur.camera.platform.camera2.captureFromRing
import com.vayunmathur.camera.platform.still.StillPipeline
import com.vayunmathur.camera.platform.still.StillProcessRequest
import com.vayunmathur.camera.platform.still.buildStillProcessingSpec
import com.vayunmathur.camera.platform.still.captureStillMeta
import com.vayunmathur.camera.platform.still.toStillSourceTag
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Registers the live gated Camera2 session (null when it leaves composition). */
internal fun CameraViewModel.registerCamera2Session(session: Camera2Session?) {
    activeCamera2Session = session
    if (session != null) {
        session.setCaptureDisplayRotationDegrees(captureDisplayRotationDegrees)
        if (cameraModeMutable.value.isZoomLockedTo1x()) {
            session.setZoomRatio(ZOOM_LOCK_RATIO)
        }
        onSessionBound()
        viewModelScope.launch { refreshCapabilities(session.characteristics.cameraId) }
    }
}

private fun FlashMode.toFlashSetting(): FlashSetting =
    when (this) {
        FlashMode.ON -> FlashSetting.ON
        FlashMode.OFF -> FlashSetting.OFF
        FlashMode.AUTO -> FlashSetting.AUTO
    }

/**
 * Attempts the shutter press on Camera2. Returns true when Camera2 took the shot;
 * false means the shot routes to one of the specialized Camera2 capture paths.
 * The caller ([capturePhoto]) has already claimed the in-flight flag; every outcome
 * here clears it.
 */
internal fun CameraViewModel.tryCaptureCamera2Still(): Boolean {
    val session = activeCamera2Session ?: return false
    val input =
        StillEngineInput(
            mode = cameraModeMutable.value,
            hasJpegOutput = session.hasJpegOutput,
            nightRoute = nightPreviewActiveMutable.value || nightCaptureApplies(),
            processedRoute = warmthMutable.value != 0f || shadowsMutable.value != 0f,
            motionPhotoRoute = motionPhotoEligible(),
            captureForResult = captureForResult,
            burst = burstActiveMutable.value,
            manualExposureOverride = stillExposureOverrideRequired(),
        )
    val ringInput =
        input.copy(
            ringEnabled = ReprocessRingGate.ENABLED,
            reprocessSupported = session.reprocessSupported,
            hasRingOutput = session.hasRingOutput,
            flashActive = flashModeMutable.value != FlashMode.OFF,
        )
    if (!StillEnginePolicy.usesCamera2(ringInput)) return false

    session.setFlashSetting(flashModeMutable.value.toFlashSetting())
    val mirrored = mirrorCaptures
    emitShutterFeedback()
    val stillCallback =
        object : Camera2Session.StillCallback {
            override fun onStillCaptured(still: CapturedStill) {
                screenFlashActiveMutable.value = false
                onCamera2StillCaptured(still) { uri ->
                    isCapturingMutable.value = false
                    if (uri != null) setLastCaptureUri(uri)
                }
            }

            override fun onStillFailed(message: String) {
                Log.status("Camera2Still", "capture failed: $message")
                screenFlashActiveMutable.value = false
                isCapturingMutable.value = false
                AppMessages.show(app.getString(R.string.camera_capture_failed))
            }
        }
    val ultraHdrRequested = UltraHdrIntentPolicy.wantsUltraHdr(session.ultraHdrSupportedJpegR)
    val jpegQuality = captureJpegQuality()
    // Shutter-time snapshot: read synchronously here so the session
    // executor cannot plan this shot with a later listener quadrant.
    val displayRotation = captureDisplayRotationSnapshot()
    if (StillEnginePolicy.usesRing(ringInput)) {
        session.captureFromRing(
            callback = stillCallback,
            displayRotationDegrees = displayRotation,
            mirrored = mirrored,
            jpegQuality = jpegQuality,
        )
    } else {
        session.capture(
            displayRotationDegrees = displayRotation,
            mirrored = mirrored,
            callback = stillCallback,
            ultraHdrRequested = ultraHdrRequested,
            jpegQuality = jpegQuality,
        )
    }
    return true
}

/** The still format settings ask for right now (read at capture/save time, never cached at bind). */
internal fun CameraViewModel.requestedStillFormat(): StillFormat =
    if (photoFormatMutable.value == PhotoFormat.AVIF) StillFormat.AVIF else StillFormat.JPEG

/** HAL JPEG quality for still captures: 100 when transcoding to AVIF, else 95. */
internal fun CameraViewModel.captureJpegQuality(): Int =
    if (requestedStillFormat() == StillFormat.AVIF) {
        StillFormatRouting.AVIF_SOURCE_JPEG_QUALITY
    } else {
        StillFormatRouting.JPEG_QUALITY
    }

/**
 * Saves one Camera2 still through the unified [StillPipeline]. Blocking: call off main.
 * Shared across direct capture, ring reprocess/fallback, burst, video snapshot, and
 * night-extension captures.
 */
internal fun CameraViewModel.saveCamera2Still(
    still: CapturedStill,
    ultraHdrSourceOverride: Boolean? = null,
    dimensionsOverride: StillDimensions? = null,
): Uri? {
    val ultraHdrSource =
        ultraHdrSourceOverride ?: (
            still.tag == StillOutputTag.ULTRA_HDR_JPEG_R ||
                StillFormatRouting.isUltraHdrJpeg(still.jpegBytes)
        )
    val dims = dimensionsOverride ?: StillDimensions(still.jpegWidth, still.jpegHeight).takeIf { it.isValid }
    val request =
        StillProcessRequest(
            sourceJpeg = still.jpegBytes,
            orientation =
                PixelOrientation.Sensor(
                    rotationDegrees = still.metadata.rotationDegrees,
                    mirrored = still.metadata.mirrored,
                ),
            spec = buildStillProcessingSpec(isUltraHdrSource = ultraHdrSource),
            meta = captureStillMeta(tag = still.tag.toStillSourceTag()),
            sourceDimensions = dims,
        )
    return StillPipeline.processAndSaveStill(this, request)?.uri
}

/**
 * Lands one captured Camera2 still, releasing the shutter early onto the bounded
 * [CameraViewModel.stillSaveQueue] whenever [planStillPipeline] selects a decoded
 * or Ultra HDR AVIF encode. Cheap byte pass-through landings (and queue-full shots)
 * save inline.
 */
internal fun CameraViewModel.onCamera2StillCaptured(
    still: CapturedStill,
    finishCapture: (Uri?) -> Unit,
) {
    val ultraHdrSource =
        still.tag == StillOutputTag.ULTRA_HDR_JPEG_R ||
            StillFormatRouting.isUltraHdrJpeg(still.jpegBytes)
    val orientation =
        PixelOrientation.Sensor(
            rotationDegrees = still.metadata.rotationDegrees,
            mirrored = still.metadata.mirrored,
        )
    val dims =
        StillDimensions.firstValid(
            StillDimensions(still.jpegWidth, still.jpegHeight),
            StillDimensionParser.jpeg(still.jpegBytes),
        )
    val stage =
        planStillPipeline(
            spec = buildStillProcessingSpec(isUltraHdrSource = ultraHdrSource),
            orientation = orientation,
            hasGainMap = ultraHdrSource,
            frameDimensions = dims,
            avifAvailable = StillEncoder.isAvifAvailable(),
        )
    if (stage != StillSaveStage.PASS_THROUGH_JPEG && stillSaveQueue.tryReserve()) {
        finishCapture(null)
        stillSaveScope.launch(stillSaveDispatcher) {
            try {
                val uri =
                    stillSaveMutex.withLock {
                        runCatching { saveCamera2Still(still, ultraHdrSource, dims) }
                            .onFailure { Log.error("Camera2Still", "background save failed", it) }
                            .getOrNull()
                    }
                if (uri != null) {
                    setLastCaptureUri(uri)
                } else {
                    AppMessages.show(app.getString(R.string.camera_save_failed))
                }
            } finally {
                stillSaveQueue.release()
            }
        }
        return
    }
    viewModelScope.launch {
        val uri =
            withContext(Dispatchers.IO) {
                runCatching { saveCamera2Still(still, ultraHdrSource, dims) }
                    .onFailure { Log.error("Camera2Still", "save failed", it) }
                    .getOrNull()
            }
        if (uri == null) {
            AppMessages.show(app.getString(R.string.camera_save_failed))
        }
        finishCapture(uri)
    }
}
