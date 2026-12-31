package com.vayunmathur.camera.platform

import com.vayunmathur.camera.platform.camera2.AnalysisConsumer
import com.vayunmathur.camera.platform.camera2.AnalysisFrame

/**
 * Camera2 analysis wiring: the single plane consumer handed to every
 * Camera2 session's YUV analysis stream. It dispatches each frame to
 * the mode's current sink ([analysisSink]), which the screen effects
 * install per mode:
 * - PHOTO modes: [PhotoAnalyzer.onAnalysisFrame] (luma + QR + Motion
 *   Photo copies from planes/bitmaps),
 * - PORTRAIT: the bokeh segmenter over converted bitmaps,
 * - PANORAMA/PHOTOSPHERE: `PanoramaEngine.offerFrame` bitmaps,
 * - VIDEO modes: the Y-plane motion grid,
 * - SLOW_MO / NIGHT extension: no sink (null).
 *
 * One stable consumer for the session's whole life: the sink behind it
 * swaps with the mode, so a mode switch never reconfigures the session.
 */
internal fun CameraViewModel.camera2AnalysisConsumer(): AnalysisConsumer =
    AnalysisConsumer { frame -> dispatchAnalysisFrame(frame) }

/** Routes one Camera2 analysis frame to the wear preview tap first, then the mode sink. */
internal fun CameraViewModel.dispatchAnalysisFrame(frame: AnalysisFrame) {
    // Wear viewfinder tap runs FIRST on the brand-new sensor frame so the watch
    // never waits behind local analysis (luma/QR/Motion Photo/bokeh). It is
    // failure-isolated and performs only a fast watch-sized copy.
    wearPreviewTap?.let { tap -> runCatching { tap(frame) } }
    analysisSink?.invoke(frame)
    palmAnalysisTap?.let { tap -> runCatching { tap(frame) } }
}

/** Routes one TextureView preview bitmap to the watch preview tap (recycles if unused). */
internal fun CameraViewModel.dispatchWearPreviewBitmap(
    bitmap: android.graphics.Bitmap,
    rotationDegrees: Int,
) {
    val tap = wearPreviewBitmapTap
    if (tap == null) {
        if (!bitmap.isRecycled) bitmap.recycle()
        return
    }
    runCatching { tap(bitmap, rotationDegrees) }
}

/**
 * Wraps a recording-engine YUV_420_888 [android.media.Image] into a borrowed
 * [AnalysisFrame] and forwards it synchronously to [wearTap]. The caller still
 * owns and closes [image].
 */
internal fun forwardRecordingImageToWear(
    image: android.media.Image,
    rotationDegrees: Int,
    wearTap: (AnalysisFrame) -> Unit,
) {
    val width = image.width
    val height = image.height
    val planes = image.planes.map { plane ->
        com.vayunmathur.camera.domain.PlaneView(
            buffer = plane.buffer,
            rowStride = plane.rowStride,
            pixelStride = plane.pixelStride,
            width = width,
            height = height,
        )
    }
    if (planes.size < 3) return
    val frame = object : AnalysisFrame {
        override val width: Int = width
        override val height: Int = height
        override val timestampNs: Long = image.timestamp
        override val rotationDegrees: Int = rotationDegrees
        override val cropRect: com.vayunmathur.camera.domain.FrameCrop =
            com.vayunmathur.camera.domain.FrameCrop.fullFrame(width, height)
        override val yPlane: com.vayunmathur.camera.domain.PlaneView = planes[0]
        override val planes: List<com.vayunmathur.camera.domain.PlaneView> = planes
        override fun close() = Unit
    }
    runCatching { wearTap(frame) }
}

/** Installs (or clears, with null) the per-mode analysis sink. */
internal fun CameraViewModel.setAnalysisSink(sink: ((AnalysisFrame) -> Unit)?) {
    analysisSink = sink
    analysisStreamActiveMutable.value = sink != null
}
