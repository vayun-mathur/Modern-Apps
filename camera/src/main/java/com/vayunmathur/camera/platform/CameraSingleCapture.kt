package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.vayunmathur.camera.R
import com.vayunmathur.camera.data.setLastCaptureUri
import com.vayunmathur.camera.domain.StillFormat
import com.vayunmathur.camera.domain.StillFormatRouting
import com.vayunmathur.camera.domain.still.ColorAdjustments
import com.vayunmathur.camera.domain.still.PixelOrientation
import com.vayunmathur.camera.domain.still.StillProcessingSpec
import com.vayunmathur.camera.domain.still.StillSourceTag
import com.vayunmathur.camera.platform.camera2.Camera2Session
import com.vayunmathur.camera.platform.camera2.CapturedStill
import com.vayunmathur.camera.platform.still.StillPipeline
import com.vayunmathur.camera.platform.still.StillProcessRequest
import com.vayunmathur.camera.platform.still.buildStillProcessingSpec
import com.vayunmathur.camera.platform.still.captureStillMeta
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Resolved per-shot state for one single capture. */
private data class SingleCapturePlan(
    val warmth: Float,
    val shadows: Float,
    val mirror: Boolean,
    val bokeh: Boolean,
    val strength: Float,
    /** Transient still exposure (night override or full manual split), or null. */
    val nightExposure: NightExposure?,
    /** Exposure for the long-exposure countdown overlay, or null. */
    val exposureNanos: Long?,
) {
    val requiresEffects: Boolean get() = bokeh || warmth != 0f || shadows != 0f
}

internal fun CameraViewModel.captureSinglePhoto() {
    val session =
        activeCamera2Session ?: run {
            isCapturingMutable.value = false
            return
        }
    isCapturingMutable.value = true
    val plan = buildSingleCapturePlan()
    if (plan.nightExposure != null) {
        session.setManualExposure(plan.nightExposure.nanos, plan.nightExposure.iso)
    }
    runSingleCapture(session, plan)
}

private fun CameraViewModel.buildSingleCapturePlan(): SingleCapturePlan {
    val stop = CameraViewModel.EXPOSURE_TIME_STOPS[exposureTimeIndexMutable.value]
    val nightExposure =
        if (nightCaptureApplies() && !nightPreviewActiveMutable.value) {
            computeNightExposure()
        } else {
            null
        }
    val stillExposure =
        nightExposure ?: currentExposureSplit()
            ?.takeIf { it.stillOverrideRequired }
            ?.let { NightExposure(it.stillNanos, it.stillIso) }
    return SingleCapturePlan(
        warmth = warmthMutable.value,
        shadows = shadowsMutable.value,
        mirror = mirrorCaptures,
        bokeh = cameraModeMutable.value == CameraMode.PORTRAIT,
        strength = blurStrengthMutable.value,
        nightExposure = stillExposure,
        exposureNanos = stop.nanos ?: nightExposure?.nanos,
    )
}

/** Runs the single capture described by [plan] on [session]. */
private fun CameraViewModel.runSingleCapture(
    session: Camera2Session,
    plan: SingleCapturePlan,
) {
    if (plan.exposureNanos != null && plan.exposureNanos >= CameraViewModel.NIGHT_TARGET_EXPOSURE_NANOS) {
        startLongExposureCountdown(plan.exposureNanos)
    }

    fun finishCapture(uri: Uri?) {
        screenFlashActiveMutable.value = false
        isCapturingMutable.value = false
        stopLongExposureCountdown()
        if (plan.nightExposure != null) applyManualControls()
        if (uri != null) setLastCaptureUri(uri)
    }

    session.capture(
        displayRotationDegrees = captureDisplayRotationSnapshot(),
        mirrored = plan.mirror,
        jpegQuality = captureJpegQuality(),
        callback =
            object : Camera2Session.StillCallback {
                override fun onStillCaptured(still: CapturedStill) {
                    screenFlashActiveMutable.value = false
                    emitShutterFeedback()
                    if (plan.requiresEffects) {
                        launchProcessedSingleSave(plan, still, ::finishCapture)
                    } else {
                        onCamera2StillCaptured(still) { uri -> finishCapture(uri) }
                    }
                }

                override fun onStillFailed(message: String) {
                    Log.error("CameraViewModel", "Single capture failed: $message")
                    AppMessages.show(app.getString(R.string.camera_capture_failed))
                    finishCapture(null)
                }
            },
    )
}

