package com.vayunmathur.camera.platform

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.vayunmathur.camera.data.MediaStoreSaver
import com.vayunmathur.camera.data.setLastCaptureUri
import com.vayunmathur.camera.domain.still.PixelOrientation
import com.vayunmathur.camera.domain.still.StillProcessingSpec
import com.vayunmathur.camera.domain.still.StillSourceTag
import com.vayunmathur.camera.platform.still.StillPipeline
import com.vayunmathur.camera.platform.still.StillProcessRequest
import com.vayunmathur.camera.platform.still.captureStillMeta
import com.vayunmathur.camera.platform.still.selectedStillCropAspect
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Shutter-timer countdown tick (1s). */
internal const val TIMER_TICK_MS = 1000L

/** Automatic countdown length (seconds) fired by an open-palm gesture without changing manual timer. */
internal const val PALM_COUNTDOWN_SECONDS = 3

/** Poll step while waiting for AE to converge before a ZSL capture. */
private const val AE_CONVERGENCE_POLL_MS = 50L

/**
 * Longest the shutter waits for AE convergence before a ZSL capture. AE normally
 * reconverges in a few hundred ms after a lighting change; past this the shot is
 * taken anyway (a slightly-off exposure beats a dead shutter, e.g. under flickering
 * light where AE keeps searching).
 */
private const val AE_CONVERGENCE_TIMEOUT_MS = 1200L

/** Warm-up delay while the front-camera white screen flash illuminates the subject and AE settles. */
private const val SCREEN_FLASH_WARMUP_MS = 350L

/**
 * Whether [state] (a CameraMetadata.CONTROL_AE_STATE_*) means the newest ZSL-buffered
 * frame is exposed for the current scene. CONVERGED is the steady state; LOCKED is the
 * user's own AE lock, whose exposure is intentional. A null state (the HAL hasn't
 * reported yet, so the ring buffer can't hold a stale frame either) doesn't gate.
 * SEARCHING / PRECAPTURE / FLASH_REQUIRED mean AE hasn't settled on this scene yet:
 * the buffer's newest converged frame still carries the previous scene's exposure,
 * which is the intermittent strong overexposure seen in auto mode.
 */
internal fun aeStateReadyForCapture(state: Int?): Boolean =
    when (state) {
        null,
        android.hardware.camera2.CameraMetadata.CONTROL_AE_STATE_CONVERGED,
        android.hardware.camera2.CameraMetadata.CONTROL_AE_STATE_LOCKED,
        -> true
        else -> false
    }

/** True when the preview's AE has converged (or never reported) for this scene. */
internal fun CameraViewModel.isAeConvergedForCapture(): Boolean = aeStateReadyForCapture(lastAeState)

/**
 * Waits until AE reports convergence, bounded by [timeoutMs]. Only meaningful for a
 * ZSL-bound still capture: the regular pipeline runs its own precapture convergence,
 * so it never waits. Returns false on timeout (the caller captures anyway).
 */
internal suspend fun CameraViewModel.awaitAeConvergence(timeoutMs: Long = AE_CONVERGENCE_TIMEOUT_MS): Boolean {
    if (!stillCaptureIsZsl() || isAeConvergedForCapture()) return true
    return withTimeoutOrNull(timeoutMs) {
        while (!isAeConvergedForCapture()) delay(AE_CONVERGENCE_POLL_MS)
        true
    } ?: false
}

fun CameraViewModel.takePhoto() {
    // Second tap cancels an armed timer, mirroring toggleRecording().
    if (timerCountdownMutable.value > 0) {
        cancelTimerCountdown()
        return
    }
    if (isCapturingMutable.value || burstActiveMutable.value) return
    val timer = timerDurationMutable.value
    if (timer.seconds > 0) {
        timerCountdownJob =
            viewModelScope.launch {
                for (i in timer.seconds downTo 1) {
                    timerCountdownMutable.value = i
                    kotlinx.coroutines.delay(TIMER_TICK_MS)
                }
                timerCountdownMutable.value = 0
                timerCountdownJob = null
                capturePhoto()
            }
    } else {
        capturePhoto()
    }
}

/**
 * Starts a one-shot countdown (default 3 seconds) triggered by the offline open-palm gesture without
 * modifying the user's persisted [CameraViewModel.timerDuration] setting. Ignored if a countdown,
 * capture, or burst is already active, or outside PHOTO/PORTRAIT modes.
 */
