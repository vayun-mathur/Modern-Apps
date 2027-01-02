package com.vayunmathur.camera.platform.camera2

import android.view.Surface
import com.vayunmathur.camera.domain.CaptureRotation
import com.vayunmathur.camera.domain.FlashSetting
import com.vayunmathur.camera.domain.StillFormatRouting
import java.util.concurrent.RejectedExecutionException

/**
 * Primary Camera2 preview, analysis, and still-capture session.
 *
 * Delegates device lifecycle, serialized close->reopen handoff, and
 * generation-checked callbacks to [Camera2DeviceCoordinator], and pairs still
 * metadata + JPEG/JPEG_R bytes through [StillDeliveryCoordinator].
 *
 * Outputs are planned analytically from [StreamSelection.planSessionStreams]
 * for the lens's hardware level:
 * - Preview surface (validated up front against [StreamSelection])
 * - JPEG still output (plus JPEG_R Ultra HDR when supported and enabled)
 * - Optional YUV ZSL reprocess ring ([ringConfig])
 * - Optional RAW ring for multi-frame night merge ([rawRingConfig])
 * - Optional YUV analysis output ([analysisConsumer], auto-dropped on combo failure)
 *
 * All public methods post onto [executor]; [close] is idempotent.
 */
class Camera2Session(
    internal val driver: Camera2Driver,
    internal val executor: Camera2Executor,
    internal val snapshot: LensCharacteristicsSnapshot,
    stateMachine: SessionStateMachine = SessionStateMachine(),
    private val listener: Listener? = null,
    internal val ringConfig: ReprocessRingConfig = ReprocessRingConfig.DISABLED,
    internal val rawRingConfig: RawRingConfig = RawRingConfig.DISABLED,
    /** Plane consumer for the analysis stream; null = no analysis output. */
    internal val analysisConsumer: AnalysisConsumer? = null,
    /** Whether the JPEG_R (Ultra HDR) output may be configured at all. */
    internal val ultraHdrEnabled: Boolean = true,
    /** Whether `getHighResolutionOutputSizes` still sizes may be configured. */
    internal val highResolutionStillEnabled: Boolean = true,
    /** User-selected still photo resolution tier and aspect ratio for JPEG/JPEG_R sizing. */
    internal val stillResolution: StillResolutionTarget = StillResolutionTarget(),
    /** Post-configure repeating-frame liveness watchdog timeout in ms (<=0 disables). */
    internal val frameLivenessTimeoutMs: Long = DEFAULT_FRAME_LIVENESS_TIMEOUT_MS,
) {
    /** Session lifecycle notifications; all fire on the executor thread. */
    interface Listener {
        fun onStateChanged(state: SessionState) {}

        fun onError(message: String) {}

        fun onError(
            message: String,
            kind: Camera2ErrorKind,
        ) {
            onError(message)
        }

        fun onStreaming(previewSize: FrameSize) {}
    }

    /** One-shot still outcome; fires on the executor thread. */
    interface StillCallback {
        fun onStillCaptured(still: CapturedStill)

        fun onStillFailed(message: String)
    }

    /** RAW burst outcome; fires on the executor thread. Caller closes frames. */
    interface RawBurstCallback {
        fun onRawBurst(
            frames: List<RawHeldFrame>,
            metas: List<RingFrameMeta>,
        )

        fun onRawBurstFailed(message: String)
    }

    internal data class OpenParams(
        val cameraId: String,
        val surface: Surface,
        val requestedSize: FrameSize,
    )

    internal val coordinator =
        Camera2DeviceCoordinator<OpenParams>(
            driver = driver,
            executor = executor,
            stateMachine = stateMachine,
            onStateChanged = { listener?.onStateChanged(it) },
            onError = { message, kind -> listener?.onError(message, kind) },
            onCloseOutputs = { closeOutputs() },
        )

    internal val stillDelivery = StillDeliveryCoordinator(executor)

    val state: SessionState get() = coordinator.state
    val generation: Long get() = coordinator.generation

    /** The facade snapshot this session was built with. */
    val characteristics: LensCharacteristicsSnapshot get() = snapshot

    /** Retained preview `CaptureResult` metadata for [timestampNs], or null. */
    fun previewMetadataFor(timestampNs: Long): RawStillMetadata? = previewMetas[timestampNs]

    internal val captureSession: CaptureSessionHandle? get() = coordinator.captureSession
    internal var previewSurface: Surface? = null
    internal var previewSize: FrameSize? = null
    internal var stillOutput: StillOutput? = null
    internal var stillSize: FrameSize? = null
    internal var ultraHdrOutput: StillOutput? = null
    internal var ultraHdrSize: FrameSize? = null
    internal var ringOutput: RingOutput? = null
    internal var ringSize: FrameSize? = null
    internal val ring = ReprocessRing<RingHeldFrame>(ringConfig.capacity)
    internal var analysisOutput: AnalysisOutput? = null
    internal var analysisSize: FrameSize? = null

    /** Set once a configure failure has dropped analysis: never re-add it. */
    internal var analysisComboDropped: Boolean = false
    internal var rawRingOutput: RawRingOutput? = null
    internal var rawRingSize: FrameSize? = null
    internal var rawRingFormat: RingFormat? = null
    internal val rawRing = ReprocessRing<RawHeldFrame>(rawRingConfig.capacity)
    internal var latestPreviewTimestampNs: Long? = null
    private val previewMetas = LinkedHashMap<Long, RawStillMetadata>()
    private var repeatingFramesReceived: Int = 0
    private var cancelFrameLivenessWatchdog: (() -> Unit)? = null

    @Volatile
    private var latestPreviewMeta: RawStillMetadata? = null
    internal var displayRotationDegrees: Int = 0

    /**
     * Physical display rotation (`0`/`90`/`180`/`270`) used to orient stills
     * and analysis frames. Separate from [displayRotationDegrees] (the locked
     * window rotation used for preview surface geometry).
     */
    @Volatile
    internal var captureDisplayRotationDegrees: Int = 0
    internal var controls: Camera2ControlState = Camera2ControlState.DEFAULT

    /** Current control state (user intent, unresolved). */
    val controlState: Camera2ControlState get() = controls

    /**
     * Opens [cameraId] and starts preview on [surface]. [requestedSize] is
     * validated against the snapshot first; a rejected size reports
     * [Listener.onError] and never opens the device. No-op unless CLOSED.
     */
    fun open(
        cameraId: String,
        surface: Surface,
        requestedSize: FrameSize,
    ) {
        coordinator.open(OpenParams(cameraId, surface, requestedSize)) { params ->
            val selected =
                StreamSelection.selectSessionPreviewSize(
                    params.requestedSize,
                    snapshot,
                    displayRotationDegrees,
                )
            if (selected == null) {
                coordinator.reportError(
                    "no supported preview sizes for camera ${params.cameraId} " +
                        "(requested ${params.requestedSize.width}x${params.requestedSize.height})",
                )
                return@open
            }
            previewSurface = params.surface
            previewSize = selected
            coordinator.openDevice(params.cameraId) { opened, gen ->
                configureSession(opened, gen)
            }
        }
    }

    /** Replaces the whole control state and re-issues the repeating request. */
    fun updateControls(next: Camera2ControlState) {
        executor.execute {
            controls = next
            issueRepeatingRequest()
        }
    }

    /** Applies a zoom ratio (control-bar / pinch), keeping other controls. */
    fun setZoomRatio(ratio: Float) {
        executor.execute {
            controls = controls.copy(zoomRatio = ratio)
            issueRepeatingRequest()
        }
    }

    /** Applies torch on/off, keeping other controls. */
    fun setTorch(on: Boolean) {
        executor.execute {
            controls = controls.copy(torchOn = on)
            issueRepeatingRequest()
        }
    }

    /** Manual exposure pair (both null returns to AE); preview + stills inherit it. */
    fun setManualExposure(
        exposureTimeNs: Long?,
        sensitivityIso: Int?,
    ) {
        executor.execute {
            controls =
                controls.copy(
                    exposureTimeNs = exposureTimeNs,
                    sensitivityIso = sensitivityIso,
                )
            issueRepeatingRequest()
        }
    }

    /** Post-processing toggles (#662); preview + stills inherit them. */
    fun setPostProcessing(
        noiseReductionHighQuality: Boolean,
        edgeHighQuality: Boolean,
    ) {
        executor.execute {
            controls =
                controls.copy(
                    noiseReductionHighQuality = noiseReductionHighQuality,
                    edgeHighQuality = edgeHighQuality,
                )
            issueRepeatingRequest()
        }
    }

    /** Latest AE-converged (exposureNs, iso) from preview results, for manual seeding. */
    fun latestAeSnapshot(): Pair<Long?, Int?> = latestPreviewMeta.let { it?.exposureTimeNs to it?.iso }

    /** Applies exposure compensation in EV stops, keeping other controls. */
    fun setExposureCompEv(ev: Float) {
        executor.execute {
            controls = controls.copy(exposureCompEv = ev)
            issueRepeatingRequest()
        }
    }

    /** Tap-to-focus: transforms a normalised viewfinder tap into AF + AE metering regions. */
    fun tapToFocus(
        tapX: Float,
        tapY: Float,
        displayRotationDegrees: Int = 0,
        mirrored: Boolean = false,
    ) {
        executor.execute {
            val activeArray = Camera2Controls.activeArrayOf(snapshot)
            if (activeArray.width <= 0 || activeArray.height <= 0) return@execute
            val crop = Camera2Controls.currentCropRegion(controls, snapshot)
            val region =
                MeteringTransform.meteringRegionForTap(
                    tapX = tapX,
                    tapY = tapY,
                    activeArray = activeArray,
                    cropRegion = crop,
                    sensorOrientationDegrees = snapshot.sensorOrientationDegrees,
                    displayRotationDegrees = displayRotationDegrees,
                    mirrored = mirrored,
                )
            controls = controls.copy(afRegion = region, aeRegion = region)
            issueRepeatingRequest()
        }
    }

    /** Clears tap metering, returning AF/AE to continuous full-frame. */
    fun clearMetering() {
        executor.execute {
            controls = controls.copy(afRegion = null, aeRegion = null)
            issueRepeatingRequest()
        }
    }

    /** Applies the user's still-flash setting, keeping other controls. */
    fun setFlashSetting(setting: FlashSetting) {
        executor.execute {
            controls = controls.copy(flashSetting = setting)
            issueRepeatingRequest()
        }
    }

    /** Records the window display rotation preview sizing is computed from. */
    fun setDisplayRotationDegrees(degrees: Int) {
        executor.execute { displayRotationDegrees = degrees }
    }

    /** Records the physical display rotation still/analysis orientation uses. */
    fun setCaptureDisplayRotationDegrees(degrees: Int) {
        captureDisplayRotationDegrees = CaptureRotation.normalize(degrees)
    }

    /** The preview size chosen at [open], or null before a successful open. */
    fun currentPreviewSize(): FrameSize? = previewSize

    /** The JPEG still size configured at [open], or null when unavailable. */
    fun currentStillSize(): FrameSize? = stillSize

    /** True when a JPEG output exists. */
    val hasJpegOutput: Boolean get() = stillOutput != null

    /** Facade-reported JPEG_R (Ultra HDR) support for this lens. */
    val ultraHdrSupportedJpegR: Boolean get() = snapshot.supportsJpegR

    /** True when a JPEG_R output is configured. */
    val hasUltraHdrOutput: Boolean get() = ultraHdrOutput != null

    /** The JPEG_R still size configured at [open], or null when unavailable. */
    fun currentUltraHdrSize(): FrameSize? = ultraHdrSize

    /** True when the YUV analysis output is configured. */
    val hasAnalysisOutput: Boolean get() = analysisOutput != null

    /** The analysis size configured at [open], or null when unavailable/dropped. */
    fun currentAnalysisSize(): FrameSize? = analysisSize

    /** True when the YUV ring output is configured. */
    val hasRingOutput: Boolean get() = ringOutput != null

    /** The ring size configured at [open], or null when unavailable. */
    fun currentRingSize(): FrameSize? = ringSize

    /** Frames currently held in the ring. */
    val ringFrameCount: Int get() = ring.size

    /** Ring frames evicted (oldest dropped) since [open]. */
    val ringEvictedFrames: Long get() = ring.evictedFrames

    /** Facade-reported YUV reprocess support for this lens. */
    val reprocessSupported: Boolean get() = snapshot.supportsYuvRingReprocess

    /** True when the RAW ring output is configured. */
    val hasRawRingOutput: Boolean get() = rawRingOutput != null

    /** The RAW ring size configured at [open], or null when unavailable. */
    fun currentRawRingSize(): FrameSize? = rawRingSize

    /** The RAW ring format configured at [open], or null when unavailable. */
    fun currentRawRingFormat(): RingFormat? = rawRingFormat

    /** Frames currently held in the RAW ring. */
    val rawRingFrameCount: Int get() = rawRing.size

    /** Facade-reported RAW ring support for this lens. */
    val rawSupported: Boolean get() = snapshot.supportsRawRing

    /**
     * Takes one still: issues `TEMPLATE_STILL_CAPTURE` carrying the session's
     * current control state plus flash resolution, and delivers JPEG/JPEG_R
     * bytes with mapped `CaptureResult` metadata to [callback].
     */
    fun capture(
        callback: StillCallback,
        displayRotationDegrees: Int? = null,
        mirrored: Boolean = false,
        ultraHdrRequested: Boolean = false,
        jpegQuality: Int = StillFormatRouting.JPEG_QUALITY,
    ) {
        executor.execute {
            val session = captureSession
            val output = stillOutput
            when {
                state != SessionState.STREAMING || session == null ->
                    callback.onStillFailed("still capture requires a streaming session")
                output == null ->
                    callback.onStillFailed("no JPEG output on this session")
                stillDelivery.isInFlight ->
                    callback.onStillFailed("a still capture is already in flight")
                else -> startStillCapture(callback, displayRotationDegrees, mirrored, ultraHdrRequested, jpegQuality)
            }
        }
    }

    /** Regular `TEMPLATE_STILL_CAPTURE` path (direct capture + ring-miss fallback). */
    internal fun startStillCapture(
        callback: StillCallback,
        displayRotationDegrees: Int?,
        mirrored: Boolean,
        ultraHdrRequested: Boolean = false,
        jpegQuality: Int = StillFormatRouting.JPEG_QUALITY,
    ) {
        val session =
            captureSession ?: run {
                callback.onStillFailed("still capture requires a streaming session")
                return
            }
        val jpegOutput =
            stillOutput ?: run {
                callback.onStillFailed("no JPEG output on this session")
                return
            }
        if (stillDelivery.isInFlight) {
            callback.onStillFailed("a still capture is already in flight")
            return
        }
        val tag = StillOutputRouter.select(ultraHdrRequested, ultraHdrOutput != null)
        val output =
            if (tag == StillOutputTag.ULTRA_HDR_JPEG_R) {
                ultraHdrOutput ?: jpegOutput
            } else {
                jpegOutput
            }
        val params =
            StillCapturePlanner.resolve(
                state = controls,
                snapshot = snapshot,
                displayRotationDegrees = displayRotationDegrees ?: captureDisplayRotationDegrees,
                mirrored = mirrored,
                jpegQuality = jpegQuality,
            )
        val pending =
            stillDelivery.begin(
                params = params,
                tag = tag,
                onCaptured = callback::onStillCaptured,
                onFailed = callback::onStillFailed,
            )
        runCatching {
            session.captureStill(
                params,
                output.surface,
                object : StillResultCallback {
                    override fun onCompleted(metadata: RawStillMetadata) {
                        stillDelivery.onResult(pending, metadata)
                    }

                    override fun onFailed(message: String) {
                        stillDelivery.fail(pending, message)
                    }
                },
            )
        }.onFailure { stillDelivery.fail(pending, "captureStill failed: ${it.message}") }
    }

    internal fun onRingFrame(frame: RingHeldFrame) {
        try {
            executor.execute {
                val evicted = ring.offer(frame.meta, frame)
                evicted?.close()
                previewMetas[frame.meta.sensorTimestampNs]?.let { raw ->
                    ring.attachMetadata(
                        frame.meta.sensorTimestampNs,
                        raw.exposureTimeNs,
                        raw.frameNumber,
                        raw.aeState,
                        raw.iso,
                    )
                }
            }
        } catch (_: RejectedExecutionException) {
            frame.close()
        }
    }

    internal fun onRawRingFrame(frame: RawHeldFrame) {
        try {
            executor.execute {
                val evicted = rawRing.offer(frame.meta, frame)
                evicted?.close()
                previewMetas[frame.meta.sensorTimestampNs]?.let { raw ->
                    rawRing.attachMetadata(
                        frame.meta.sensorTimestampNs,
                        raw.exposureTimeNs,
                        raw.frameNumber,
                        raw.aeState,
                        raw.iso,
                    )
                }
            }
        } catch (_: RejectedExecutionException) {
            frame.close()
        }
    }

    private fun onPreviewResult(
        streamGen: Long,
        raw: RawStillMetadata,
    ) {
        if (!coordinator.isCurrent(streamGen) || state != SessionState.STREAMING) return
        repeatingFramesReceived++
        if (repeatingFramesReceived >= MIN_LIVE_REPEATING_FRAMES) {
            cancelLivenessWatchdog()
        }
        val timestamp = raw.sensorTimestampNs ?: return
        latestPreviewTimestampNs = timestamp
        latestPreviewMeta = raw
        previewMetas[timestamp] = raw
        while (previewMetas.size > PREVIEW_META_CAP) {
            previewMetas.remove(previewMetas.keys.first())
        }
        ring.attachMetadata(timestamp, raw.exposureTimeNs, raw.frameNumber, raw.aeState, raw.iso)
        rawRing.attachMetadata(timestamp, raw.exposureTimeNs, raw.frameNumber, raw.aeState, raw.iso)
    }

    /** Tears the session down; idempotent. */
    fun close() {
        coordinator.close()
    }

    /** Tears the session down and shuts down [executor] once the device's `onClosed` drains. */
    fun closeAndShutdown(
        timeoutMs: Long = Camera2DeviceCoordinator.DEFAULT_CLOSE_DRAIN_TIMEOUT_MS,
        onComplete: () -> Unit = {},
    ) {
        coordinator.closeAndThen(timeoutMs) {
            executor.shutdown(timeoutMs = 0)
            onComplete()
        }
    }

    private fun closeOutputs() {
        stillDelivery.cancelForTeardown()
        runCatching { stillOutput?.close() }
        stillOutput = null
        stillSize = null
        runCatching { ultraHdrOutput?.close() }
        ultraHdrOutput = null
        ultraHdrSize = null
        runCatching { ringOutput?.close() }
        ringOutput = null
        ringSize = null
        ring.drainAll().forEach { runCatching { it.close() } }
        runCatching { analysisOutput?.close() }
        analysisOutput = null
        analysisSize = null
        analysisComboDropped = false
        runCatching { rawRingOutput?.close() }
        rawRingOutput = null
        rawRingSize = null
        rawRingFormat = null
        rawRing.drainAll().forEach { runCatching { it.close() } }
        cancelLivenessWatchdog()
        repeatingFramesReceived = 0
        previewMetas.clear()
        previewSurface = null
    }

    internal fun onStreamingConfigured() {
        repeatingFramesReceived = 0
        cancelLivenessWatchdog()
        val streamGen = generation
        issueRepeatingRequest()
        if (state != SessionState.STREAMING || !coordinator.isCurrent(streamGen)) return
        armLivenessWatchdog(streamGen)
        previewSize?.let { listener?.onStreaming(it) }
    }

    private fun armLivenessWatchdog(gen: Long) {
        if (frameLivenessTimeoutMs <= 0L) return
        cancelLivenessWatchdog()
        cancelFrameLivenessWatchdog =
            executor.postDelayed(frameLivenessTimeoutMs) {
                cancelFrameLivenessWatchdog = null
                if (!coordinator.isCurrent(gen) || state != SessionState.STREAMING) return@postDelayed
                if (repeatingFramesReceived >= MIN_LIVE_REPEATING_FRAMES) return@postDelayed
                val received = repeatingFramesReceived
                com.vayunmathur.library.log.Log.status(
                    "Camera2Session",
                    "repeating preview stalled ($received/$MIN_LIVE_REPEATING_FRAMES frames in ${frameLivenessTimeoutMs}ms)",
                )
                coordinator.dispatch(gen, SessionEvent.ERROR_OCCURRED)
                coordinator.reportError(
                    "repeating preview stalled ($received frames in ${frameLivenessTimeoutMs}ms)",
                    Camera2ErrorKind.PIPELINE,
                )
                coordinator.teardownNow()
            }
    }

    private fun cancelLivenessWatchdog() {
        cancelFrameLivenessWatchdog?.invoke()
        cancelFrameLivenessWatchdog = null
    }

    private fun onRepeatingStreamingFailure(
        streamGen: Long,
        message: String,
    ) {
        if (!coordinator.isCurrent(streamGen) || state != SessionState.STREAMING) return
        cancelLivenessWatchdog()
        coordinator.dispatch(streamGen, SessionEvent.ERROR_OCCURRED)
        coordinator.reportError(message, Camera2ErrorKind.PIPELINE)
        coordinator.teardownNow()
    }

    private fun issueRepeatingRequest() {
        val session = captureSession ?: return
        val surface = previewSurface ?: return
        if (state != SessionState.STREAMING) return
        val streamGen = generation
        val params = Camera2Controls.resolve(controls, snapshot)
        val targets =
            listOfNotNull(
                surface,
                ringOutput?.surface,
                rawRingOutput?.surface,
                analysisOutput?.surface,
            )
        runCatching {
            session.setRepeatingStreaming(
                params,
                targets,
                object : PreviewResultCallback {
                    override fun onPreviewResult(metadata: RawStillMetadata) {
                        try {
                            executor.execute { onPreviewResult(streamGen, metadata) }
                        } catch (_: RejectedExecutionException) {
                            // Session is gone; preview metadata no longer matters.
                        }
                    }

                    override fun onStreamingFailure(message: String) {
                        try {
                            executor.execute { onRepeatingStreamingFailure(streamGen, message) }
                        } catch (_: RejectedExecutionException) {
                            // Session is gone.
                        }
                    }
                },
            )
        }.onFailure {
            cancelLivenessWatchdog()
            coordinator.dispatch(streamGen, SessionEvent.ERROR_OCCURRED)
            coordinator.reportError("setRepeatingPreview failed: ${it.message}", Camera2ErrorKind.PIPELINE)
            coordinator.teardownNow()
        }
    }

    companion object {
        private const val PREVIEW_META_CAP: Int = 16
        internal const val MIN_LIVE_REPEATING_FRAMES: Int = 2
        internal const val DEFAULT_FRAME_LIVENESS_TIMEOUT_MS: Long = 1_800L
    }
}
