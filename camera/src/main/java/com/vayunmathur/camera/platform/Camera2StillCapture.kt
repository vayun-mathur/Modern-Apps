package com.vayunmathur.camera.platform

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.vayunmathur.camera.data.MediaStoreSaver
import com.vayunmathur.camera.data.saveProcessedStill
import com.vayunmathur.camera.data.saveStillBytes
import com.vayunmathur.camera.data.setLastCaptureUri
import com.vayunmathur.camera.domain.FlashSetting
import com.vayunmathur.camera.domain.StillFormat
import com.vayunmathur.camera.domain.StillFormatRouting
import com.vayunmathur.camera.domain.UltraHdrIntentPolicy
import com.vayunmathur.camera.platform.camera2.Camera2Session
import com.vayunmathur.camera.platform.camera2.captureFromRing
import com.vayunmathur.camera.platform.camera2.CapturedStill
import com.vayunmathur.camera.platform.camera2.StillOutputTag
import com.vayunmathur.camera.platform.camera2.StillEngineInput
import com.vayunmathur.camera.platform.camera2.ReprocessRingGate
import com.vayunmathur.camera.platform.camera2.StillEnginePolicy
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Camera2 migration Phase 4a: still-capture glue between the gated
 * [Camera2Session] and the existing save pipeline.
 *
 * Reuse, not fork: a Camera2 still lands through exactly the helpers the
 * CameraX in-memory paths already use — [stampStillBytes] stamps the
 * orientation (from the mapped `CaptureResult`/sensor rotation, via the
 * same `rawStillOrientationString` the Motion Photo path uses) plus GPS
 * into the HAL JPEG, [saveStillBytes] routes it to SAF/MediaStore, and
 * when AVIF is the chosen format the bytes are decoded once and encoded
 * through `StillEncoder` via [saveProcessedStill] (which owns the
 * AVIF/JPEG choice and its JPEG fallback), with `writeCaptureExif`
 * restoring the EXIF the JPEG re-encode dropped.
 *
 * Everything [StillEnginePolicy] excludes (night, processed/bokeh,
 * Motion Photo, burst, capture-for-result, non-PHOTO modes) never reaches
 * this file: [tryCaptureCamera2Still] returns false and the CameraX
 * router runs exactly as before.
 */

/** Registers the live gated Camera2 session (null when it leaves composition). */
internal fun CameraViewModel.registerCamera2Session(session: Camera2Session?) {
    activeCamera2Session = session
    if (session != null) {
        // A session bound after the user already rotated the phone
        // must not start from the portrait default.
        session.setCaptureDisplayRotationDegrees(captureDisplayRotationDegrees)
        // Zoom-locked modes (PANORAMA/PHOTOSPHERE) bind at 1x in the
        // session itself — the strongest guarantee, applied before the
        // capability refresh below re-asserts it — regardless of the
        // stored zoom ratio from Photo/other modes (which is kept).
        if (cameraModeMutable.value.isZoomLockedTo1x()) {
            session.setZoomRatio(ZOOM_LOCK_RATIO)
        }
        // A live session is the honest moment to publish whether its
        // analysis stream is carrying the mode's sink (QR scanner,
        // PhotoAnalyzer, ...); teardown clears the flag, so without this
        // the "scanning paused" banner survives a successful bind.
        onSessionBound()
        viewModelScope.launch { refreshCapabilities(session.characteristics.cameraId) }
    }
}

private fun FlashMode.toFlashSetting(): FlashSetting = when (this) {
    FlashMode.ON -> FlashSetting.ON
    FlashMode.OFF -> FlashSetting.OFF
    FlashMode.AUTO -> FlashSetting.AUTO
}

/**
 * Attempts the shutter press on Camera2. Returns true when Camera2 took
 * the shot (the caller must not also route it to CameraX); false means
 * the shot is CameraX's, for a policy reason or because no gated session
 * is live. The caller ([capturePhoto]) has already claimed the in-flight
 * flag; every outcome here clears it.
 */
