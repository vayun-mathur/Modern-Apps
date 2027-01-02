package com.vayunmathur.camera.platform.camera2

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraExtensionSession
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ExtensionSessionConfiguration
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.os.Handler
import android.view.Surface

/** Real extension-session handle over a `CameraExtensionSession` (API 31+). */
internal class AndroidExtensionSessionHandle(
    private val device: CameraDevice,
    private val session: CameraExtensionSession,
    private val handler: Handler,
) : CaptureSessionHandle {
    private val executor = java.util.concurrent.Executor { command -> handler.post(command) }

    override fun setRepeatingPreview(
        params: ResolvedRequestParams,
        target: Surface,
    ) {
        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        builder.applyPreviewParams(params, target)
        session.setRepeatingRequest(builder.build(), executor, NoOpExtensionCallback)
    }

    override fun captureStill(
        params: ResolvedStillParams,
        stillTarget: Surface,
        callback: StillResultCallback,
    ) {
        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
        builder.applyStillParams(params, stillTarget)
        val completed =
            java.util.concurrent.atomic
                .AtomicBoolean(false)
        session.capture(
            builder.build(),
            executor,
            object : CameraExtensionSession.ExtensionCaptureCallback() {
                override fun onCaptureResultAvailable(
                    session: CameraExtensionSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult,
                ) {
                    if (completed.compareAndSet(false, true)) callback.onCompleted(result.toRawStillMetadata())
                }

                override fun onCaptureSequenceCompleted(
                    session: CameraExtensionSession,
                    sequenceId: Int,
                ) {
                    // API 31/32 and OEMs without extension results never call onCaptureResultAvailable.
                    if (completed.compareAndSet(false, true)) callback.onCompleted(RawStillMetadata())
                }

                override fun onCaptureSequenceAborted(
                    session: CameraExtensionSession,
                    sequenceId: Int,
                ) {
                    if (completed.compareAndSet(false, true)) callback.onFailed("extension capture aborted")
                }

                override fun onCaptureFailed(
                    session: CameraExtensionSession,
                    request: CaptureRequest,
                ) {
                    if (completed.compareAndSet(false, true)) callback.onFailed("extension capture failed")
                }
            },
        )
    }

    override fun close() {
        runCatching { session.close() }
    }

    private object NoOpExtensionCallback : CameraExtensionSession.ExtensionCaptureCallback()
}