fun CameraViewModel.triggerPalmCountdown(
    seconds: Int = PALM_COUNTDOWN_SECONDS,
    onCapture: () -> Unit = { capturePhoto() },
) {
    if (seconds <= 0) return
    val mode = cameraModeMutable.value
    if (mode != CameraMode.PHOTO && mode != CameraMode.PORTRAIT) return
    if (timerCountdownMutable.value > 0 || isCapturingMutable.value || burstActiveMutable.value) return
    palmHoldProgressMutable.value = 0f
    timerCountdownJob =
        viewModelScope.launch {
            for (i in seconds downTo 1) {
                timerCountdownMutable.value = i
                kotlinx.coroutines.delay(TIMER_TICK_MS)
            }
            timerCountdownMutable.value = 0
            timerCountdownJob = null
            onCapture()
        }
}

internal fun CameraViewModel.capturePhoto() {
    if (isCapturingMutable.value || burstActiveMutable.value) return
    // When the NIGHT extension preview owns the camera, activeCamera2Session is
    // null and activeCamera2ExtensionSession serves the shutter directly.
    if (activeCamera2ExtensionSession != null) {
        isCapturingMutable.value = true
        if (tryCaptureCamera2NightExtension()) return
        if (activeCamera2Session == null) {
            isCapturingMutable.value = false
            return
        }
    }
    val session = activeCamera2Session ?: return
    // Claim in-flight synchronously so a second shutter tap (or a stacked
    // timer firing) can't start a concurrent capture.
    isCapturingMutable.value = true
    applyImageCaptureFlashMode()
    if (shouldUseScreenFlashNow()) {
        screenFlashActiveMutable.value = true
        viewModelScope.launch {
            delay(SCREEN_FLASH_WARMUP_MS)
            if (!isCapturingMutable.value || activeCamera2Session !== session) {
                screenFlashActiveMutable.value = false
                return@launch
            }
            dispatchClaimedCapture(session)
        }
        return
    }
    dispatchClaimedCapture(session)
}

/** True when this front-camera capture should illuminate the display before exposing. */
internal fun CameraViewModel.shouldUseScreenFlashNow(): Boolean {
    val setting =
        when (flashModeMutable.value) {
            FlashMode.ON -> com.vayunmathur.camera.domain.FlashSetting.ON
            FlashMode.AUTO -> com.vayunmathur.camera.domain.FlashSetting.AUTO
            FlashMode.OFF -> com.vayunmathur.camera.domain.FlashSetting.OFF
        }
    val resolution =
        com.vayunmathur.camera.domain.FlashModePolicy.resolve(
            facing =
                if (lensFacingMutable.value == android.hardware.camera2.CameraMetadata.LENS_FACING_FRONT) {
                    com.vayunmathur.camera.domain.LensFacing.FRONT
                } else {
                    com.vayunmathur.camera.domain.LensFacing.BACK
                },
            hasFlashUnit = hasFlashUnitMutable.value,
            setting = setting,
        )
    if (resolution != com.vayunmathur.camera.domain.FlashResolution.SCREEN) return false
    return when (flashModeMutable.value) {
        FlashMode.ON -> true
        FlashMode.AUTO ->
            lowLightDetectedMutable.value ||
                lastAeState == android.hardware.camera2.CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED
        FlashMode.OFF -> false
    }
}

private fun CameraViewModel.dispatchClaimedCapture(session: com.vayunmathur.camera.platform.camera2.Camera2Session) {
    // Plain stills take the direct Camera2 route; everything
    // StillEnginePolicy excludes (night/processed/Motion/burst/result/manual)
    // routes to its dedicated Camera2 path below.
    if (tryCaptureCamera2Still()) return
    // A ring (ZSL) press reprocesses the newest converged frame. While AE
    // is still searching after a lighting change that frame is exposed
    // for the previous scene, so hold the shutter until AE converges —
    // zero added latency in steady light, where it already has.
    if (stillCaptureIsZsl() && flashModeMutable.value == FlashMode.OFF && !isAeConvergedForCapture()) {
        viewModelScope.launch {
            awaitAeConvergence()
            // Teardown claims the flag while we wait; a dead session must not capture.
            if (!isCapturingMutable.value || activeCamera2Session !== session) return@launch
            routeAndCapture()
        }
    } else {
        routeAndCapture()
    }
}

