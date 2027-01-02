package com.vayunmathur.camera.platform.camera2

import android.view.Surface
import com.vayunmathur.camera.domain.CaptureRotation
import com.vayunmathur.camera.domain.FlashSetting
import com.vayunmathur.camera.domain.StillFormatRouting

/**
 * Camera2 NIGHT extension session.
 *
 * Probes [Camera2ExtensionProbe] before opening the device, configures an
 * `ExtensionSessionConfiguration(EXTENSION_NIGHT, preview + still)` session,
 * streams `TEMPLATE_PREVIEW`, and delivers [CapturedStill] via
 * [StillDeliveryCoordinator]. Lifecycle, reopen serialization, and error
 * recovery are owned by [Camera2DeviceCoordinator].
 */
class Camera2ExtensionSession(
    private val driver: Camera2Driver,
    private val executor: Camera2Executor,
    private val snapshot: LensCharacteristicsSnapshot,
    stateMachine: SessionStateMachine = SessionStateMachine(),
    private val listener: Listener? = null,
    private val stillResolution: StillResolutionTarget = StillResolutionTarget(),
) {
    /** Session lifecycle notifications; all fire on the executor thread. */
    interface Listener {
        fun onStateChanged(state: SessionState) {}

        fun onError(message: String) {}

        fun onStreaming(probe: ExtensionProbeResult) {}
    }

    /** One-shot still outcome; fires on the executor thread. */
    interface StillCallback {
        fun onStillCaptured(still: CapturedStill)

        fun onStillFailed(message: String)
    }

    private data class OpenParams(
        val cameraId: String,
        val surface: Surface,
        val requestedSize: FrameSize,
    )

    private val coordinator =
        Camera2DeviceCoordinator<OpenParams>(
            driver = driver,
            executor = executor,
            stateMachine = stateMachine,
            onStateChanged = { listener?.onStateChanged(it) },
            onError = { message, _ -> listener?.onError(message) },
            onCloseOutputs = { closeOutputs() },
        )

    private val stillDelivery = StillDeliveryCoordinator(executor)

    val state: SessionState get() = coordinator.state

    private var previewSurface: Surface? = null
    private var previewSize: FrameSize? = null
    private var stillOutput: StillOutput? = null
    private var stillSize: FrameSize? = null
    private var probeResult: ExtensionProbeResult? = null
    private var displayRotationDegrees: Int = 0

    /** Physical display rotation for still orientation; see [Camera2Session]. */
    @Volatile
    internal var captureDisplayRotationDegrees: Int = 0
    private var controls: Camera2ControlState = Camera2ControlState.DEFAULT

    /** The probe outcome decided at [open], or null before a successful open. */
    fun currentProbe(): ExtensionProbeResult? = probeResult

    /** The preview size chosen at [open], or null before a successful open. */
    fun currentPreviewSize(): FrameSize? = previewSize

    /** The JPEG still size configured at [open], or null when unavailable. */
    fun currentStillSize(): FrameSize? = stillSize

    /** True when a JPEG output exists on the extension session. */
    val hasJpegOutput: Boolean get() = stillOutput != null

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

    /** Records the physical display rotation still orientation uses. */
    fun setCaptureDisplayRotationDegrees(degrees: Int) {
        captureDisplayRotationDegrees = CaptureRotation.normalize(degrees)
    }

    /**
     * Opens [cameraId] as a NIGHT extension session on [surface]. Probes first;
     * an unusable lens reports [Listener.onError] without opening the device.
     */
    fun open(
        cameraId: String,
        surface: Surface,
        requestedSize: FrameSize,
    ) {
        coordinator.open(OpenParams(cameraId, surface, requestedSize)) { params ->
            val probe = Camera2ExtensionProbe.probeNight(snapshot, stillResolution)
            probeResult = probe
            if (!probe.usable) {
                coordinator.reportError(
                    "Camera2 NIGHT extension unusable for camera ${params.cameraId}: ${probe.rejectionReason}",
                )
                return@open
            }
            val previewSizes =
                snapshot
                    .extensionSupportFor(probe.mode)
                    ?.previewSizes
                    .orEmpty()
                    .map { FrameSize.from(it) }
                    .distinct()
            val selected =
                StreamSelection.selectPreviewSizeForView(
                    params.requestedSize,
                    previewSizes,
                    snapshot.sensorOrientationDegrees,
                    displayRotationDegrees,
                    snapshot.lensFacing,
                )
            if (selected == null) {
                coordinator.reportError("no extension preview sizes for camera ${params.cameraId}")
                return@open
            }
            previewSurface = params.surface
            previewSize = selected
            coordinator.openDevice(params.cameraId) { opened, gen ->
                configureSession(opened, gen)
            }
        }
    }

    /** Takes one extension still and delivers the paired [CapturedStill] to [callback]. */
    fun capture(
        callback: StillCallback,
        displayRotationDegrees: Int? = null,
        mirrored: Boolean = false,
        jpegQuality: Int = StillFormatRouting.JPEG_QUALITY,
    ) {
        executor.execute {
            val session = coordinator.captureSession
            val output = stillOutput
            when {
                state != SessionState.STREAMING || session == null ->
                    callback.onStillFailed("extension still capture requires a streaming session")
                output == null ->
                    callback.onStillFailed("no JPEG output on this extension session")
                stillDelivery.isInFlight ->
                    callback.onStillFailed("an extension still capture is already in flight")
                else -> {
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
            }
        }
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
        previewSurface = null
    }

    private fun issueRepeatingRequest() {
        val session = coordinator.captureSession ?: return
        val surface = previewSurface ?: return
        if (state != SessionState.STREAMING) return
        val params = Camera2Controls.resolve(controls, snapshot)
        runCatching { session.setRepeatingPreview(params, surface) }
            .onFailure { coordinator.reportError("setRepeatingPreview failed: ${it.message}") }
    }

    private fun configureSession(
        opened: DeviceHandle,
        gen: Long,
    ) {
        val surface = previewSurface ?: return
        val probe = probeResult ?: return
        if (coordinator.transition(SessionEvent.CONFIGURE_REQUESTED) !is TransitionResult.Applied) return
        val jpegSize = probe.stillSize
        val output =
            jpegSize?.let { size ->
                runCatching { driver.createStillOutput(size) }.getOrNull()?.also { created ->
                    created.setListener(
                        JpegImageListener { bytes, width, height, _ ->
                            stillDelivery.onBytes(bytes, width, height, StillOutputTag.JPEG)
                        },
                    )
                }
            }
        stillOutput = output
        stillSize = if (output != null) jpegSize else null
        if (output == null) {
            coordinator.dispatch(gen, SessionEvent.CONFIGURE_FAILED)
            coordinator.reportError("no JPEG still output for Camera2 NIGHT extension session")
            coordinator.teardownNow()
            return
        }
        val callback =
            coordinator.sessionCallback(
                gen = gen,
                configureFailedMessage = "extension capture session configure failed",
                onStreamingReady = {
                    issueRepeatingRequest()
                    probeResult?.let { listener?.onStreaming(it) }
                },
            )
        runCatching {
            opened.createExtensionCaptureSession(probe.mode, listOf(surface, output.surface), callback)
        }.onFailure {
            coordinator.dispatch(gen, SessionEvent.CONFIGURE_FAILED)
            coordinator.reportError("createExtensionCaptureSession failed: ${it.message}")
            coordinator.teardownNow()
        }
    }
}