internal class AndroidCaptureSessionHandle(
    private val device: CameraDevice,
    private val session: CameraCaptureSession,
    private val handler: Handler,
    private val inputSurface: Surface? = null,
) : CaptureSessionHandle {
    private var imageWriter: android.media.ImageWriter? = null

    // Reprocess requests are built from a frame's TotalCaptureResult
    // (createReprocessCaptureRequest), so preview results are retained
    // by sensor timestamp until their ring image is consumed/evicted.
    private val previewResults = LinkedHashMap<Long, TotalCaptureResult>()

    override val isReprocessable: Boolean get() = inputSurface != null

    override fun setRepeatingPreview(
        params: ResolvedRequestParams,
        target: Surface,
    ) {
        setRepeatingStreaming(params, listOf(target), null)
    }

    private var lastAfRegions: List<MeteringRegion> = emptyList()
    private var lastAeRegions: List<MeteringRegion> = emptyList()
    private var lastPreviewParams: ResolvedRequestParams? = null
    private var lastPreviewSurface: Surface? = null

    @Volatile
    private var activePrecaptureObserver: ((Int?) -> Unit)? = null

    override fun setRepeatingStreaming(
        params: ResolvedRequestParams,
        targets: List<Surface>,
        callback: PreviewResultCallback?,
    ) {
        lastPreviewParams = params
        lastPreviewSurface = targets.firstOrNull()
        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        builder.applyPreviewParams(params, targets.first(), includeTriggers = false)
        targets.drop(1).forEach { builder.addTarget(it) }
        var consecutiveFailures = 0
        var consecutiveBufferLosses = 0
        var lastBufferLostFrame = -1L
        val captureCallback =
            object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult,
                ) {
                    consecutiveFailures = 0
                    if (result.frameNumber != lastBufferLostFrame) {
                        consecutiveBufferLosses = 0
                    }
                    activePrecaptureObserver?.invoke(result.get(CaptureResult.CONTROL_AE_STATE))
                    if (callback != null) {
                        result.get(CaptureResult.SENSOR_TIMESTAMP)?.let { ts ->
                            previewResults[ts] = result
                            while (previewResults.size > 16) {
                                previewResults.remove(previewResults.keys.first())
                            }
                        }
                        callback.onPreviewResult(result.toRawStillMetadata())
                    }
                }

                override fun onCaptureFailed(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    failure: android.hardware.camera2.CaptureFailure,
                ) {
                    consecutiveFailures++
                    com.vayunmathur.library.log.Log.status(
                        "Camera2Session",
                        "repeating onCaptureFailed count=$consecutiveFailures reason=${failure.reason} " +
                            "frame=${failure.frameNumber} wasImageCaptured=${failure.wasImageCaptured()}",
                    )
                    if (consecutiveFailures == CONSECUTIVE_STREAMING_FAILURE_THRESHOLD) {
                        callback?.onStreamingFailure(
                            "repeating capture failed $consecutiveFailures times (reason ${failure.reason})",
                        )
                    }
                }

                override fun onCaptureBufferLost(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    target: Surface,
                    frameNumber: Long,
                ) {
                    lastBufferLostFrame = frameNumber
                    consecutiveBufferLosses++
                    com.vayunmathur.library.log.Log.status(
                        "Camera2Session",
                        "repeating onCaptureBufferLost count=$consecutiveBufferLosses frame=$frameNumber",
                    )
                    if (consecutiveBufferLosses == CONSECUTIVE_BUFFER_LOSS_THRESHOLD) {
                        callback?.onStreamingFailure(
                            "repeating capture lost $consecutiveBufferLosses consecutive buffers (frame $frameNumber)",
                        )
                    }
                }
            }
        session.setRepeatingRequest(builder.build(), captureCallback, handler)
        // Fire AF/AE triggers as a one-shot capture only when metering regions are newly set/changed
        // (putting START triggers in a repeating request restarts AF/AE on every frame).
        val triggerNeeded =
            (params.afRegions.isNotEmpty() && params.afRegions != lastAfRegions) ||
                (params.aeRegions.isNotEmpty() && params.aeRegions != lastAeRegions)
        lastAfRegions = params.afRegions
        lastAeRegions = params.aeRegions
        if (triggerNeeded) {
            runCatching {
                val triggerBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                triggerBuilder.applyPreviewParams(params, targets.first(), includeTriggers = true)
                session.capture(triggerBuilder.build(), null, handler)
            }
        }
    }

    override fun captureReprocess(
        params: ResolvedStillParams,
        stillTarget: Surface,
        frame: RingHeldFrame,
        callback: StillResultCallback,
    ): Boolean {
        val input = inputSurface ?: return false
        val image = frame.nativeImageForReprocess as? android.media.Image ?: return false
        val inputResult = previewResults.remove(frame.meta.sensorTimestampNs) ?: return false
        return runCatching {
            val writer =
                imageWriter ?: android.media.ImageWriter.newInstance(input, 2).also {
                    imageWriter = it
                }
            val builder = device.createReprocessCaptureRequest(inputResult)
            builder.applyReprocessStillParams(params, stillTarget)
            val request = builder.build()
            writer.queueInputImage(image)
            session.capture(
                request,
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult,
                    ) {
                        callback.onCompleted(result.toRawStillMetadata())
                    }

                    override fun onCaptureFailed(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        failure: android.hardware.camera2.CaptureFailure,
                    ) {
                        callback.onFailed("reprocess capture failed (reason ${failure.reason})")
                    }
                },
                handler,
            )
            true
        }.getOrDefault(false)
    }

    override fun setRepeatingHighSpeed(
        params: ResolvedHighSpeedParams,
        targets: List<Surface>,
    ) {
        val highSpeed =
            session as? CameraConstrainedHighSpeedCaptureSession
                ?: throw IllegalStateException("not a constrained high-speed session")
        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
        builder.applyHighSpeedParams(params, targets)
        // High-speed sessions only accept requests batched via the
        // high-speed request list, issued as a repeating burst.
        val requests = highSpeed.createHighSpeedRequestList(builder.build())
        highSpeed.setRepeatingBurst(requests, null, handler)
    }

    override fun captureStill(
        params: ResolvedStillParams,
        stillTarget: Surface,
        callback: StillResultCallback,
    ) {
        val previewSurface = lastPreviewSurface
        val previewParams = lastPreviewParams
        if (!params.requiresAePrecapture || previewSurface == null || previewParams == null) {
            issueStillCaptureRequest(params, stillTarget, callback, cancelPrecaptureAfter = false)
            return
        }
        val stateMachine =
            AePrecaptureStateMachine(
                alwaysFlash = params.aeMode == CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH,
            )
        val fired =
            java.util.concurrent.atomic
                .AtomicBoolean(false)
        lateinit var timeoutRunnable: Runnable

        fun fireStillOnce() {
            if (!fired.compareAndSet(false, true)) return
            activePrecaptureObserver = null
            handler.removeCallbacks(timeoutRunnable)
            runCatching {
                issueStillCaptureRequest(params, stillTarget, callback, cancelPrecaptureAfter = true)
            }.onFailure { callback.onFailed("captureStill failed: ${it.message}") }
        }
        timeoutRunnable = Runnable { fireStillOnce() }
        activePrecaptureObserver = { aeState ->
            if (stateMachine.onAeState(aeState)) fireStillOnce()
        }
        handler.postDelayed(timeoutRunnable, AE_PRECAPTURE_TIMEOUT_MS)
        runCatching {
            val triggerBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            triggerBuilder.applyPreviewParams(
                previewParams.copy(aeMode = params.aeMode, flashMode = CameraMetadata.FLASH_MODE_OFF),
                previewSurface,
                includeTriggers = false,
            )
            triggerBuilder.set(
                CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START,
            )
            session.capture(
                triggerBuilder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult,
                    ) {
                        if (stateMachine.onAeState(result.get(CaptureResult.CONTROL_AE_STATE))) {
                            fireStillOnce()
                        }
                    }

                    override fun onCaptureFailed(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        failure: android.hardware.camera2.CaptureFailure,
                    ) {
                        fireStillOnce()
                    }
                },
                handler,
            )
        }.onFailure { fireStillOnce() }
    }

    private fun issueStillCaptureRequest(
        params: ResolvedStillParams,
        stillTarget: Surface,
        callback: StillResultCallback,
        cancelPrecaptureAfter: Boolean,
    ) {
        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
        builder.applyStillParams(params, stillTarget)
        session.capture(
            builder.build(),
            object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult,
                ) {
                    if (cancelPrecaptureAfter) cancelAePrecapture()
                    callback.onCompleted(result.toRawStillMetadata())
                }

                override fun onCaptureFailed(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    failure: android.hardware.camera2.CaptureFailure,
                ) {
                    if (cancelPrecaptureAfter) cancelAePrecapture()
                    callback.onFailed("capture failed (reason ${failure.reason})")
                }
            },
            handler,
        )
    }

    private fun cancelAePrecapture() {
        val previewSurface = lastPreviewSurface ?: return
        val previewParams = lastPreviewParams ?: return
        runCatching {
            val cancelBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            cancelBuilder.applyPreviewParams(previewParams, previewSurface, includeTriggers = false)
            cancelBuilder.set(
                CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_CANCEL,
            )
            session.capture(cancelBuilder.build(), null, handler)
        }
    }

    override fun stopRepeating() {
        runCatching { session.stopRepeating() }
    }

    override fun close() {
        activePrecaptureObserver = null
        runCatching { imageWriter?.close() }
        imageWriter = null
        session.close()
    }

    private companion object {
        const val AE_PRECAPTURE_TIMEOUT_MS = 1200L
        const val CONSECUTIVE_STREAMING_FAILURE_THRESHOLD = 3
        const val CONSECUTIVE_BUFFER_LOSS_THRESHOLD = 5
    }
}
