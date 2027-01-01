package com.vayunmathur.communicate.ui.call

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.viewinterop.AndroidView
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

/** Dev-only legacy self-view backed by `org.webrtc.SurfaceViewRenderer` for direct controllers. */
@Composable
internal fun SelfView(
    eglContext: org.webrtc.EglBase.Context,
    bounds: DpSize,
    onRenderer: (SurfaceViewRenderer) -> Unit,
    onRelease: () -> Unit,
) {
    SelfViewFrame(bounds = bounds) {
        AndroidView(
            factory = { context ->
                SurfaceViewRenderer(context).apply {
                    init(eglContext, null)
                    setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                    setMirror(true)
                    setZOrderMediaOverlay(true)
                }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = { renderer ->
                onRelease()
                renderer.release()
            },
            update = onRenderer,
        )
    }
}
