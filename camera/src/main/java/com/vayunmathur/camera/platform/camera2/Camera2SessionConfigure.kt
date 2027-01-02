package com.vayunmathur.camera.platform.camera2

import android.graphics.ImageFormat
import android.view.Surface
import com.vayunmathur.library.log.Log

/**
 * Session-configuration plumbing for [Camera2Session]: creating the
 * still/ring/analysis outputs for one open and creating the capture
 * session over them (with single-step analysis-combo fallback).
 */
internal fun Camera2Session.configureSession(
    opened: DeviceHandle,
    gen: Long,
    reuseOutputs: Boolean = false,
) {
    if (previewSurface == null) return
    if (coordinator.transition(SessionEvent.CONFIGURE_REQUESTED) !is TransitionResult.Applied) return
    if (reuseOutputs) {
        createCaptureSessionWithAnalysisFallback(opened, gen)
        return
    }
    val consumer = analysisConsumer
    val plan =
        StreamSelection.planSessionStreams(
            snapshot = snapshot,
            ringEnabled = ringConfig.enabled,
            rawEnabled = rawRingConfig.enabled,
            ultraHdrEnabled = ultraHdrEnabled,
            hasAnalysisConsumer = consumer != null && !analysisComboDropped,
            allowHighResolutionStill = highResolutionStillEnabled,
            stillResolution = stillResolution,
        )
    val jpegSize = plan.jpeg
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

    val jpegRSize = plan.jpegR
    val createdUltraHdr =
        jpegRSize?.let { size ->
            runCatching { driver.createUltraHdrStillOutput(size) }.getOrNull()?.also { created ->
                created.setListener(
                    JpegImageListener { bytes, width, height, _ ->
                        stillDelivery.onBytes(bytes, width, height, StillOutputTag.ULTRA_HDR_JPEG_R)
                    },
                )
            }
        }
    ultraHdrOutput = createdUltraHdr
    ultraHdrSize = if (createdUltraHdr != null) jpegRSize else null

    val selectedRingSize = plan.ring
    val createdRing =
        selectedRingSize?.let { size ->
            runCatching {
                driver.createRingOutput(size, ringConfig.capacity + YuvRingOutput.ACQUIRE_HEADROOM)
            }.getOrNull()?.also { created ->
                created.setListener(RingFrameListener { frame -> onRingFrame(frame) })
            }
        }
    ringOutput = createdRing
    ringSize = if (createdRing != null) selectedRingSize else null

    val selectedRawSize = plan.raw
    val selectedRawFormat = if (selectedRawSize != null) snapshot.rawRingFormat else null
    val createdRawRing =
        if (selectedRawSize != null && selectedRawFormat != null) {
            runCatching {
                driver.createRawRingOutput(
                    selectedRawSize,
                    selectedRawFormat,
                    rawRingConfig.capacity + YuvRingOutput.ACQUIRE_HEADROOM,
                )
            }.getOrNull()?.also { created ->
                created.setListener(RawRingFrameListener { frame -> onRawRingFrame(frame) })
            }
        } else {
            null
        }
    rawRingOutput = createdRawRing
    rawRingSize = if (createdRawRing != null) selectedRawSize else null
    rawRingFormat = if (createdRawRing != null) selectedRawFormat else null

    val selectedAnalysisSize = plan.analysis
    val createdAnalysis =
        if (selectedAnalysisSize != null && consumer != null) {
            runCatching {
                driver.createAnalysisOutput(
                    selectedAnalysisSize,
                    consumer,
                    AnalysisFrameMetadata(
                        sensorOrientationDegrees = snapshot.sensorOrientationDegrees,
                        lensFacing = snapshot.lensFacing,
                        displayRotationDegrees = { captureDisplayRotationDegrees },
                    ),
                )
            }.getOrNull()
        } else {
            null
        }
    analysisOutput = createdAnalysis
    analysisSize = if (createdAnalysis != null) selectedAnalysisSize else null
    Log.status(
        "Camera2Session",
        "configure attempt gen=$gen reuse=$reuseOutputs hw=${snapshot.hardwareLevel} " +
            "preview=${previewSurface?.let { "set" }} jpeg=$jpegSize jpegR=$jpegRSize " +
            "ring=$selectedRingSize raw=$selectedRawSize/$selectedRawFormat analysis=$selectedAnalysisSize",
    )
    createCaptureSessionWithAnalysisFallback(opened, gen)
}

/** Surfaces for one configure attempt: preview + every live output. */
internal fun Camera2Session.configuredSurfaces(): List<Surface> =
    listOfNotNull(
        previewSurface,
        stillOutput?.surface,
        ultraHdrOutput?.surface,
        ringOutput?.surface,
        rawRingOutput?.surface,
        analysisOutput?.surface,
    )

/**
 * Creates the capture session over [configuredSurfaces]. On a configure
 * failure with analysis present, drops analysis and retries once without it so
 * analysis never costs the preview.
 */
internal fun Camera2Session.createCaptureSessionWithAnalysisFallback(
    opened: DeviceHandle,
    gen: Long,
) {
    val callback =
        coordinator.sessionCallback(
            gen = gen,
            configureFailedMessage = "capture session configure failed",
            onStreamingReady = { onStreamingConfigured() },
            onConfigureFailedRetry = { failedGen ->
                val liveDevice = coordinator.device
                if (analysisOutput != null && !analysisComboDropped && liveDevice != null) {
                    coordinator.dispatch(failedGen, SessionEvent.CONFIGURE_FAILED)
                    dropAnalysisOutput()
                    configureSession(liveDevice, failedGen, reuseOutputs = true)
                    true
                } else {
                    false
                }
            },
        )
    val currentRingSize = ringSize
    runCatching {
        if (ringOutput != null && currentRingSize != null && snapshot.supportsYuvRingReprocess) {
            opened.createReprocessableCaptureSession(
                ReprocessInputConfig(currentRingSize.width, currentRingSize.height, ImageFormat.YUV_420_888),
                configuredSurfaces(),
                callback,
            )
        } else {
            opened.createCaptureSession(configuredSurfaces(), callback)
        }
    }.onFailure {
        if (analysisOutput != null && !analysisComboDropped) {
            dropAnalysisOutput()
            createCaptureSessionWithAnalysisFallback(opened, gen)
        } else {
            coordinator.dispatch(gen, SessionEvent.CONFIGURE_FAILED)
            coordinator.reportError("createCaptureSession failed: ${it.message}", Camera2ErrorKind.PIPELINE)
            coordinator.teardownNow()
        }
    }
}

/** Drops the analysis output (combo degrade); preview/still keep serving. */
internal fun Camera2Session.dropAnalysisOutput() {
    analysisComboDropped = true
    runCatching { analysisOutput?.close() }
    analysisOutput = null
    analysisSize = null
}