internal fun CameraViewModel.tryCaptureCamera2Still(): Boolean {
    val session = activeCamera2Session ?: return false
    val input = StillEngineInput(
        mode = cameraModeMutable.value,
        hasJpegOutput = session.hasJpegOutput,
        nightRoute = nightPreviewActiveMutable.value || nightCaptureApplies(),
        processedRoute = warmthMutable.value != 0f || shadowsMutable.value != 0f,
        // The shared Motion Photo eligibility (CameraPhotoCapture): a plain
        // 4:3 PHOTO shot with no bake, the user's toggle on, and no effective
        // AVIF selection would route to Motion Photo, so it is excluded from
        // the direct Camera2 still. Read at capture time via
        // [motionPhotoEligible], so a settings change after bind is honoured
        // exactly as on the other route.
        motionPhotoRoute = motionPhotoEligible(),
        captureForResult = captureForResult,
        burst = burstActiveMutable.value,
    )
    // Depth-phase ring inputs: gate + facade reprocess + live ring output.
    val ringInput = input.copy(
        ringEnabled = ReprocessRingGate.ENABLED,
        reprocessSupported = session.reprocessSupported,
        hasRingOutput = session.hasRingOutput,
    )
    if (!StillEnginePolicy.usesCamera2(ringInput)) return false

    // Flash setting is the one control the preview effects do not push;
    // zoom/torch/EV/metering already live on the session.
    session.setFlashSetting(flashModeMutable.value.toFlashSetting())
    val mirrored = mirrorCaptures
    emitShutterFeedback()
    val stillCallback = object : Camera2Session.StillCallback {
            override fun onStillCaptured(still: CapturedStill) {
                onCamera2StillCaptured(still) { uri ->
                    isCapturingMutable.value = false
                    if (uri != null) setLastCaptureUri(uri)
                }
            }

            override fun onStillFailed(message: String) {
                Log.status("Camera2Still", "capture failed: $message")
                isCapturingMutable.value = false
                com.vayunmathur.library.util.AppMessages.show(
                    app.getString(com.vayunmathur.camera.R.string.camera_capture_failed)
                )
            }
        }
    // Ring first when the policy selects it; its runtime fallback to a
    // regular still lives inside captureFromRing. Night captures never
    // reach here (policy excludes the night route, Phase 6 is separate).
    // Ultra HDR intent mirrors CameraX exactly (see UltraHdrIntentPolicy):
    // capability-only, no separate user setting. The ring path reprocesses
    // to its JPEG output, so Ultra HDR applies to the direct still path;
    // an unsupported lens falls back to plain JPEG inside the session.
    val ultraHdrRequested = UltraHdrIntentPolicy.wantsUltraHdr(session.ultraHdrSupportedJpegR)
    val jpegQuality = captureJpegQuality()
    if (StillEnginePolicy.usesRing(ringInput)) {
        session.captureFromRing(callback = stillCallback, mirrored = mirrored, jpegQuality = jpegQuality)
    } else {
        session.capture(
            mirrored = mirrored, callback = stillCallback,
            ultraHdrRequested = ultraHdrRequested,
            jpegQuality = jpegQuality,
        )
    }
    return true
}

/** The still format settings ask for right now (read at capture/save time, never cached at bind). */
internal fun CameraViewModel.requestedStillFormat(): StillFormat =
    if (photoFormatMutable.value == PhotoFormat.AVIF) StillFormat.AVIF else StillFormat.JPEG

/** HAL JPEG quality for still captures: 100 when transcoding to AVIF to reduce double-lossy artifacts, else 95. */
internal fun CameraViewModel.captureJpegQuality(): Int =
    if (requestedStillFormat() == StillFormat.AVIF) {
        StillFormatRouting.AVIF_SOURCE_JPEG_QUALITY
    } else {
        StillFormatRouting.JPEG_QUALITY
    }

/**
 * Saves one Camera2 still through the shared routing. Blocking: call off
 * main. Shared with the Phase-6 NIGHT extension glue so an extension JPEG
 * lands through exactly this Phase-4a path (stamp/AVIF/MediaStore).
 *
 * Every Camera2 still entry funnels here — direct capture, the ring's
 * reprocess and direct-encode fallbacks, and the night extension — so
 * this one decision covers them all: AVIF goes through the EXIF-carrying
 * `StillEncoder` via [saveProcessedStill]; an Ultra HDR source (the
 * JPEG_R output tag, or a gain map sniffed in the bytes) under AVIF
 * lands as an AVIF `tmap` Ultra HDR (JPEG_R bytes on any gain-map
 * failure); JPEG-selected shots keep the stamped-JPEG landing untouched.
 */
