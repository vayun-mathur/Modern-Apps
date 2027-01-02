package com.vayunmathur.camera.platform.camera2

import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraDevice
import java.util.concurrent.RejectedExecutionException

/**
 * Classifies Camera2 session errors so preview holders only step down output
 * profiles (or latch fatal bind failures) on pipeline/configure/HAL faults,
 * never on transient external/policy interruptions.
 */
enum class Camera2ErrorKind {
    /** Configure, stream-combination, HAL streaming/stall, or fatal device/service error. */
    PIPELINE,

    /** External/policy interruption: camera disabled by policy, in use, max cameras, permission, or disconnect. */
    TRANSIENT,
}

/** Pure error classifier for Camera2 device callbacks and `openCamera` exceptions. */
object Camera2ErrorClassifier {
    fun classifyDeviceError(errorCode: Int): Camera2ErrorKind =
        when (errorCode) {
            CameraDevice.StateCallback.ERROR_CAMERA_IN_USE,
            CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE,
            CameraDevice.StateCallback.ERROR_CAMERA_DISABLED,
            -> Camera2ErrorKind.TRANSIENT
            CameraDevice.StateCallback.ERROR_CAMERA_DEVICE,
            CameraDevice.StateCallback.ERROR_CAMERA_SERVICE,
            -> Camera2ErrorKind.PIPELINE
            else -> Camera2ErrorKind.PIPELINE
        }

    fun classifyOpenFailure(error: Throwable): Camera2ErrorKind =
        when (error) {
            is SecurityException -> Camera2ErrorKind.TRANSIENT
            is CameraAccessException ->
                when (error.reason) {
                    CameraAccessException.CAMERA_DISABLED,
                    CameraAccessException.CAMERA_DISCONNECTED,
                    CameraAccessException.CAMERA_IN_USE,
                    CameraAccessException.MAX_CAMERAS_IN_USE,
                    -> Camera2ErrorKind.TRANSIENT
                    else -> Camera2ErrorKind.PIPELINE
                }
            else -> Camera2ErrorKind.PIPELINE
        }
}

/**
 * Shared Camera2 device + capture-session lifecycle coordinator used by
 * [Camera2Session], [Camera2ExtensionSession], and [Camera2HighSpeedSession].
 *
 * Centralises:
 * 1. Generation-guarded callbacks via [SessionStateMachine] so callbacks from
 *    torn-down generations are always dropped.
 * 2. Serialized close -> `onClosed` -> reopen handoff: `CameraDevice.close()`
 *    only initiates HAL teardown, so an `open` arriving in that window is
 *    parked and issued from the real `onClosed` callback instead of racing
 *    `openCamera` against the closing device.
 * 3. Leak-free error recovery back to [SessionState.CLOSED] on every device
 *    error, disconnect, or configure failure.
 *
 * All state mutations run on [executor].
 */