/** Routes the claimed shutter press to its capture path (see [routeStillCapture]). */
private fun CameraViewModel.routeAndCapture() {
    when (routeStillCapture()) {
        StillRoute.NIGHT -> captureNightPhoto()
        StillRoute.MOTION_PHOTO -> captureMotionPhoto()
        StillRoute.SINGLE -> captureSinglePhoto()
    }
}

/** Which capture path a shutter press takes; chosen by [routeStillCapture]. */
internal enum class StillRoute { SINGLE, NIGHT, MOTION_PHOTO }

/**
 * Picks the capture path for a shutter press. Choosing [StillRoute.MOTION_PHOTO] reserves a
 * [CameraViewModel.motionSaveQueue] slot, which the Motion Photo path releases once its save
 * lands; with every slot taken by earlier shots still encoding, the press takes a plain still
 * instead of waiting (#914).
 */
internal fun CameraViewModel.routeStillCapture(): StillRoute =
    when {
        // Night Sight mode (or auto-engaged night): the preview is bound with the vendor NIGHT
        // extension, so a plain single capture through that ImageCapture lets the vendor pipeline
        // produce the multi-frame night image.
        nightPreviewActiveMutable.value -> StillRoute.SINGLE
        nightCaptureApplies() -> StillRoute.NIGHT
        // A Motion Photo still must carry the manual exposure; with a long shutter the
        // preview runs a capped split, so take the single path that locks the full
        // exposure for the shot instead of inheriting the preview's.
        stillExposureOverrideRequired() -> StillRoute.SINGLE
        !motionPhotoEligible() -> StillRoute.SINGLE
        motionSaveQueue.tryReserve() -> StillRoute.MOTION_PHOTO
        else -> {
            Log.status(
                "CameraViewModel",
                "${motionSaveQueue.pending} Motion Photos still saving; taking a plain still instead",
            )
            StillRoute.SINGLE
        }
    }

/**
 * Whether a shot takes the night path (multi-frame burst, or the single-frame long-exposure
 * override): night mode active, exposure fully auto and flash off. The night paths lock AE off
 * (CONTROL_AE_MODE_OFF) with a forced long exposure, which breaks flash metering/timing and
 * double-exposes (issue #721); with flash on the shot stays an instant flash photo with no
 * long-exposure countdown overlay. Also requires a non-ZSL ImageCapture: a ZSL capture returns
 * a frame buffered before the AE lock, so a night shot fired in the moment before the session
 * rebinds without ZSL (see [CameraViewModel.zslCompatible]) takes a plain photo instead (#914).
 */
internal fun CameraViewModel.nightCaptureApplies(): Boolean {
    val nightAuto = nightModeActive.value && isExposureAuto()
    return nightAuto && flashModeMutable.value == FlashMode.OFF && !stillCaptureIsZsl()
}

/** True when the live Camera2 session holds a hardware-reprocessable YUV ZSL ring output. */
internal fun CameraViewModel.stillCaptureIsZsl(): Boolean =
    activeCamera2Session?.let { it.hasRingOutput && it.reprocessSupported } == true

/**
 * Motion Photo for plain PHOTO captures (no warmth/shadows bake, not capturing for a caller).
 * Only at the native 4:3 ratio: the motion still is saved as raw JPEG bytes (to preserve the
 * Ultra HDR gain map + motion trailer), which can't carry CameraX's crop. For other ratios the
 * single-shot path saves a cropped JPEG.
 *
 * The user's on/off setting gates first (off = plain stills always).
 * Every still format can carry the clip (JPEG trailer, AVIF XMP item +
 * trailer, JPEG fallback when AVIF has no native encoder), so the format
 * never precludes the diversion. Both this router and the Camera2 route
 * in [tryCaptureCamera2Still] call this, so the decision is read once,
 * at capture time, on every route.
 */
internal fun CameraViewModel.motionPhotoEligible(): Boolean =
    com.vayunmathur.camera.domain.MotionPhotoEligibility.isEligible(
        com.vayunmathur.camera.domain.MotionPhotoInputs(
            enabled = motionPhotoDurationMutable.value.isEnabled,
            plainPhoto = cameraModeMutable.value == CameraMode.PHOTO && !captureForResult,
            noBake = warmthMutable.value == 0f && shadowsMutable.value == 0f,
            nativeFourThree = aspectRatioMutable.value == AspectRatioOption.RATIO_4_3,
        ),
    )