internal fun CameraViewModel.saveCamera2Still(still: CapturedStill): Uri? {
    // Aspect-ratio crop: the selected ratio must shape the saved still
    // exactly as it shapes the preview box. A crop that actually cuts
    // pixels decodes the frame, centre-crops it in sensor space (see
    // AspectCrop) and lands through the processed encoder; a full-frame
    // selection keeps the byte-preserving routes below untouched. An
    // Ultra HDR (JPEG_R) still that needs cropping trades its gain map
    // for the crop, the same trade processed (bokeh/colour) stills make.
    // Guard: a ring/direct still whose reported size is unknown/zero
    // derives its dimensions from the actual JPEG buffer, never 0.
    val stillDims = com.vayunmathur.camera.domain.StillDimensions.firstValid(
        com.vayunmathur.camera.domain.StillDimensions(still.jpegWidth, still.jpegHeight),
        com.vayunmathur.camera.domain.StillDimensionParser.jpeg(still.jpegBytes),
    )
    val needsCrop = run {
        if (cameraModeMutable.value != CameraMode.PHOTO &&
            cameraModeMutable.value != CameraMode.PORTRAIT || stillDims == null
        ) {
            false
        } else {
            val ratio = currentCropAspectRatio()
            val rect = com.vayunmathur.camera.domain.AspectCrop.centerCropRect(
                stillDims.width, stillDims.height,
                still.metadata.rotationDegrees, ratio.numerator, ratio.denominator,
            )
            rect != null && !rect.isFullFrame(stillDims.width, stillDims.height)
        }
    }
    val decoded = if (needsCrop) {
        BitmapFactory.decodeByteArray(still.jpegBytes, 0, still.jpegBytes.size)
    } else {
        null
    }
    if (decoded != null) {
        val cropped = cropBitmapToSelectedAspect(decoded, still.metadata.rotationDegrees)
        if (cropped !== decoded) {
            try {
                val saved = saveProcessedStill(
                    cropped, still.metadata.rotationDegrees, still.jpegBytes,
                    mirrored = still.metadata.mirrored,
                ) ?: return null
                if (saved.format == com.vayunmathur.camera.domain.StillFormat.JPEG) {
                    // Baked output carries upright pixels: only the copied
                    // tags/GPS with a Normal orientation may be stamped.
                    // Otherwise the cropped pixels are still raw sensor
                    // pixels, so the tag must carry the flip itself.
                    if (saved.orientationBaked) {
                        writeCaptureExif(saved.uri, still.jpegBytes, 0)
                    } else {
                        writeRawCaptureExif(
                            saved.uri, still.jpegBytes,
                            still.metadata.rotationDegrees, mirrored = still.metadata.mirrored,
                        )
                    }
                }
                return saved.uri
            } finally {
                cropped.recycle()
                decoded.recycle()
            }
        }
        decoded.recycle()
    }
    val ultraHdrSource = still.tag == StillOutputTag.ULTRA_HDR_JPEG_R ||
        StillFormatRouting.isUltraHdrJpeg(still.jpegBytes)
    return when (StillFormatRouting.stillSaveRoute(requestedStillFormat(), ultraHdrSource)) {
        StillFormatRouting.StillSaveRoute.PROCESSED_ENCODER -> saveCamera2EncodedStill(still)
        StillFormatRouting.StillSaveRoute.AVIF_GAINMAP -> saveCamera2GainMapStill(still)
        StillFormatRouting.StillSaveRoute.JPEG_BYTES,
        StillFormatRouting.StillSaveRoute.ULTRA_HDR_JPEG_BYTES -> saveJpegStill(still)
    }
}

/**
 * The Ultra HDR AVIF landing: decode the JPEG_R once, extract the
 * gain map the HAL embedded, and encode base + gain map (`tmap`)
 * through the Rust mux. Any step that cannot produce a gain map
 * (older platform decode, mux failure) falls back to the JPEG_R
 * bytes, so an HDR shot never lands as an SDR-only AVIF.
 */
private fun CameraViewModel.saveCamera2GainMapStill(still: CapturedStill): Uri? {
    val bitmap = BitmapFactory.decodeByteArray(still.jpegBytes, 0, still.jpegBytes.size)
        ?: return saveJpegStill(still)
    try {
        val gainMap = extractGainMapFrame(bitmap) ?: return saveJpegStill(still)
        val saved = saveProcessedStill(
            bitmap, still.metadata.rotationDegrees, still.jpegBytes,
            mirrored = still.metadata.mirrored, gainMap = gainMap,
        ) ?: return saveJpegStill(still)
        return saved.uri
    } finally {
        bitmap.recycle()
    }
}

