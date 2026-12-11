@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.vayunmathur.translate.ui

import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.util.Rational
import android.view.Surface
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.LifecycleOwner
import com.vayunmathur.library.log.Log
import com.vayunmathur.translate.platform.TranslateViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import java.util.concurrent.ExecutorService
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong

// Broad catches are deliberate: CameraX and the OCR pipeline throw undocumented
// RuntimeExceptions (not just CameraException/IOException), which read as
// "frame dropped" or "camera unavailable" rather than a crash.

/** CameraX binding: preview + analysis tied to one field of view, with OCR fill. */
@Suppress("TooGenericExceptionCaught")
@Composable
internal fun CameraBinding(
    context: android.content.Context,
    lifecycleOwner: LifecycleOwner,
    scope: CoroutineScope,
    viewModel: TranslateViewModel,
    previewView: PreviewView,
    analysis: ImageAnalysis,
    analysisExecutor: ExecutorService,
    inFlight: AtomicBoolean,
    lastMs: AtomicLong,
    pausedValue: () -> Boolean,
    viewSize: IntSize,
    boundRotation: Int,
    onRotationChange: (Int) -> Unit,
    frameW: MutableState<Int>,
    frameH: MutableState<Int>,
    overlays: MutableState<List<OverlayBox>>,
    frozenFrame: MutableState<Bitmap?>,
    camera: MutableState<Camera?>,
    provider: MutableState<ProcessCameraProvider?>,
) {
    fun displayRotation(): Int {
        val display = previewView.display ?: runCatching { context.display }.getOrNull()
        return display?.rotation ?: Surface.ROTATION_0
    }

    // The activity handles `orientation` itself (see AndroidManifest configChanges), so
    // nothing recreates on rotation. Rebind so ViewPort and analyser stay aligned.
    DisposableEffect(analysis) {
        val displayManager = context.getSystemService(DisplayManager::class.java)
        val listener =
            object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) = Unit

                override fun onDisplayRemoved(displayId: Int) = Unit

                override fun onDisplayChanged(displayId: Int) {
                    if (previewView.display?.displayId == displayId) {
                        onRotationChange(displayRotation())
                    }
                }
            }
        displayManager?.registerDisplayListener(listener, null)
        onDispose { displayManager?.unregisterDisplayListener(listener) }
    }

    // Release the camera when the screen goes away.
    DisposableEffect(Unit) {
        onDispose {
            camera.value?.cameraControl?.enableTorch(false)
            analysis.clearAnalyzer()
            provider.value?.unbindAll()
            analysisExecutor.shutdown()
            frozenFrame.value = null
        }
    }

    val pauseFrozen = remember { AtomicBoolean(false) }

    LaunchedEffect(viewSize, boundRotation) {
        if (viewSize.width <= 0 || viewSize.height <= 0) return@LaunchedEffect
        // No camera provider (e.g. XR headsets expose no CameraX frames):
        // degrade to the existing unavailable state, never crash.
        val cameraProvider =
            try {
                ProcessCameraProvider.awaitInstance(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error(TAG, "Camera bind failed", e)
                return@LaunchedEffect
            }
        provider.value = cameraProvider
        val preview =
            Preview
                .Builder()
                .setResolutionSelector(
                    ResolutionSelector
                        .Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .build(),
                ).build()
                .also { it.surfaceProvider = previewView.surfaceProvider }

        analysis.setAnalyzer(analysisExecutor) { proxy ->
            processCameraFrame(
                proxy = proxy,
                scope = scope,
                viewModel = viewModel,
                inFlight = inFlight,
                lastMs = lastMs,
                pauseFrozen = pauseFrozen,
                paused = pausedValue(),
                frameW = frameW,
                frameH = frameH,
                overlays = overlays,
                frozenFrame = frozenFrame,
            )
        }

        try {
            cameraProvider.unbindAll()
            val viewPort =
                ViewPort
                    .Builder(Rational(viewSize.width, viewSize.height), boundRotation)
                    .setScaleType(ViewPort.FILL_CENTER)
                    .build()
            camera.value =
                cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    UseCaseGroup
                        .Builder()
                        .setViewPort(viewPort)
                        .addUseCase(preview)
                        .addUseCase(analysis)
                        .build(),
                )
            analysis.targetRotation = boundRotation
        } catch (e: Exception) {
            Log.error(TAG, "Camera bind failed", e)
        }
    }
}
