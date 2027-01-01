package com.vayunmathur.communicate.ui.call

import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.viewinterop.AndroidView
import com.vayunmathur.communicate.data.call.InAppCallRegistry

/**
 * Renders the call's video.
 *
 * Video renders inside the isolated `:webrtc` process onto plain [SurfaceView]s whose [Surface]s
 * are parcelled over Binder from the main process — keeping EGL and native video decoders out of
 * the main app process.
 */
@Composable
internal fun CallVideo(showRemote: Boolean, showLocal: Boolean) {
    val controller = InAppCallRegistry.videoController ?: return
    if (!controller.usesCrossProcessSurface()) return
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        if (showRemote) {
            AndroidView(
                factory = { context ->
                    SurfaceView(context).apply {
                        holder.addCallback(
                            surfaceAttachmentCallback { surface -> controller.attachRemoteSurface(surface) },
                        )
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { controller.attachRemoteSurface(null) },
            )
        }
        if (showLocal) {
            SelfViewSurface(
                bounds = DpSize(maxWidth, maxHeight),
                onSurface = { surface -> controller.attachLocalSurface(surface) },
            )
        }
    }
}

internal fun surfaceAttachmentCallback(onSurface: (Surface?) -> Unit): SurfaceHolder.Callback =
    object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            onSurface(holder.surface)
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            onSurface(null)
        }
    }

internal const val SELF_VIEW_WIDTH = 108

internal const val SELF_VIEW_MIN = 72

internal const val SELF_VIEW_ASPECT = 4f / 3f

internal const val SELF_VIEW_MIN_SCALE = 0.7f

internal const val SELF_VIEW_MAX_SCALE = 2.5f

/** Initial gap above the control row, so the self-view does not start on top of the buttons. */
internal const val SELF_VIEW_BOTTOM_INSET = 220