/**
 * Starts a press-and-hold burst: standard single-frame captures fired back-to-back (one in
 * flight at a time) with `IMG_<ts>_BURSTn` names, until [stopBurst] or [CameraViewModel.BURST_MAX]
 * is reached. Uses the plain capture path (no night/manual special-casing).
 */
fun CameraViewModel.startBurst() {
    if (burstActiveMutable.value || isCapturingMutable.value) return
    // A burst is immediate: an armed shutter timer no longer applies.
    cancelTimerCountdown()
    val session = activeCamera2Session ?: return
    // Mark both in-flight: a single capture must not start mid-burst and a burst must not
    // start mid-capture. Releasing the shutter always goes through finishBurst().
    isCapturingMutable.value = true
    burstActiveMutable.value = true
    burstCountMutable.value = 0
    // Long manual shutter: lock the full still exposure for the burst's frames (the
    // live preview otherwise runs the capped split) and restore it when the burst ends.
    val burstSplit = currentExposureSplit()?.takeIf { it.stillOverrideRequired }
    var burstExposureLocked = false

    fun finishBurst() {
        burstActiveMutable.value = false
        isCapturingMutable.value = false
        if (burstExposureLocked) {
            burstExposureLocked = false
            applyManualControls()
        }
    }

    // One shutter-time snapshot for the whole burst: every frame is
    // planned with the quadrant the press started in.
    val burstDisplayRotation = captureDisplayRotationSnapshot()

    fun shootNext(n: Int) {
        if (!burstActiveMutable.value || n > CameraViewModel.BURST_MAX) {
            finishBurst()
            return
        }
        // Every frame lands through saveCamera2Still, which routes the
        // selected format (AVIF via the processed encoder, JPEG/JPEG_R
        // as bytes) exactly like a plain single.
        session.capture(
            displayRotationDegrees = burstDisplayRotation,
            mirrored = mirrorCaptures,
            jpegQuality = captureJpegQuality(),
            callback =
                object : com.vayunmathur.camera.platform.camera2.Camera2Session.StillCallback {
                    override fun onStillCaptured(still: com.vayunmathur.camera.platform.camera2.CapturedStill) {
                        viewModelScope.launch {
                            val uri =
                                kotlinx.coroutines.withContext(Dispatchers.IO) {
                                    runCatching { saveCamera2Still(still) }
                                        .onFailure { Log.error("CameraViewModel", "Burst frame $n save failed", it) }
                                        .getOrNull()
                                }
                            burstCountMutable.value = n
                            uri?.let { setLastCaptureUri(it) }
                            shootNext(n + 1)
                        }
                    }

                    override fun onStillFailed(message: String) {
                        Log.error("CameraViewModel", "Burst frame $n failed: $message")
                        shootNext(n + 1)
                    }
                },
        )
    }

    if (burstSplit != null) {
        session.setManualExposure(burstSplit.stillNanos, burstSplit.stillIso)
        burstExposureLocked = true
    }
    shootNext(1)
}

/**
 * A captured Motion Photo still waiting for its clip: the JPEG bytes, the ring-buffer frames
 * drained at capture time (owned by the request and recycled once the save finishes), and the
 * capture-time orientation, mirroring and file name, so a camera flip or a later shot while
 * this one waits in the queue can't change how it is saved.
 */
internal class MotionSaveRequest(
    val jpegBytes: ByteArray,
    val frames: List<CameraViewModel.MotionFrame>,
    val rotationDegrees: Int,
    val mirrored: Boolean,
    val displayName: String,
)

fun CameraViewModel.stopBurst() {
    // Release path for the press-and-hold gesture: only clears the loop flag. The in-flight
    // frame's save callback finishes the sequence (finishBurst) so a release between frames
    // still lands the shot already exposing.
    burstActiveMutable.value = false
}