internal class Camera2DeviceCoordinator<OpenRequest>(
    private val driver: Camera2Driver,
    private val executor: Camera2Executor,
    private val stateMachine: SessionStateMachine = SessionStateMachine(),
    private val onStateChanged: (SessionState) -> Unit,
    private val onError: (String, Camera2ErrorKind) -> Unit,
    private val onCloseOutputs: () -> Unit,
) {
    val state: SessionState get() = stateMachine.state
    val generation: Long get() = stateMachine.generation

    var device: DeviceHandle? = null
        private set

    var captureSession: CaptureSessionHandle? = null
        private set

    private var awaitingDeviceClosedGeneration: Long? = null
    private var deviceCallbackGeneration: Long? = null
    private var deviceClosedGeneration: Long? = null
    private var pendingOpen: Pair<OpenRequest, (OpenRequest) -> Unit>? = null
    private var shutdownAfterClosed: (() -> Unit)? = null
    private var cancelShutdownTimeout: (() -> Unit)? = null

    fun isCurrent(candidateGeneration: Long): Boolean = stateMachine.isCurrent(candidateGeneration)

    /** Schedules [prepareAndOpen] on [executor], parking it if the prior device is still closing. */
    fun open(
        request: OpenRequest,
        prepareAndOpen: (OpenRequest) -> Unit,
    ) {
        executor.execute {
            if (awaitingDeviceClosedGeneration != null) {
                pendingOpen = request to prepareAndOpen
                return@execute
            }
            openOnExecutor(request, prepareAndOpen)
        }
    }

    /** Schedules [teardownNow] on [executor]. Idempotent. */
    fun close() {
        executor.execute { teardownNow() }
    }

    /**
     * Tears down the session on [executor] and invokes [onComplete] on [executor]
     * once no `CameraDevice.close()` is still awaiting `onClosed` — immediately
     * when no device was closing, or from `DeviceCallback.onClosed` so the
     * handler thread stays alive for the HAL's `onClosed` callback (avoiding
     * dead-thread Handler warnings). Falls back after [timeoutMs] if the HAL
     * never delivers `onClosed`.
     */
    fun closeAndThen(
        timeoutMs: Long = DEFAULT_CLOSE_DRAIN_TIMEOUT_MS,
        onComplete: () -> Unit,
    ) {
        val posted =
            runCatching {
                executor.execute {
                    teardownNow()
                    if (awaitingDeviceClosedGeneration == null) {
                        onComplete()
                    } else {
                        shutdownAfterClosed = onComplete
                        cancelShutdownTimeout?.invoke()
                        cancelShutdownTimeout =
                            executor.postDelayed(timeoutMs) {
                                val pending = shutdownAfterClosed ?: return@postDelayed
                                shutdownAfterClosed = null
                                cancelShutdownTimeout = null
                                awaitingDeviceClosedGeneration = null
                                pending()
                            }
                    }
                }
                true
            }.getOrDefault(false)
        if (!posted) onComplete()
    }

    /** Opens [cameraId] on [executor] and invokes [onConfigure] once the device opens. */
    fun openDevice(
        cameraId: String,
        onConfigure: (DeviceHandle, Long) -> Unit,
    ) {
        if (transition(SessionEvent.OPEN_REQUESTED) !is TransitionResult.Applied) return
        val gen = stateMachine.generation
        deviceCallbackGeneration = gen
        runCatching {
            driver.openCamera(cameraId, DeviceCallbackImpl(gen, onConfigure))
        }.onFailure { error ->
            dispatch(gen, SessionEvent.ERROR_OCCURRED)
            reportError(
                "openCamera failed for $cameraId: ${error.message}",
                Camera2ErrorClassifier.classifyOpenFailure(error),
            )
            teardownNow()
        }
    }

    /** Creates a generation-guarded [CaptureSessionCallback] wired to this coordinator. */
    fun sessionCallback(
        gen: Long,
        configureFailedMessage: String,
        onStreamingReady: (CaptureSessionHandle) -> Unit,
        onConfigureFailedRetry: ((Long) -> Boolean)? = null,
    ): CaptureSessionCallback =
        object : CaptureSessionCallback {
            override fun onConfigured(session: CaptureSessionHandle) {
                if (!stateMachine.isCurrent(gen)) {
                    runCatching { session.close() }
                    return
                }
                if (dispatch(gen, SessionEvent.SESSION_CONFIGURED) !is TransitionResult.Applied) {
                    runCatching { session.close() }
                    return
                }
                captureSession = session
                onStreamingReady(session)
            }

            override fun onConfigureFailed() {
                if (!stateMachine.isCurrent(gen)) return
                if (onConfigureFailedRetry?.invoke(gen) == true) return
                dispatch(gen, SessionEvent.CONFIGURE_FAILED)
                reportError(configureFailedMessage)
                teardownNow()
            }

            override fun onClosed() {
                // Session close follows device teardown; the device callback drives CLOSED.
            }
        }

    /** Synchronous executor-thread teardown and error-recovery path back to [SessionState.CLOSED]. */
    fun teardownNow() {
        pendingOpen = null
        if (stateMachine.state == SessionState.CLOSED) return
        val gen = stateMachine.beginTeardown()
        runCatching { captureSession?.close() }
        captureSession = null
        onCloseOutputs()
        val closingDevice = device
        if (closingDevice != null) {
            awaitingDeviceClosedGeneration =
                deviceCallbackGeneration?.takeIf { it != deviceClosedGeneration }
            runCatching { closingDevice.close() }
                .onFailure { awaitingDeviceClosedGeneration = null }
        }
        device = null
        dispatch(gen, SessionEvent.DEVICE_CLOSED)
        if (stateMachine.state == SessionState.CLOSING) {
            stateMachine.completeTeardown()
        }
        notifyState()
    }

    fun transition(event: SessionEvent): TransitionResult {
        val result = stateMachine.transition(event)
        if (result is TransitionResult.Applied) notifyState()
        return result
    }

    fun dispatch(
        gen: Long,
        event: SessionEvent,
    ): TransitionResult {
        val result = stateMachine.dispatch(gen, event)
        if (result is TransitionResult.Applied) notifyState()
        return result
    }

    fun reportError(
        message: String,
        kind: Camera2ErrorKind = Camera2ErrorKind.PIPELINE,
    ) {
        onError(message, kind)
    }

    private fun openOnExecutor(
        request: OpenRequest,
        prepareAndOpen: (OpenRequest) -> Unit,
    ) {
        if (stateMachine.state == SessionState.ERROR) {
            teardownNow()
        }
        if (stateMachine.state != SessionState.CLOSED) return
        prepareAndOpen(request)
    }

    private fun notifyState() {
        onStateChanged(stateMachine.state)
    }

    private inner class DeviceCallbackImpl(
        private val gen: Long,
        private val onConfigure: (DeviceHandle, Long) -> Unit,
    ) : DeviceCallback {
        override fun onOpened(device: DeviceHandle) {
            if (!stateMachine.isCurrent(gen)) {
                runCatching { device.close() }
                return
            }
            if (dispatch(gen, SessionEvent.DEVICE_OPENED) !is TransitionResult.Applied) {
                runCatching { device.close() }
                return
            }
            this@Camera2DeviceCoordinator.device = device
            onConfigure(device, gen)
        }

        override fun onClosed() {
            deviceClosedGeneration = gen
            if (awaitingDeviceClosedGeneration == gen) {
                awaitingDeviceClosedGeneration = null
                val afterClose = shutdownAfterClosed
                if (afterClose != null) {
                    shutdownAfterClosed = null
                    cancelShutdownTimeout?.invoke()
                    cancelShutdownTimeout = null
                    afterClose()
                    return
                }
                val pending = pendingOpen
                pendingOpen = null
                if (pending != null && stateMachine.state == SessionState.CLOSED) {
                    openOnExecutor(pending.first, pending.second)
                }
                return
            }
            dispatch(gen, SessionEvent.DEVICE_CLOSED)
        }

        override fun onDisconnected() {
            if (!stateMachine.isCurrent(gen)) return
            dispatch(gen, SessionEvent.ERROR_OCCURRED)
            reportError("camera disconnected", Camera2ErrorKind.TRANSIENT)
            teardownNow()
        }

        override fun onError(errorCode: Int) {
            if (!stateMachine.isCurrent(gen)) return
            dispatch(gen, SessionEvent.ERROR_OCCURRED)
            reportError(
                "camera open error $errorCode",
                Camera2ErrorClassifier.classifyDeviceError(errorCode),
            )
            teardownNow()
        }
    }

    companion object {
        const val DEFAULT_CLOSE_DRAIN_TIMEOUT_MS = 1_000L
    }
}

