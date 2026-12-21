package com.vayunmathur.camera.platform

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.vayunmathur.camera.domain.LiveBitrateController
import com.vayunmathur.camera.domain.SceneMotion
import com.vayunmathur.camera.platform.camera2.RecordingSessionOwnership
import com.vayunmathur.camera.platform.camera2.toRect
import com.vayunmathur.library.log.Log
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Configuration for one custom-path recording. AVC/HEVC/AV1 video + Opus audio only. */
data class CustomRecordingConfig(
    val width: Int,
    val height: Int,
    val fps: Int = 30,
    /**
     * Rate frames are captured at, when it differs from the playback
     * [fps] (Phase-5 slo-mo: 120/240 captured, 30 played back). Equal to
     * [fps] for normal recording; the encoder is then configured with
     * `KEY_CAPTURE_RATE = captureFps`, `KEY_FRAME_RATE = fps`.
     */
    val captureFps: Int = fps,
    val videoMime: String = MediaFormat.MIMETYPE_VIDEO_AVC,
    // Audio is always Opus (AudioEncoderPolicy.OPUS_MIME): there is no
    // audio-mime field here because there is no second option to select,
    // and a device without an Opus encoder records video-only instead.
    val audioSampleRate: Int = 48_000,
    val audioBitrateBps: Int = 128_000,
    val iFrameIntervalSec: Int = 1,
    /**
     * False records video only (slo-mo's contract, SloMoEnginePolicy
     * piece 5): no AudioRecord/Opus codec is created and the muxer starts
     * on the video track alone ([MuxerStartPolicy]). Also the effective
     * state when no Opus encoder exists (see [AudioEncoderPolicy]).
     */
    val audioEnabled: Boolean = true,
    /**
     * Physical microphone to prefer (no explicit choice = system routing). Applied to
     * the AudioRecord via `setPreferredDevice` in the recording core; the
     * internal AudioSource stays CAMCORDER regardless of this choice.
     */
    val audioInputDevice: com.vayunmathur.camera.platform.camera2.AudioInputDeviceSelection =
        com.vayunmathur.camera.platform.camera2.AudioInputDeviceSelection.AUTO,
    /**
     * Muxer orientation hint for the sensor-oriented encoder frames:
     * the [com.vayunmathur.camera.domain.CaptureRotation] decision at
     * record start. Without it every recording saved with a 0 hint and
     * played sideways/upside-down outside portrait back-lens use.
     */
    val orientationDegrees: Int = 0,
    /**
     * Zoom ratio the user framed with at the record press (the preview
     * session's ratio, persisted in the ViewModel). The engine owns a
     * different session than the preview, so without this field its
     * `TEMPLATE_RECORD` request ran at the HAL default 1x and the saved
     * video did not match the viewfinder. Resolved/clamped against the
     * lens snapshot at session configure (see RecordingZoomPolicy);
     * live changes during the take go through
     * [Camera2VideoRecordingEngine.setZoomRatio].
     */
    val zoomRatio: Float = 1f,
)

/** Read-back summary of a finished file (see [Camera2VideoRecordingEngine.validateOutput]). */
data class CustomRecordingValidation(
    val readable: Boolean,
    val trackCount: Int,
    val hasVideoTrack: Boolean,
    val durationUs: Long,
)

/**
 * Custom recording path: Camera2 capture session feeding a MediaCodec encoder
 * input surface (plus the caller's preview surface), AudioRecord feeding an
 * audio MediaCodec, and a MediaMuxer writing the MP4. It exists for the one
 * thing the CameraX Recorder cannot do: re-targeting the encoder mid-recording
 * via `MediaCodec.setParameters(KEY_BITRATE)`, driven here by a
 * [LiveBitrateController] over the same motion estimator as the CameraX path.
 *
 * Ownership contract: this recorder opens the camera device itself, so the
 * CameraX session must be torn down before [start] and rebuilt after [stop].
 * It supports SDR AVC/HEVC + Opus only — no HLG, no vendor stabilization/EIS
 * semantics, no AV1; [RecordingPathPolicy] keeps those recordings on CameraX.
 *
 * VERIFICATION STATUS: compile-checked and unit-tested at the policy/controller
 * level only. It has NOT been device-verified: before [CustomRecordingGate] is
 * ever flipped, a device run must record on this path and validate the output
 * with [validateOutput] (plus external ffprobe) — an unverified muxer/encoder
 * path must never be the only copy of a user's recording.
 */