private fun CameraViewModel.launchProcessedSingleSave(
    plan: SingleCapturePlan,
    still: CapturedStill,
    finishCapture: (Uri?) -> Unit,
) {
    if (stillSaveQueue.tryReserve()) {
        finishCapture(null)
        stillSaveScope.launch(stillSaveDispatcher) {
            try {
                val uri =
                    stillSaveMutex.withLock {
                        runCatching { processSingleFrame(plan, still.jpegBytes, still.metadata.rotationDegrees) }
                            .onFailure { Log.error("CameraViewModel", "Single capture save failed", it) }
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
                runCatching { processSingleFrame(plan, still.jpegBytes, still.metadata.rotationDegrees) }
                    .onFailure { Log.error("CameraViewModel", "Single capture save failed", it) }
                    .getOrNull()
            }
        if (uri == null) {
            AppMessages.show(app.getString(R.string.camera_save_failed))
        }
        finishCapture(uri)
    }
}

/** Delegates processed single-frame decode, bokeh/colour, crop, encode, EXIF, and save to [StillPipeline]. */
private fun CameraViewModel.processSingleFrame(
    plan: SingleCapturePlan,
    sourceJpeg: ByteArray,
    degrees: Int,
): Uri? {
    val ultraHdrSource = StillFormatRouting.isUltraHdrJpeg(sourceJpeg)
    val spec =
        buildStillProcessingSpec(
            isUltraHdrSource = ultraHdrSource,
            portraitBokeh = plan.bokeh,
            colorAdjustments = ColorAdjustments(plan.warmth, plan.shadows),
        ).copy(portraitBlurStrength = plan.strength)
    val request =
        StillProcessRequest(
            sourceJpeg = sourceJpeg,
            orientation = PixelOrientation.Sensor(degrees, plan.mirror),
            spec = spec,
            meta =
                captureStillMeta(
                    tag = if (ultraHdrSource) StillSourceTag.ULTRA_HDR_JPEG_R else StillSourceTag.JPEG,
                ),
        )
    return StillPipeline.processAndSaveStill(this, request)?.uri
}

/**
 * Capture path for the system `IMAGE_CAPTURE` intent. Writes a full-resolution JPEG
 * to `EXTRA_OUTPUT` when supplied, or returns a downscaled thumbnail Bitmap.
 */
fun CameraViewModel.capturePhotoForResult(
    onSaved: (Bitmap?) -> Unit,
    onError: () -> Unit,
) {
    val split = currentExposureSplit()?.takeIf { it.stillOverrideRequired }
    val session = activeCamera2Session
    if (split == null || session == null || isCapturingMutable.value) {
        capturePhotoForResultInternal(onSaved, onError)
        return
    }
    session.setManualExposure(split.stillNanos, split.stillIso)
    capturePhotoForResultInternal(
        { bitmap ->
            applyManualControls()
            onSaved(bitmap)
        },
        {
            applyManualControls()
            onError()
        },
    )
}

internal fun CameraViewModel.capturePhotoForResultInternal(
    onSaved: (Bitmap?) -> Unit,
    onError: () -> Unit,
) {
    val session = activeCamera2Session ?: return onError()
    if (isCapturingMutable.value) return
    isCapturingMutable.value = true
    val outputUri = resultOutputUri

    if (cameraModeMutable.value == CameraMode.PORTRAIT || warmthMutable.value != 0f || shadowsMutable.value != 0f) {
        capturePhotoForResultProcessed(session, outputUri, onSaved, onError)
        return
    }

    session.capture(
        displayRotationDegrees = captureDisplayRotationSnapshot(),
        mirrored = mirrorCaptures,
        callback =
            object : Camera2Session.StillCallback {
                override fun onStillCaptured(still: CapturedStill) {
                    isCapturingMutable.value = false
                    if (outputUri != null) {
                        writePlainCaptureForResult(still, outputUri, onSaved, onError)
                    } else {
                        deliverCaptureForResultThumbnail(still, onSaved, onError)
                    }
                }

                override fun onStillFailed(message: String) {
                    isCapturingMutable.value = false
                    Log.error("CameraViewModel", "IMAGE_CAPTURE capture failed: $message")
                    onError()
                }
            },
    )
}

private fun CameraViewModel.writePlainCaptureForResult(
    still: CapturedStill,
    outputUri: Uri,
    onSaved: (Bitmap?) -> Unit,
    onError: () -> Unit,
) {
    viewModelScope.launch {
        val wrote =
            withContext(Dispatchers.IO) {
                try {
                    val processed =
                        StillPipeline.processStill(
                            this@writePlainCaptureForResult,
                            StillProcessRequest(
                                sourceJpeg = still.jpegBytes,
                                orientation =
                                    PixelOrientation.Sensor(
                                        still.metadata.rotationDegrees,
                                        still.metadata.mirrored,
                                    ),
                                spec = StillProcessingSpec(format = StillFormat.JPEG),
                                meta = captureStillMeta(),
                            ),
                        ) ?: return@withContext false
                    app.contentResolver.openOutputStream(outputUri)?.use { out ->
                        out.write(processed.bytes)
                    } != null
                } catch (e: java.io.IOException) {
                    Log.error("CameraViewModel", "IMAGE_CAPTURE to EXTRA_OUTPUT failed", e)
                    false
                } catch (e: SecurityException) {
                    Log.error("CameraViewModel", "IMAGE_CAPTURE to EXTRA_OUTPUT failed", e)
                    false
                } catch (e: IllegalArgumentException) {
                    Log.error("CameraViewModel", "IMAGE_CAPTURE to EXTRA_OUTPUT failed", e)
                    false
                }
            }
        if (wrote) onSaved(null) else onError()
    }
}

private fun CameraViewModel.deliverCaptureForResultThumbnail(
    still: CapturedStill,
    onSaved: (Bitmap?) -> Unit,
    onError: () -> Unit,
) {
    val mirror = mirrorCaptures
    val thumbnail =
        try {
            val decoded =
                decodeSubsampledBitmap(still.jpegBytes, RESULT_THUMBNAIL_MAX_SIDE)
                    ?: error("Could not decode captured frame")
            downscaledThumbnail(decoded, still.metadata.rotationDegrees, mirror)
        } catch (e: IllegalStateException) {
            Log.error("CameraViewModel", "IMAGE_CAPTURE thumbnail decode failed", e)
            onError()
            return
        } catch (e: IllegalArgumentException) {
            Log.error("CameraViewModel", "IMAGE_CAPTURE thumbnail decode failed", e)
            onError()
            return
        }
    onSaved(thumbnail)
}

/**
 * [capturePhotoForResult] for a shot that needs portrait bokeh or colour adjustments baked in.
 */
internal fun CameraViewModel.capturePhotoForResultProcessed(
    session: Camera2Session,
    outputUri: Uri?,
    onSaved: (Bitmap?) -> Unit,
    onError: () -> Unit,
) {
    val warmth = warmthMutable.value
    val shadows = shadowsMutable.value
    val mirror = mirrorCaptures
    val bokeh = cameraModeMutable.value == CameraMode.PORTRAIT
    val strength = blurStrengthMutable.value

    session.capture(
        displayRotationDegrees = captureDisplayRotationSnapshot(),
        mirrored = mirror,
        callback =
            object : Camera2Session.StillCallback {
                override fun onStillCaptured(still: CapturedStill) {
                    val orientation = PixelOrientation.Sensor(still.metadata.rotationDegrees, mirror)
                    val spec =
                        StillProcessingSpec(
                            format = StillFormat.JPEG,
                            colorAdjustments = ColorAdjustments(warmth, shadows),
                            portraitBokeh = bokeh,
                            portraitBlurStrength = strength,
                        )
                    viewModelScope.launch {
                        val result =
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    renderResultOutput(still.jpegBytes, orientation, spec, outputUri)
                                }
                            }
                        isCapturingMutable.value = false
                        result.fold(
                            onSuccess = { onSaved(it) },
                            onFailure = {
                                Log.error("CameraViewModel", "Processed IMAGE_CAPTURE failed", it)
                                onError()
                            },
                        )
                    }
                }

                override fun onStillFailed(message: String) {
                    isCapturingMutable.value = false
                    Log.error("CameraViewModel", "Processed IMAGE_CAPTURE capture failed: $message")
                    onError()
                }
            },
    )
}

