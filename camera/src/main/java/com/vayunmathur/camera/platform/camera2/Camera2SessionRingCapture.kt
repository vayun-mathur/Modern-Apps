package com.vayunmathur.camera.platform.camera2

import com.vayunmathur.camera.domain.StillFormatRouting

/**
 * Ring still captures for [Camera2Session]: serving a shutter from the YUV ZSL
 * reprocess ring via HAL hardware YUV-to-JPEG reprocessing (falling back to
 * hardware `TEMPLATE_STILL_CAPTURE` JPEG whenever reprocessing is unsupported
 * or refused), and handing RAW ring bursts to the night merge.
 */
fun Camera2Session.captureFromRing(
    callback: Camera2Session.StillCallback,
    shutterTimestampNs: Long? = null,
    displayRotationDegrees: Int? = null,
    mirrored: Boolean = false,
    jpegQuality: Int = StillFormatRouting.JPEG_QUALITY,
) {
    executor.execute {
        val session = captureSession
        when {
            state != SessionState.STREAMING || session == null ->
                callback.onStillFailed("ring capture requires a streaming session")
            stillDelivery.isInFlight ->
                callback.onStillFailed("a still capture is already in flight")
            controls.flashSetting != com.vayunmathur.camera.domain.FlashSetting.OFF ->
                startStillCapture(callback, displayRotationDegrees, mirrored, jpegQuality = jpegQuality)
            !snapshot.supportsYuvRingReprocess || ringOutput == null -> {
                if (stillOutput != null) {
                    startStillCapture(callback, displayRotationDegrees, mirrored, jpegQuality = jpegQuality)
                } else {
                    callback.onStillFailed("no YUV reprocess ring or JPEG output on this session")
                }
            }
            else -> {
                val shutter =
                    shutterTimestampNs
                        ?: latestPreviewTimestampNs
                        ?: ring.metas().maxOfOrNull { it.sensorTimestampNs }
                val selection = shutter?.let { ring.select(it) }
                if (selection !is RingSelection.Hit) {
                    startStillCapture(callback, displayRotationDegrees, mirrored, jpegQuality = jpegQuality)
                    return@execute
                }
                val held = ring.remove(selection.meta.sensorTimestampNs)
                if (held == null) {
                    startStillCapture(callback, displayRotationDegrees, mirrored, jpegQuality = jpegQuality)
                    return@execute
                }
                val params =
                    StillCapturePlanner.resolve(
                        state = controls,
                        snapshot = snapshot,
                        displayRotationDegrees =
                            displayRotationDegrees
                                ?: this@captureFromRing.captureDisplayRotationDegrees,
                        mirrored = mirrored,
                        jpegQuality = jpegQuality,
                    )
                val output = stillOutput
                val reprocessed =
                    output != null &&
                        run {
                            val pending =
                                stillDelivery.begin(
                                    params = params,
                                    tag = StillOutputTag.JPEG,
                                    onCaptured = callback::onStillCaptured,
                                    onFailed = callback::onStillFailed,
                                )
                            val started =
                                runCatching {
                                    session.captureReprocess(
                                        params,
                                        output.surface,
                                        held,
                                        object : StillResultCallback {
                                            override fun onCompleted(metadata: RawStillMetadata) {
                                                stillDelivery.onResult(pending, metadata)
                                            }

                                            override fun onFailed(message: String) {
                                                stillDelivery.fail(pending, message)
                                            }
                                        },
                                    )
                                }.getOrDefault(false)
                            if (!started) stillDelivery.clearIfMatches(pending)
                            started
                        }
                if (reprocessed) return@execute
                // Reprocess was refused or unavailable at runtime: release the raw preview
                // YUV frame and route through hardware TEMPLATE_STILL_CAPTURE JPEG instead of
                // software YuvImage encoding (which bypasses the vendor still ISP color pipeline).
                runCatching { held.close() }
                startStillCapture(callback, displayRotationDegrees, mirrored, jpegQuality = jpegQuality)
            }
        }
    }
}

/**
 * Hands the newest [count] exposure-complete RAW ring frames (oldest first, so
 * frame 0 is the merge reference) to [callback]. Caller owns closing them.
 */
fun Camera2Session.captureRawBurst(
    count: Int,
    callback: Camera2Session.RawBurstCallback,
    shutterTimestampNs: Long? = null,
) {
    executor.execute {
        when {
            state != SessionState.STREAMING ->
                callback.onRawBurstFailed("RAW burst requires a streaming session")
            rawRingOutput == null ->
                callback.onRawBurstFailed("no RAW ring output on this session")
            else -> {
                val shutter =
                    shutterTimestampNs
                        ?: latestPreviewTimestampNs
                        ?: rawRing.metas().maxOfOrNull { it.sensorTimestampNs }
                val burst = shutter?.let { rawRing.latestCompleteBurst(count, it) }.orEmpty()
                if (burst.size < 2) {
                    callback.onRawBurstFailed("RAW ring holds ${burst.size} complete frames, need 2+")
                    return@execute
                }
                val frames =
                    burst.mapNotNull { (frame, meta) ->
                        rawRing.remove(meta.sensorTimestampNs)?.let { frame }
                    }
                if (frames.size < 2) {
                    frames.forEach { runCatching { it.close() } }
                    callback.onRawBurstFailed("RAW ring frames vanished during burst selection")
                    return@execute
                }
                callback.onRawBurst(frames, burst.map { it.second })
            }
        }
    }
}