class Camera2VideoRecordingEngine(
    private val context: Context,
    private val config: CustomRecordingConfig,
    private val controller: LiveBitrateController,
    private val motionSupplier: () -> SceneMotion?,
    private val onMotionSample: (com.vayunmathur.camera.domain.FrameDiffSample) -> Unit,
    private val onError: (Exception) -> Unit,
    private val displayRotationDegrees: () -> Int = { 0 },
    private val wearPreviewTapProvider: () -> (
        (
            com.vayunmathur.camera.platform.camera2.AnalysisFrame,
        ) -> Unit
    )? = { null },
) : VideoRecordingEngine {
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var analysisReader: android.media.ImageReader? = null
    private var outcomeCallback: ((VideoRecordingOutcome) -> Unit)? = null
    private var previousGrid: FloatArray? = null
    private var previousGridWidth = 0
    private var lastAnalysisAtMs = 0L

    override fun start(
        request: VideoRecordingRequest,
        onFinalized: (VideoRecordingOutcome) -> Unit,
    ) {
        val cameraId = request.cameraId
        if (cameraId == null) {
            onFinalized(
                VideoRecordingOutcome(
                    request.outputFile,
                    IllegalArgumentException("Camera2 engine requires a cameraId"),
                ),
            )
            return
        }
        outcomeCallback = onFinalized
        start(request.outputFile, cameraId, request.previewSurface)
    }

    /** Shared codec/muxer/drain core (piece 2); this engine owns the session, the core does not. */
    private val core =
        Camera2RecordingCore(
            config,
            initialBitrateBps = { controller.currentBitrateBps },
            ownership = RecordingSessionOwnership.ENGINE_OWNED,
            audioInputDevices = {
                com.vayunmathur.camera.platform.camera2.AudioInputDevices
                    .enumerateInfos(context)
            },
        )

    private val runningFlag = AtomicBoolean(false)

    @Volatile private var stopped = false
    private var adaptationThread: Thread? = null
    private var outputFile: File? = null

    /** Lens snapshot read at camera open; zoom is resolved against it. */
    @Volatile private var lensSnapshot: com.vayunmathur.camera.platform.camera2.LensCharacteristicsSnapshot? = null

    /** Live zoom ratio for the recording request; starts at the config's record-press ratio. */
    @Volatile private var currentZoomRatio: Float = config.zoomRatio

    /** Device/session/targets of the live recording request, for live zoom re-issue. */
    private var recordingDevice: CameraDevice? = null
    private var repeatingSurfaces: List<Surface> = emptyList()

    /** Opens the camera + encoders and starts recording into [outputFile]. */
    @SuppressLint("MissingPermission")
    fun start(
        outputFile: File,
        cameraId: String,
        previewSurface: Surface?,
    ) {
        check(runningFlag.compareAndSet(false, true)) { "Camera2VideoRecordingEngine already running" }
        this.outputFile = outputFile
        stopped = false
        try {
            core.setupMuxerAndAudio(outputFile)
            openCamera(cameraId, previewSurface)
            core.startDrain()
            core.startAudio()
            startAdaptationThread()
        } catch (e: Exception) {
            runningFlag.set(false)
            stopped = true
            releaseAll()
            throw e
        }
    }

    /** Stops capture, drains the encoders, and finishes the muxed file. Idempotent. */
    override fun stop() {
        if (!runningFlag.compareAndSet(true, false)) return
        stopped = true
        try {
            captureSession?.stopRepeating()
            captureSession?.close()
            cameraDevice?.close()
            core.signalVideoEos()
            core.stopAudio()
            core.joinDrainAndAudio()
            adaptationThread?.interrupt()
            core.finishMuxer()
        } catch (e: IllegalStateException) {
            Log.error("Camera2Recorder", "stop() failed", e)
        } finally {
            releaseAll()
            // Never hand back a corrupt file: read it back, and on failure
            // delete it and report an error outcome instead of an output.
            val file = outputFile
            val callback = outcomeCallback
            outcomeCallback = null
            if (file != null && callback != null) {
                val validation = validateOutput(file)
                if (validation.readable) {
                    callback(VideoRecordingOutcome(file))
                } else {
                    file.delete()
                    callback(
                        VideoRecordingOutcome(
                            file,
                            IllegalStateException(
                                "Custom-path output failed read-back validation: $validation",
                            ),
                        ),
                    )
                }
            }
        }
    }

    /**
     * Codec-first split (SloMoEnginePolicy piece 1), delegated to the
     * shared core: configures the video codec and exposes its input
     * surface *before* any camera is opened, so a caller-owned session
     * (e.g. the constrained high-speed session) can list the surface as a
     * configure-time target. Idempotent; [start] reuses the prepared
     * surface instead of creating one in `openCamera`.
     */
    fun prepareEncoderSurface(): Surface? = core.prepareEncoderSurface()

    /** The surface exposed by [prepareEncoderSurface], or null before it. */
    fun preparedEncoderSurface(): Surface? = core.preparedEncoderSurface()

    @SuppressLint("MissingPermission")
    private fun openCamera(
        cameraId: String,
        previewSurface: Surface?,
    ) {
        val thread = HandlerThread("Camera2RecorderCamera").apply { start() }
        cameraThread = thread
        cameraHandler = Handler(thread.looper)
        val manager = context.getSystemService(CameraManager::class.java)
        val encoderSurface =
            core.preparedEncoderSurface() ?: prepareEncoderSurface()
                ?: throw IllegalStateException("encoder input surface unavailable")
        core.startVideoCodec()
        // Preview surface: the caller's — the recording viewfinder's own
        // TextureView surface, published by the UI before the engine
        // starts. There is deliberately no engine-owned fallback texture:
        // a SurfaceTexture created here and adopted by a TextureView via
        // setSurfaceTexture is not the view's own surface, and that
        // wiring rendered a black viewfinder for the whole recording.
        // A null caller surface records encoder-only (no preview target).
        val effectivePreview = previewSurface
        // Analysis surface: same motion signal as the CameraX path, from an
        // ImageReader feeding the shared estimator through onMotionSample.
        val reader =
            android.media.ImageReader.newInstance(
                ANALYSIS_WIDTH,
                ANALYSIS_HEIGHT,
                android.graphics.ImageFormat.YUV_420_888,
                ANALYSIS_MAX_IMAGES,
            )
        analysisReader = reader
        reader.setOnImageAvailableListener({ r ->
            val nowMs = android.os.SystemClock.elapsedRealtime()
            val needMotion = nowMs - lastAnalysisAtMs >= VIDEO_MOTION_SAMPLE_INTERVAL_MS
            val wearTap = wearPreviewTapProvider()
            if (!needMotion && wearTap == null) {
                runCatching { r.acquireLatestImage()?.close() }
                return@setOnImageAvailableListener
            }
            val image =
                try {
                    r.acquireLatestImage()
                } catch (_: IllegalStateException) {
                    null
                } ?: return@setOnImageAvailableListener
            try {
                if (needMotion) {
                    lastAnalysisAtMs = nowMs
                    val plane = image.planes.firstOrNull()
                    if (plane != null) {
                        val sampled =
                            sampleYPlaneGrid(
                                plane.buffer,
                                plane.rowStride,
                                plane.pixelStride,
                                image.width,
                                image.height,
                            )
                        if (sampled != null) {
                            val (grid, gridWidth) = sampled
                            val previous = previousGrid
                            previousGrid = grid
                            if (previous != null && previous.size == grid.size && previousGridWidth == gridWidth) {
                                com.vayunmathur.camera.domain.SceneMotionMath
                                    .sample(previous, grid, gridWidth)
                                    ?.let { onMotionSample(it) }
                            }
                            previousGridWidth = gridWidth
                        }
                    }
                }
                if (wearTap != null && image.planes.size >= 3) {
                    val snap = lensSnapshot
                    val rotation =
                        if (snap != null) {
                            com.vayunmathur.camera.domain.AnalysisRotation.rotationDegrees(
                                snap.sensorOrientationDegrees,
                                displayRotationDegrees(),
                                snap.lensFacing,
                            )
                        } else {
                            config.orientationDegrees
                        }
                    forwardRecordingImageToWear(image, rotation, wearTap)
                }
            } finally {
                image.close()
            }
        }, cameraHandler)
        manager.openCamera(
            cameraId,
            object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (stopped) {
                        runCatching { device.close() }
                        return
                    }
                    cameraDevice = device
                    try {
                        // Configure-time and repeating targets come from the
                        // same pure composition: encoder + preview (when the
                        // viewfinder supplied its surface) + analysis, for
                        // the whole recording — the preview target is never
                        // dropped or swapped at record start.
                        val surfacesByRole =
                            buildMap {
                                put(
                                    com.vayunmathur.camera.platform.camera2.RecordingTargetRole.ENCODER,
                                    encoderSurface,
                                )
                                if (effectivePreview != null) {
                                    put(
                                        com.vayunmathur.camera.platform.camera2.RecordingTargetRole.PREVIEW,
                                        effectivePreview,
                                    )
                                }
                                put(
                                    com.vayunmathur.camera.platform.camera2.RecordingTargetRole.ANALYSIS,
                                    reader.surface,
                                )
                            }
                        val configureSurfaces =
                            com.vayunmathur.camera.platform.camera2.RecordingSessionTargets
                                .configureTargets(
                                    hasPreviewSurface = effectivePreview != null,
                                    hasAnalysisSurface = true,
                                ).map { surfacesByRole.getValue(it) }
                        lensSnapshot =
                            com.vayunmathur.camera.platform.camera2.CharacteristicsFacade
                                .tryFromCameraManager(manager, cameraId)
                                ?.snapshot
                        val sessionCallback =
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    if (stopped) {
                                        runCatching { session.close() }
                                        return
                                    }
                                    captureSession = session
                                    recordingDevice = device
                                    repeatingSurfaces =
                                        com.vayunmathur.camera.platform.camera2.RecordingSessionTargets
                                            .repeatingTargets(
                                                hasPreviewSurface = effectivePreview != null,
                                                hasAnalysisSurface = true,
                                            ).map { surfacesByRole.getValue(it) }
                                    core.markSessionStreaming()
                                    try {
                                        issueRecordingRequest()
                                    } catch (e: IllegalStateException) {
                                        onError(e)
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    onError(
                                        IllegalStateException("Custom recorder capture session failed to configure"),
                                    )
                                }
                            }
                        val handler = cameraHandler
                        val sessionConfig =
                            SessionConfiguration(
                                SessionConfiguration.SESSION_REGULAR,
                                configureSurfaces.map { OutputConfiguration(it) },
                                { command -> handler?.post(command) },
                                sessionCallback,
                            )
                        device.createCaptureSession(sessionConfig)
                    } catch (e: IllegalStateException) {
                        onError(e)
                    } catch (e: IllegalArgumentException) {
                        onError(e)
                    }
                }

                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    cameraDevice = null
                    onError(IllegalStateException("Custom recorder camera disconnected"))
                }

                override fun onError(
                    device: CameraDevice,
                    error: Int,
                ) {
                    device.close()
                    cameraDevice = null
                    onError(IllegalStateException("Custom recorder camera error $error"))
                }
            },
            cameraHandler,
        )
        Log.debug("Camera2Recorder", "opening camera $cameraId")
    }

    /**
     * Applies a live zoom change during the take (pinch / zoom bar / watch
     * SET_ZOOM, all routed through `CameraViewModel.setZoomRatio`). Before
     * the session configures this only updates the ratio the first request
     * will carry; afterwards it re-issues the repeating request on the
     * camera thread. Without this, zoom gestures during a recording updated
     * only the ViewModel flow and the encoder kept the record-press framing.
     */
    fun setZoomRatio(ratio: Float) {
        currentZoomRatio =
            com.vayunmathur.camera.platform.camera2.RecordingZoomPolicy
                .clampedRatio(ratio, lensSnapshot)
        val handler = cameraHandler ?: return
        handler.post {
            try {
                issueRecordingRequest()
            } catch (e: IllegalStateException) {
                onError(e)
            }
        }
    }

    /** The clamped zoom ratio the live (or next) recording request carries. */
    fun currentRecordingZoomRatio(): Float = currentZoomRatio

    /** Builds and issues the `TEMPLATE_RECORD` repeating request at the current zoom. */
    private fun issueRecordingRequest() {
        val session = captureSession ?: return
        val device = recordingDevice ?: return
        val surfaces = repeatingSurfaces
        if (surfaces.isEmpty()) return
        val zoomParams =
            com.vayunmathur.camera.platform.camera2.RecordingZoomPolicy
                .resolve(currentZoomRatio, lensSnapshot)
        val request =
            device
                .createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
                .apply {
                    surfaces.forEach { addTarget(it) }
                    set(
                        CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                        android.util.Range(config.captureFps, config.captureFps),
                    )
                    // Zoom: same resolution as the preview (CONTROL_ZOOM_RATIO
                    // when honoured, centred crop region otherwise). The ratio
                    // key is API 30+ and minSdk is 31, so it is set directly.
                    if (zoomParams.zoomRatio != null) {
                        set(CaptureRequest.CONTROL_ZOOM_RATIO, zoomParams.zoomRatio)
                    } else if (zoomParams.cropRegion != null) {
                        set(CaptureRequest.SCALER_CROP_REGION, zoomParams.cropRegion.toRect())
                    }
                }.build()
        session.setRepeatingRequest(request, null, cameraHandler)
    }

    /** Every 2 s: ask the controller, apply via encoder parameters when it moves. */
    private fun startAdaptationThread() {
        adaptationThread =
            Thread({
                var tickMs = 0L
                while (runningFlag.get()) {
                    try {
                        Thread.sleep(LiveBitrateController.DEFAULT_EVALUATE_INTERVAL_MS)
                    } catch (_: InterruptedException) {
                        break
                    }
                    tickMs += LiveBitrateController.DEFAULT_EVALUATE_INTERVAL_MS
                    val target = controller.evaluate(motionSupplier(), tickMs) ?: continue
                    try {
                        core.setVideoBitrate(target)
                        Log.debug("Camera2Recorder", "live bitrate -> $target")
                    } catch (e: IllegalStateException) {
                        Log.error("Camera2Recorder", "setParameters(KEY_BITRATE) failed", e)
                    }
                }
            }, "Camera2RecorderAdapt").apply { start() }
    }

    private fun releaseAll() {
        stopped = true
        runningFlag.set(false)
        adaptationThread?.interrupt()
        if (adaptationThread != null && adaptationThread !== Thread.currentThread()) {
            try {
                adaptationThread?.join(Camera2RecordingCore.DRAIN_JOIN_TIMEOUT_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                Log.dev("Camera2Recorder", "adaptationThread.join interrupted on release", e)
            }
        }
        adaptationThread = null
        // Close the session/device here too, not only in stop(): the
        // start-failure and engine-error paths reach releaseAll without
        // a clean stop, and a leaked device is the classic cause of
        // the NEXT open failing with camera-in-use.
        try {
            captureSession?.close()
        } catch (e: IllegalStateException) {
            Log.dev("Camera2Recorder", "captureSession.close failed on release", e)
        }
        try {
            cameraDevice?.close()
        } catch (e: IllegalStateException) {
            Log.dev("Camera2Recorder", "cameraDevice.close failed on release", e)
        }
        cameraDevice = null
        try {
            analysisReader?.close()
        } catch (e: IllegalStateException) {
            Log.dev("Camera2Recorder", "analysisReader.close failed on release", e)
        }
        // The preview surface is owned by the recording viewfinder's
        // TextureView (via its bridge), never released here.
        analysisReader = null
        previousGrid = null
        recordingDevice = null
        captureSession = null
        repeatingSurfaces = emptyList()
        core.release()
        try {
            cameraThread?.quitSafely()
        } catch (e: IllegalStateException) {
            Log.dev("Camera2Recorder", "cameraThread.quitSafely failed on release", e)
        }
    }

    companion object {
        private const val ANALYSIS_WIDTH = 640
        private const val ANALYSIS_HEIGHT = 480
        private const val ANALYSIS_MAX_IMAGES = 3

        /**
         * Read-back validation for a finished custom-path file: the extractor
         * must open it, find a video track, and report a positive duration.
         * Device-only (android.media is stubbed in unit tests) — callers run
         * this after [stop] before treating the file as the user's recording.
         */
        fun validateOutput(file: File): CustomRecordingValidation {
            val extractor = MediaExtractor()
            return try {
                extractor.setDataSource(file.absolutePath)
                var hasVideo = false
                var durationUs = 0L
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("video/")) hasVideo = true
                    if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        durationUs = maxOf(durationUs, format.getLong(MediaFormat.KEY_DURATION))
                    }
                }
                CustomRecordingValidation(
                    readable = extractor.trackCount > 0 && hasVideo && durationUs > 0,
                    trackCount = extractor.trackCount,
                    hasVideoTrack = hasVideo,
                    durationUs = durationUs,
                )
            } catch (e: Exception) {
                Log.error("Camera2Recorder", "validateOutput failed for ${file.name}", e)
                CustomRecordingValidation(false, 0, false, 0L)
            } finally {
                extractor.release()
            }
        }
    }
}
