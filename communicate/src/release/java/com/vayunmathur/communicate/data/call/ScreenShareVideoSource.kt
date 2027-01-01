package com.vayunmathur.communicate.data.call

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.vayunmathur.library.log.Log

/**
 * Pure Android `MediaProjection` screen-share source rendering directly into
 * [VideoMediaEncoder.inputSurface] via [MediaProjection.createVirtualDisplay].
 *
 * Replaces `org.webrtc.ScreenCapturerAndroid` with zero EGL/GL copies and zero `org.webrtc.*`.
 * Safe no-op (returns `false`) when [permission] is null or running outside Android ART.
 */
class ScreenShareVideoSource(
    private val appContext: Context,
    private val onStoppedBySystem: () -> Unit = {},
) {
    private val lock = Any()
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null

    /** True while an active `VirtualDisplay` is rendering screen frames into the encoder surface. */
    val isActive: Boolean
        get() = synchronized(lock) { virtualDisplay != null && projection != null }

    /**
     * Start screen capture onto [encoderSurface] using the OS `MediaProjection` consent [permission].
     * Returns `true` if capture started, `false` cleanly if consent/surface/runtime is unavailable.
     */
    fun start(
        permission: Intent?,
        encoderSurface: Surface?,
        width: Int = VideoMediaEncoder.DEFAULT_WIDTH,
        height: Int = VideoMediaEncoder.DEFAULT_HEIGHT,
    ): Boolean = synchronized(lock) {
        if (permission == null || encoderSurface == null || !encoderSurface.isValid) {
            return false
        }
        if (!WebRtcInit.isAndroidArtRuntime) {
            return false
        }
        if (virtualDisplay != null && projection != null) {
            return true
        }
        val mpm = appContext.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            ?: return false
        return try {
            val mp = mpm.getMediaProjection(Activity.RESULT_OK, permission) ?: return false
            val thread = HandlerThread("rtc-screenshare").apply { start() }
            val cbHandler = Handler(thread.looper)
            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    Log.status(TAG, "MediaProjection stopped by system")
                    stop()
                    onStoppedBySystem()
                }
            }
            mp.registerCallback(callback, cbHandler)
            val metrics = appContext.resources.displayMetrics
            val dpi = metrics.densityDpi.coerceAtLeast(MIN_DPI)
            val display = mp.createVirtualDisplay(
                VIRTUAL_DISPLAY_NAME,
                width.coerceAtLeast(MIN_DIM),
                height.coerceAtLeast(MIN_DIM),
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                encoderSurface,
                null,
                cbHandler,
            )
            if (display == null) {
                runCatching { mp.stop() }
                thread.quitSafely()
                return false
            }
            handlerThread = thread
            handler = cbHandler
            projection = mp
            virtualDisplay = display
            Log.status(TAG, "Started MediaProjection screen share (${width}x$height @ ${dpi}dpi)")
            true
        } catch (expected: Throwable) {
            Log.status(TAG, "Failed to start MediaProjection screen share", expected)
            stopLocked()
            false
        }
    }

    /** Stop screen sharing and release the [VirtualDisplay] and [MediaProjection] (idempotent). */
    fun stop() = synchronized(lock) { stopLocked() }

    private fun stopLocked() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { projection?.stop() }
        projection = null
        handlerThread?.quitSafely()
        handlerThread = null
        handler = null
    }

    private companion object {
        const val TAG = "ScreenShareVideoSource"
        const val VIRTUAL_DISPLAY_NAME = "CommunicateScreenShare"
        const val MIN_DPI = 160
        const val MIN_DIM = 16
    }
}