/** Appends an analysis frame to the Motion-Photo ring buffer, trimming by age then count. */
fun CameraViewModel.addMotionFrame(
    bitmap: Bitmap,
    timestampNanos: Long,
    rotationDegrees: Int,
) {
    // Motion Photo off: buffer nothing. This call takes ownership of the
    // bitmap, so recycle it rather than leak it.
    if (!motionPhotoDurationMutable.value.isEnabled) {
        bitmap.recycle()
        return
    }
    synchronized(motionLock) {
        motionFrames.addLast(CameraViewModel.MotionFrame(bitmap, timestampNanos, rotationDegrees))
        val windowNanos = motionPhotoDurationMutable.value.seconds * 1_000_000_000L
        val cutoff = timestampNanos - windowNanos
        while (motionFrames.size > 1 && motionFrames.first().timestampNanos < cutoff) {
            motionFrames.removeFirst().bitmap.recycle()
        }
        val maxFrames =
            (
                motionPhotoDurationMutable.value.seconds *
                    CameraViewModel.MOTION_FRAMES_PER_SECOND
            ).coerceAtMost(CameraViewModel.MOTION_MAX_FRAMES_HARD_CAP)
        while (motionFrames.size > maxFrames) {
            motionFrames.removeFirst().bitmap.recycle()
        }
    }
}

internal fun CameraViewModel.drainMotionFrames(): List<CameraViewModel.MotionFrame> =
    synchronized(motionLock) {
        val list = motionFrames.toList()
        motionFrames.clear()
        list
    }

internal fun CameraViewModel.clearMotionFrames() =
    synchronized(motionLock) {
        motionFrames.forEach { it.bitmap.recycle() }
        motionFrames.clear()
    }

/**
 * Captures a Motion Photo: the still (captured in-memory so its bytes can carry the trailer) plus
 * the buffered ring-buffer frames encoded to a short MP4 and appended as a Google Motion Photo
 * trailer. Falls back to saving the plain still if no frames are buffered or encoding fails.
 * The still may be Ultra HDR (gain map preserved); the appended clip is SDR at analysis resolution.
 *
 * The caller ([routeStillCapture]) has already reserved a [CameraViewModel.motionSaveQueue] slot.
 * The shutter is released as soon as the still is in memory; the clip is built and saved in the
 * background by [onMotionStillCaptured] (#914).
 */
internal fun CameraViewModel.captureMotionPhoto() {
    val session =
        activeCamera2Session ?: run {
            motionSaveQueue.release()
            isCapturingMutable.value = false
            return
        }
    isCapturingMutable.value = true
    // Name, mirroring and orientation are fixed at the shutter press, not when the save runs.
    // The extension follows the effective motion format (AVIF stays AVIF).
    val displayName =
        com.vayunmathur.camera.domain.StillFormatRouting.displayName(
            MediaStoreSaver.timestamp(),
            com.vayunmathur.camera.domain.StillFormatRouting.effectiveFormat(
                requestedStillFormat(),
                StillEncoder.isAvifAvailable(),
                motionPhoto = true,
            ),
        )
    val mirrored = mirrorCaptures
    // Ask for the JPEG_R output exactly like the direct still path, so a
    // Motion Photo shot can also be Ultra HDR: the gain map is extracted
    // from these bytes in [assembleAndSaveMotionPhoto] (AVIF gain-map
    // encode first, motion trailer appended last) and is never dropped
    // for the clip.
    val ultraHdrRequested =
        com.vayunmathur.camera.domain.UltraHdrIntentPolicy.wantsUltraHdr(
            session.ultraHdrSupportedJpegR,
        )
    session.capture(
        displayRotationDegrees = captureDisplayRotationSnapshot(),
        mirrored = mirrored,
        ultraHdrRequested = ultraHdrRequested,
        jpegQuality = captureJpegQuality(),
        callback =
            object : com.vayunmathur.camera.platform.camera2.Camera2Session.StillCallback {
                override fun onStillCaptured(still: com.vayunmathur.camera.platform.camera2.CapturedStill) {
                    screenFlashActiveMutable.value = false
                    emitShutterFeedback()
                    onMotionStillCaptured(
                        MotionSaveRequest(
                            still.jpegBytes,
                            drainMotionFrames(),
                            still.metadata.rotationDegrees,
                            mirrored,
                            displayName,
                        ),
                    )
                }

                override fun onStillFailed(message: String) {
                    Log.error("CameraViewModel", "Motion Photo capture failed; falling back to still: $message")
                    screenFlashActiveMutable.value = false
                    motionSaveQueue.release()
                    isCapturingMutable.value = false
                    captureSinglePhoto()
                }
            },
    )
}

