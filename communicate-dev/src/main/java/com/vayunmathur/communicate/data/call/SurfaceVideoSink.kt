package com.vayunmathur.communicate.data.call

import android.view.Surface
import com.vayunmathur.library.log.Log
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Cross-process [VideoSink] backed by WebRTC's [EglRenderer] inside the `:webrtc` process.
 *
 * Renders frames directly onto an [android.view.Surface] parcelled over Binder from the main
 * process's `SurfaceView`, keeping EGL/GL and `org.webrtc` out of the main app process.
 */
class SurfaceVideoSink(
    name: String,
    eglContext: EglBase.Context,
    private val surface: Surface,
    mirror: Boolean = false,
) : VideoSink {
    private val renderer = EglRenderer(name)

    @Volatile
    private var released = false

    init {
        renderer.init(eglContext, EglBase.CONFIG_PLAIN, GlRectDrawer())
        renderer.setMirror(mirror)
        renderer.createEglSurface(surface)
    }

    override fun onFrame(frame: VideoFrame?) {
        if (released || frame == null) return
        renderer.onFrame(frame)
    }

    fun release() {
        if (released) return
        released = true
        val latch = CountDownLatch(1)
        runCatching {
            renderer.releaseEglSurface { latch.countDown() }
            latch.await(RELEASE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }.onFailure { Log.status(TAG, "releaseEglSurface failed", it) }
        runCatching { renderer.release() }.onFailure { Log.status(TAG, "renderer release failed", it) }
        runCatching { surface.release() }.onFailure { Log.status(TAG, "surface release failed", it) }
    }

    private companion object {
        const val TAG = "SurfaceVideoSink"
        const val RELEASE_TIMEOUT_MS = 1_000L
    }
}
