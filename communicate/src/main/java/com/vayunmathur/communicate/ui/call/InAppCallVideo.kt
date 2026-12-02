package com.vayunmathur.communicate.ui.call

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.viewinterop.AndroidView
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

/**
 * Renders the call's video. Renderers share the decoder's EGL context and are detached on release, since a
 * renderer handed frames after release crashes the decoder thread.
 */
@Composable
internal fun CallVideo(showRemote: Boolean, showLocal: Boolean) {
    val controller = InAppCallRegistry.videoController ?: return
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

internal const val SELF_VIEW_WIDTH = 108

internal const val SELF_VIEW_MIN = 72

internal const val SELF_VIEW_ASPECT = 4f / 3f

internal const val SELF_VIEW_MIN_SCALE = 0.7f

internal const val SELF_VIEW_MAX_SCALE = 2.5f

/** Initial gap above the control row, so the self-view does not start on top of the buttons. */
internal const val SELF_VIEW_BOTTOM_INSET = 220