private fun CameraViewModel.renderResultOutput(
    sourceJpeg: ByteArray,
    orientation: PixelOrientation,
    spec: StillProcessingSpec,
    outputUri: Uri?,
): Bitmap? {
    if (outputUri != null) {
        val processed =
            StillPipeline.processStill(
                this,
                StillProcessRequest(
                    sourceJpeg = sourceJpeg,
                    orientation = orientation,
                    spec = spec,
                    meta = captureStillMeta(),
                ),
            ) ?: error("Could not process captured frame")
        val wrote =
            app.contentResolver.openOutputStream(outputUri)?.use { out ->
                out.write(processed.bytes)
                true
            } ?: false
        if (!wrote) error("Could not write to EXTRA_OUTPUT")
        return null
    }
    val decodeTarget = if (spec.portraitBokeh) RESULT_THUMBNAIL_MAX_SIDE * 2 else RESULT_THUMBNAIL_MAX_SIDE
    val decoded =
        decodeSubsampledBitmap(sourceJpeg, decodeTarget)
            ?: error("Could not decode captured frame")
    val upright = StillPipeline.orientUprightOnce(decoded, orientation)
    val adjusted =
        (
            if (spec.portraitBokeh) {
                stillBokeh.render(
                    upright,
                    0,
                    spec.portraitBlurStrength,
                    spec.colorAdjustments.warmth,
                    spec.colorAdjustments.shadows,
                    mirror = false,
                )
            } else {
                null
            }
        ) ?: applyColorAdjustments(upright, spec.colorAdjustments.warmth, spec.colorAdjustments.shadows, mirror = false)
    val thumb = uprightCopy(adjusted, 0, RESULT_THUMBNAIL_MAX_SIDE)
    adjusted.recycle()
    return thumb
}

private const val RESULT_THUMBNAIL_MAX_SIDE = 512