/**
 * Lands one captured Camera2 still, releasing the shutter first when the
 * landing is an AVIF encode. Once [still] is in memory its source JPEG
 * bytes are secured, so capture completion ([finishCapture] with a null
 * uri: shutter/next-shot readiness, countdown and exposure restore) must
 * not wait for the decode + EXIF build + ravif encode + MediaStore
 * insert: that runs on the bounded still-save queue (one encode at a
 * time, [CameraViewModel.stillSaveQueue]) and the gallery thumbnail
 * updates when the save lands, exactly like Motion Photos (#914). JPEG
 * and Ultra HDR byte landings are cheap and keep the inline path, as
 * does an AVIF shot arriving while every save slot is busy — the shot
 * still lands in the selected format, it just waits as before.
 */
internal fun CameraViewModel.onCamera2StillCaptured(
    still: CapturedStill,
    finishCapture: (Uri?) -> Unit,
) {
    val ultraHdrSource = still.tag == StillOutputTag.ULTRA_HDR_JPEG_R ||
        StillFormatRouting.isUltraHdrJpeg(still.jpegBytes)
    val avifRoute = StillFormatRouting.stillSaveRoute(requestedStillFormat(), ultraHdrSource)
    val avifEncode = avifRoute == StillFormatRouting.StillSaveRoute.PROCESSED_ENCODER ||
        avifRoute == StillFormatRouting.StillSaveRoute.AVIF_GAINMAP
    if (avifEncode && stillSaveQueue.tryReserve()) {
        finishCapture(null)
        stillSaveScope.launch(stillSaveDispatcher) {
            try {
                val uri = stillSaveMutex.withLock {
                    runCatching { saveCamera2Still(still) }
                        .onFailure { Log.error("Camera2Still", "background save failed", it) }
                        .getOrNull()
                }
                if (uri != null) {
                    setLastCaptureUri(uri)
                } else {
                    com.vayunmathur.library.util.AppMessages.show(
                        app.getString(com.vayunmathur.camera.R.string.camera_save_failed)
                    )
                }
            } finally {
                stillSaveQueue.release()
            }
        }
        return
    }
    viewModelScope.launch {
        val uri = withContext(Dispatchers.IO) {
            runCatching { saveCamera2Still(still) }
                .onFailure { Log.error("Camera2Still", "save failed", it) }
                .getOrNull()
        }
        if (uri == null) {
            com.vayunmathur.library.util.AppMessages.show(
                app.getString(com.vayunmathur.camera.R.string.camera_save_failed)
            )
        }
        finishCapture(uri)
    }
}

/** The AVIF landing for one Camera2 still: decode once, encode via [saveProcessedStill]. */
private fun CameraViewModel.saveCamera2EncodedStill(still: CapturedStill): Uri? {
    val rotation = still.metadata.rotationDegrees
    val bitmap = BitmapFactory.decodeByteArray(still.jpegBytes, 0, still.jpegBytes.size)
        ?: return saveJpegStill(still)
    try {
        val saved = saveProcessedStill(
            bitmap, rotation, still.jpegBytes, mirrored = still.metadata.mirrored,
        ) ?: return null
        if (saved.format == StillFormat.JPEG) {
            // The JPEG re-encode dropped the HAL EXIF; restore it from
            // the original frame. Baked (AVIF-fallback) pixels are already
            // upright/mirrored, so they take only a Normal orientation.
            if (saved.orientationBaked) {
                writeCaptureExif(saved.uri, still.jpegBytes, 0)
            } else {
                writeRawCaptureExif(
                    saved.uri, still.jpegBytes, rotation, mirrored = still.metadata.mirrored,
                )
            }
        }
        return saved.uri
    } finally {
        bitmap.recycle()
    }
}

/** The plain JPEG landing: stamp orientation/GPS, then route to SAF/MediaStore. */
private fun CameraViewModel.saveJpegStill(still: CapturedStill): Uri? {
    val stamped = stampStillBytes(
        still.jpegBytes, still.metadata.rotationDegrees, still.metadata.mirrored,
    )
    return saveStillBytes("IMG_${MediaStoreSaver.timestamp()}.jpg", stamped)
}