/**
 * The Motion Photo still is in memory: release the shutter now and finish the clip in the
 * background. Saves run on [CameraViewModel.motionSaveDispatcher] one at a time, in shot order
 * (the mutex is fair), inside [CameraViewModel.motionSaveScope], which outlives the screen so
 * a shot taken just before leaving still lands. The thumbnail updates when each save lands.
 */
internal fun CameraViewModel.onMotionStillCaptured(request: MotionSaveRequest): Job {
    isCapturingMutable.value = false
    return motionSaveScope.launch(motionSaveDispatcher) {
        val uri =
            try {
                motionSaveMutex.withLock { motionPhotoSaver(request) }
            } finally {
                request.frames.forEach { it.bitmap.recycle() }
                motionSaveQueue.release()
            }
        if (uri != null) setLastCaptureUri(uri)
    }
}

/** Signals the UI that the sensor started (or finished) exposing a still. */
internal fun CameraViewModel.emitShutterFeedback() {
    shutterFeedbackMutable.tryEmit(Unit)
}

/** Builds the clip for [request], then delegates still processing, motion mux, and save to [StillPipeline]. */
internal fun CameraViewModel.assembleAndSaveMotionPhoto(request: MotionSaveRequest): Uri? {
    val mp4 = encodeMotionClip(request.frames, request.rotationDegrees)
    val stem = request.displayName.substringBeforeLast('.')
    val ultraHdrSource =
        com.vayunmathur.camera.domain.StillFormatRouting
            .isUltraHdrJpeg(request.jpegBytes)
    val processRequest =
        StillProcessRequest(
            sourceJpeg = request.jpegBytes,
            orientation =
                PixelOrientation.Sensor(
                    rotationDegrees = request.rotationDegrees,
                    mirrored = request.mirrored,
                ),
            spec =
                StillProcessingSpec(
                    format = requestedStillFormat(),
                    cropAspect = selectedStillCropAspect(),
                    isUltraHdrSource = ultraHdrSource,
                    motionPhotoEnabled = true,
                ),
            meta =
                captureStillMeta(
                    tag = if (ultraHdrSource) StillSourceTag.ULTRA_HDR_JPEG_R else StillSourceTag.JPEG,
                ),
            motionMp4 = mp4,
        )
    return StillPipeline.processAndSaveStill(this, processRequest, fileStem = stem)?.uri
}

private fun CameraViewModel.encodeMotionClip(
    frames: List<CameraViewModel.MotionFrame>,
    rotationDegrees: Int,
): ByteArray? {
    val sized =
        frames
            .takeIf { it.isNotEmpty() }
            ?.let { list ->
                val w = list.last().bitmap.width
                val h = list.last().bitmap.height
                list.filter { it.bitmap.width == w && it.bitmap.height == h }
            }.orEmpty()
    val timing =
        if (sized.size >= 2) {
            com.vayunmathur.camera.domain.MotionClipTiming
                .fromTimestamps(sized.map { it.timestampNanos })
        } else {
            null
        } ?: return null
    val tmp = java.io.File(app.cacheDir, "motion_${System.currentTimeMillis()}.mp4")
    val ok = MotionPhotoEncoder.encode(sized.map { it.bitmap }, tmp, rotationDegrees, timing)
    return if (ok && tmp.exists()) {
        tmp.readBytes().also { tmp.delete() }
    } else {
        tmp.delete()
        null
    }
}

/**
 * Routes the night shutter: prefer CameraX Extensions NIGHT (vendor multi-frame processing)
 * when it's usable on this device, otherwise fall back to the custom burst + Rust merge. Uses
 * nightExtensionUsable (the gated/failure-cached value) so a device where the extension can't
 * bind (GrapheneOS/Pixel) goes straight to the working custom path instead of failing.
 */
internal fun CameraViewModel.captureNightPhoto() {
    // Phase 6: a gated, probed, cache-clear Camera2 extension session takes
    // the shot first (ExtensionsEnginePolicy). With the gate on (default)
    // this still needs a live session + probe; a miss routes below unchanged.
    if (tryCaptureCamera2NightExtension()) return
    // Depth Phase 2: explicitly-selected RAW night on the dual ring.
    // Gate-default-on; a policy miss returns false and routing below
    // (extension, then YUV burst) runs exactly as before.
    if (tryCaptureCamera2RawNight()) return
    // Custom burst + Rust merge on the Camera2 session (the CameraX
    // extension route is gone with CameraX).
    captureNightPhotoCustom()
}
