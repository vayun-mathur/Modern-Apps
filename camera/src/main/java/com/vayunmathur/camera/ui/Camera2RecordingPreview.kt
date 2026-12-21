package com.vayunmathur.camera.ui

import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.vayunmathur.camera.platform.CameraViewModel
import com.vayunmathur.camera.platform.camera2.PreviewSurfaceBridge
import com.vayunmathur.camera.platform.camera2.PreviewSurfaceEvent
import com.vayunmathur.camera.platform.registerRecordingPreviewSurface

/**
 * Viewfinder while a Camera2 recording owns the camera.
 *
 * The `TextureView` owns its `SurfaceTexture` and [PreviewSurfaceBridge] pins
 * both the buffer size and the centre-crop `PreviewTransform` before publishing
 * the view's `Surface` to the recording engine.
 */
@Composable
internal fun Camera2RecordingPreview(
    viewModel: CameraViewModel,
    modifier: Modifier = Modifier,
) {
    lateinit var bridge: PreviewSurfaceBridge
    bridge =
        remember(viewModel) {
            PreviewSurfaceBridge { event ->
                when (event) {
                    is PreviewSurfaceEvent.Available -> {
                        val recState = viewModel.camera2RecordingState
                        recState.previewStreamSize?.let { size ->
                            bridge.setPreviewStream(
                                size,
                                recState.previewSensorOrientationDegrees,
                                recState.previewLensFacing,
                            )
                        }
                        viewModel.registerRecordingPreviewSurface(event.surface)
                    }
                    is PreviewSurfaceEvent.SizeChanged ->
                        viewModel.registerRecordingPreviewSurface(event.surface)
                    is PreviewSurfaceEvent.Destroyed ->
                        viewModel.registerRecordingPreviewSurface(null)
                }
            }
        }
    DisposableEffect(bridge) {
        onDispose { viewModel.registerRecordingPreviewSurface(null) }
    }
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).also { view -> bridge.attachTo(view) }
        },
        modifier = modifier,
    )
}
