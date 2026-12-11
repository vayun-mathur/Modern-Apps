@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.vayunmathur.translate.ui

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.camera.core.ImageProxy
import androidx.compose.runtime.MutableState
import androidx.compose.ui.geometry.Offset
import com.vayunmathur.library.log.Log
import com.vayunmathur.translate.platform.TranslateViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong

/** Per-frame dispatch and OCR analysis helpers shared by [CameraBinding]. */
@Suppress("TooGenericExceptionCaught", "LongParameterList")
internal fun processCameraFrame(
    proxy: ImageProxy,
    scope: CoroutineScope,
    viewModel: TranslateViewModel,
    inFlight: AtomicBoolean,
    lastMs: AtomicLong,
    pauseFrozen: AtomicBoolean,
    paused: Boolean,
    frameW: MutableState<Int>,
    frameH: MutableState<Int>,
    overlays: MutableState<List<OverlayBox>>,
    frozenFrame: MutableState<Bitmap?>,
) {
    if (paused) {
        captureFrozenFrame(proxy, scope, inFlight, pauseFrozen, frozenFrame)
        return
    }
    pauseFrozen.store(false)
    val now = System.currentTimeMillis()
    if (inFlight.load() || now - lastMs.load() < ANALYSIS_INTERVAL_MS) {
        proxy.close()
        return
    }
    inFlight.store(true)
    val rotation = proxy.imageInfo.rotationDegrees
    val crop = Rect(proxy.cropRect)
    val plane = proxy.planes.firstOrNull()
    val buffer =
        plane?.buffer?.takeIf {
            bufferPathEligible(it.isDirect, plane.pixelStride, rotation)
        }
    if (buffer != null) {
        analyzeBufferFrame(
            proxy = proxy,
            buffer = buffer,
            rowStride = plane.rowStride,
            pixelStride = plane.pixelStride,
            crop = crop,
            rotation = rotation,
            scope = scope,
            viewModel = viewModel,
            inFlight = inFlight,
            lastMs = lastMs,
            frameW = frameW,
            frameH = frameH,
            overlays = overlays,
        )
        return
    }
    analyzeBitmapFrame(
        proxy = proxy,
        crop = crop,
        rotation = rotation,
        scope = scope,
        viewModel = viewModel,
        inFlight = inFlight,
        lastMs = lastMs,
        frameW = frameW,
        frameH = frameH,
        overlays = overlays,
        frozenFrame = frozenFrame,
    )
}

@Suppress("TooGenericExceptionCaught")
private fun captureFrozenFrame(
    proxy: ImageProxy,
    scope: CoroutineScope,
    inFlight: AtomicBoolean,
    pauseFrozen: AtomicBoolean,
    frozenFrame: MutableState<Bitmap?>,
) {
    if (pauseFrozen.load() || inFlight.load()) {
        proxy.close()
        return
    }
    pauseFrozen.store(true)
    inFlight.store(true)
    val frozenBmp =
        try {
            proxy.toBitmap()
        } catch (e: Exception) {
            Log.error(TAG, "toBitmap failed", e)
            null
        }
    val frozenRotation = proxy.imageInfo.rotationDegrees
    val frozenCrop = Rect(proxy.cropRect)
    proxy.close()
    if (frozenBmp == null) {
        inFlight.store(false)
        return
    }
    if (!scope.isActive) {
        frozenBmp.recycle()
        inFlight.store(false)
        return
    }
    scope.launch {
        try {
            frozenFrame.value =
                withContext(Dispatchers.Default) {
                    cropAndRotate(frozenBmp, frozenCrop, frozenRotation)
                        .also { if (it !== frozenBmp) frozenBmp.recycle() }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, "Frozen frame capture failed", e)
        } finally {
            inFlight.store(false)
        }
    }
}

@Suppress("TooGenericExceptionCaught", "LongParameterList")
private fun analyzeBufferFrame(
    proxy: ImageProxy,
    buffer: ByteBuffer,
    rowStride: Int,
    pixelStride: Int,
    crop: Rect,
    rotation: Int,
    scope: CoroutineScope,
    viewModel: TranslateViewModel,
    inFlight: AtomicBoolean,
    lastMs: AtomicLong,
    frameW: MutableState<Int>,
    frameH: MutableState<Int>,
    overlays: MutableState<List<OverlayBox>>,
) {
    val frameWidth = proxy.width
    val frameHeight = proxy.height
    if (!scope.isActive) {
        proxy.close()
        inFlight.store(false)
        return
    }
    scope.launch {
        try {
            val result =
                viewModel.ocr.recognizeDetailedBuffer(
                    buffer,
                    frameWidth,
                    frameHeight,
                    rowStride,
                    pixelStride,
                    crop.left,
                    crop.top,
                    crop.right,
                    crop.bottom,
                    rotation,
                )
            if (result == null) {
                Log.error(TAG, "Buffer OCR failed; frame dropped")
            } else {
                val size = uprightFrameSize(frameWidth, frameHeight, crop, rotation)
                frameW.value = size.width
                frameH.value = size.height
                overlays.value =
                    result.boxes.map { box ->
                        OverlayBox(box.corners.map { Offset(it.x, it.y) }, box.text)
                    }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, "Frame analysis failed", e)
        } finally {
            proxy.close()
            lastMs.store(System.currentTimeMillis())
            inFlight.store(false)
        }
    }
}

@Suppress("TooGenericExceptionCaught", "LongParameterList")
private fun analyzeBitmapFrame(
    proxy: ImageProxy,
    crop: Rect,
    rotation: Int,
    scope: CoroutineScope,
    viewModel: TranslateViewModel,
    inFlight: AtomicBoolean,
    lastMs: AtomicLong,
    frameW: MutableState<Int>,
    frameH: MutableState<Int>,
    overlays: MutableState<List<OverlayBox>>,
    frozenFrame: MutableState<Bitmap?>,
) {
    val bmp =
        try {
            proxy.toBitmap()
        } catch (e: Exception) {
            Log.error(TAG, "toBitmap failed", e)
            null
        }
    proxy.close()
    if (bmp == null) {
        inFlight.store(false)
        lastMs.store(System.currentTimeMillis())
        return
    }
    if (!scope.isActive) {
        bmp.recycle()
        inFlight.store(false)
        return
    }
    scope.launch {
        try {
            val upright =
                withContext(Dispatchers.Default) {
                    cropAndRotate(bmp, crop, rotation).also { if (it !== bmp) bmp.recycle() }
                }
            val result = viewModel.ocr.recognizeDetailed(upright)
            frameW.value = upright.width
            frameH.value = upright.height
            overlays.value =
                result.boxes.map { box ->
                    OverlayBox(box.corners.map { Offset(it.x, it.y) }, box.text)
                }
            frozenFrame.value = upright
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error(TAG, "Frame analysis failed", e)
        } finally {
            lastMs.store(System.currentTimeMillis())
            inFlight.store(false)
        }
    }
}
