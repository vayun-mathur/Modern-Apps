package com.vayunmathur.communicate.ui.call

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.viewinterop.AndroidView
import com.vayunmathur.communicate.data.call.InAppCallVideoController
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

/** Dev-only fallback rendering via `org.webrtc.SurfaceViewRenderer` for non-cross-process controllers. */
@Composable
internal fun LegacyCallVideoFallback(
    controller: InAppCallVideoController,
    showRemote: Boolean,
    showLocal: Boolean,
) {
    val eglContext = remember(controller) { controller.eglContext() } ?: return
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        if (showRemote) {
            AndroidView(
                factory = { context ->
                    SurfaceViewRenderer(context).apply {
                        init(eglContext, null)
                        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                        setEnableHardwareScaler(true)
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { renderer ->
                    controller.attachRemoteRenderer(null)
                    renderer.release()
                },
                update = { renderer -> controller.attachRemoteRenderer(renderer) },
            )
        }
        if (showLocal) {
            SelfView(
                eglContext = eglContext,
                bounds = DpSize(maxWidth, maxHeight),
                onRenderer = { renderer -> controller.attachLocalRenderer(renderer) },
                onRelease = { controller.attachLocalRenderer(null) },
            )
        }
    }
}
