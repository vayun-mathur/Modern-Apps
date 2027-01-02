package com.vayunmathur.camera.platform.camera2

import android.view.Surface

/**
 * Constrained high-speed Camera2 session for Slo-Mo recording.
 *
 * Configures a constrained high-speed capture session over caller-owned
 * encoder + preview surfaces and streams a `TEMPLATE_RECORD` repeating burst
 * pinned to the exact operating point from [HighSpeedPlanner]. Lifecycle,
 * reopen serialization, and error recovery are owned by
 * [Camera2DeviceCoordinator].
 */
class Camera2HighSpeedSession(
    driver: Camera2Driver,
    private val executor: Camera2Executor,
    private val snapshot: LensCharacteristicsSnapshot,
    stateMachine: SessionStateMachine = SessionStateMachine(),
    private val listener: Listener? = null,
) {
    /** Session lifecycle notifications; all fire on the executor thread. */
    interface Listener {
        fun onStateChanged(state: SessionState) {}

        fun onError(message: String) {}

        fun onStreaming(selection: HighSpeedSelection) {}
    }

    private data class OpenParams(
        val cameraId: String,
        val encoderSurface: Surface,
        val previewSurface: Surface,
    )

    private val coordinator =
        Camera2DeviceCoordinator<OpenParams>(
            driver = driver,
            executor = executor,
            stateMachine = stateMachine,
            onStateChanged = { listener?.onStateChanged(it) },
            onError = { message, _ -> listener?.onError(message) },
            onCloseOutputs = {},
        )

    val state: SessionState get() = coordinator.state

    private var selection: HighSpeedSelection? = null

    /** Opens [cameraId] for slo-mo onto [encoderSurface] + [previewSurface]. */
    fun open(
        cameraId: String,
        encoderSurface: Surface,
        previewSurface: Surface,
    ) {
        coordinator.open(OpenParams(cameraId, encoderSurface, previewSurface)) { params ->
            val selected = HighSpeedPlanner.select(snapshot)
            if (selected == null) {
                coordinator.reportError("no constrained high-speed slo-mo point for camera ${params.cameraId}")
                return@open
            }
            selection = selected
            coordinator.openDevice(params.cameraId) { opened, gen ->
                configureSession(opened, gen, params.encoderSurface, params.previewSurface)
            }
        }
    }

    /** The operating point chosen at [open], or null before a successful open. */
    fun currentSelection(): HighSpeedSelection? = selection

    /**
     * Stops the repeating high-speed request before invoking [eosSignal] so
     * no frame enters the encoder after EOS. Caller-owned surfaces stay open.
     */
    fun stopRecording(eosSignal: () -> Unit) {
        executor.execute {
            if (state != SessionState.STREAMING) return@execute
            runCatching { coordinator.captureSession?.stopRepeating() }
                .onFailure { coordinator.reportError("stopRepeating failed: ${it.message}") }
            eosSignal()
        }
    }

    /** Tears the session down; idempotent. Caller-owned surfaces are not released here. */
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

    private fun configureSession(
        opened: DeviceHandle,
        gen: Long,
        encoderSurface: Surface,
        previewSurface: Surface,
    ) {
        if (coordinator.transition(SessionEvent.CONFIGURE_REQUESTED) !is TransitionResult.Applied) return
        val callback =
            coordinator.sessionCallback(
                gen = gen,
                configureFailedMessage = "constrained high-speed session configure failed",
                onStreamingReady = {
                    issueRepeatingRequest(encoderSurface, previewSurface)
                    selection?.let { listener?.onStreaming(it) }
                },
            )
        runCatching {
            opened.createConstrainedHighSpeedCaptureSession(
                listOf(encoderSurface, previewSurface),
                callback,
            )
        }.onFailure {
            coordinator.dispatch(gen, SessionEvent.CONFIGURE_FAILED)
            coordinator.reportError("createConstrainedHighSpeedCaptureSession failed: ${it.message}")
            coordinator.teardownNow()
        }
    }

    private fun issueRepeatingRequest(
        encoderSurface: Surface,
        previewSurface: Surface,
    ) {
        val session = coordinator.captureSession ?: return
        val selected = selection ?: return
        if (state != SessionState.STREAMING) return
        val params = HighSpeedPlanner.resolveRequest(selected)
        runCatching {
            session.setRepeatingHighSpeed(params, listOf(encoderSurface, previewSurface))
        }.onFailure { coordinator.reportError("setRepeatingHighSpeed failed: ${it.message}") }
    }
}