/**
 * Shared pairing coordinator for one in-flight still capture across
 * [Camera2Session] and [Camera2ExtensionSession]: matches `CaptureResult`
 * metadata with `ImageReader` JPEG / JPEG_R bytes by [StillOutputTag] and
 * delivers or fails the capture exactly once on [executor].
 */
internal class StillDeliveryCoordinator(
    private val executor: Camera2Executor,
) {
    internal class Pending(
        val params: ResolvedStillParams,
        val tag: StillOutputTag,
        val onCaptured: (CapturedStill) -> Unit,
        val onFailed: (String) -> Unit,
        var rawMetadata: RawStillMetadata? = null,
        var jpegBytes: ByteArray? = null,
        var jpegWidth: Int = 0,
        var jpegHeight: Int = 0,
    )

    var pending: Pending? = null
        private set

    val isInFlight: Boolean get() = pending != null

    fun begin(
        params: ResolvedStillParams,
        tag: StillOutputTag = StillOutputTag.JPEG,
        onCaptured: (CapturedStill) -> Unit,
        onFailed: (String) -> Unit,
    ): Pending {
        val next = Pending(params, tag, onCaptured, onFailed)
        pending = next
        return next
    }

    fun clearIfMatches(candidate: Pending) {
        if (pending === candidate) pending = null
    }

    fun cancelForTeardown(reason: String = "session closed during capture") {
        val active = pending ?: return
        pending = null
        runCatching { active.onFailed(reason) }
    }

    fun onResult(
        candidate: Pending,
        metadata: RawStillMetadata,
    ) {
        postQuietly {
            if (pending !== candidate) return@postQuietly
            candidate.rawMetadata = metadata
            deliverIfReady(candidate)
        }
    }

    fun onBytes(
        bytes: ByteArray,
        width: Int,
        height: Int,
        tag: StillOutputTag = StillOutputTag.JPEG,
    ) {
        postQuietly {
            val active = pending ?: return@postQuietly
            if (active.tag != tag) return@postQuietly
            active.jpegBytes = bytes
            active.jpegWidth = width
            active.jpegHeight = height
            deliverIfReady(active)
        }
    }

    fun fail(
        candidate: Pending,
        message: String,
    ) {
        postQuietly {
            if (pending !== candidate) return@postQuietly
            pending = null
            candidate.onFailed(message)
        }
    }

    private fun deliverIfReady(candidate: Pending) {
        val raw = candidate.rawMetadata ?: return
        val bytes = candidate.jpegBytes ?: return
        pending = null
        candidate.onCaptured(
            CapturedStill(
                jpegBytes = bytes,
                jpegWidth = candidate.jpegWidth,
                jpegHeight = candidate.jpegHeight,
                metadata =
                    StillMetadataMapper.map(
                        raw,
                        candidate.params.jpegOrientationDegrees,
                        candidate.params.mirrored,
                    ),
                tag = candidate.tag,
            ),
        )
    }

    private inline fun postQuietly(crossinline block: () -> Unit) {
        try {
            executor.execute { block() }
        } catch (_: RejectedExecutionException) {
            // Session executor has shut down; drop late delivery.
        }
    }
}
