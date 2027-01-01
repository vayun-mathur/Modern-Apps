package com.vayunmathur.communicate.data.signal.call

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.view.Surface
import com.vayunmathur.communicate.data.call.RtcMediaSession
import com.vayunmathur.library.log.Log

/**
 * Pure Android Camera2 & `MediaProjection` screen-share facade for Signal 1:1 calls.
 *
 * Delegates directly to [RtcMediaSession]'s `Camera2VideoSource` and `ScreenShareVideoSource`
 * (zero RingRTC, zero libwebrtc, zero `EglBase`).
 */
class SignalCamera(
    private val appContext: Context,
) {
    @Volatile
    private var session: RtcMediaSession? = null

    @Volatile
    var isVideoEnabled: Boolean = false
        private set

    @Volatile
    var isScreenSharing: Boolean = false
        private set

    /** True whenever the device exposes at least one Camera2 device. */
    fun hasCapturer(): Boolean = runCatching {
        val cm = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return false
        cm.cameraIdList.isNotEmpty()
    }.getOrDefault(false)

    /** Bind this camera facade to the active [RtcMediaSession] (or clear with null). */
    fun bindSession(mediaSession: RtcMediaSession?) {
        session = mediaSession
    }

    /** Enable or disable outgoing camera video. Ignored while screen sharing is active. */
    fun setEnabled(enable: Boolean) {
        isVideoEnabled = enable
        if (isScreenSharing) return
        session?.setVideoEnabled(enable)
    }

    /**
     * Swap the outgoing video source between Camera2 and Android `MediaProjection` screen share.
     * Renders directly into `VideoMediaEncoder.inputSurface` with zero `ScreenCapturerAndroid`.
     */
    fun setScreenShare(
        enabled: Boolean,
        permission: Intent?,
        onStoppedBySystem: () -> Unit = {},
    ): Boolean {
        val active = session ?: return !enabled
        if (enabled && permission == null) return false
        val ok = active.setScreenShareEnabled(enabled, permission) {
            isScreenSharing = false
            onStoppedBySystem()
        }
        isScreenSharing = enabled && ok
        if (isScreenSharing) {
            Log.status(TAG, "Signal 1:1 screen share started via MediaProjection")
        }
        return ok
    }

    /** Switch between front and rear Camera2 sensors. */
    fun flip() {
        session?.switchCamera()
    }

    /** Attach or detach the local preview [Surface]. */
    fun attachLocalSurface(surface: Surface?) {
        session?.attachLocalSurface(surface)
    }

    /** Attach or detach the remote video decoder [Surface]. */
    fun attachRemoteSurface(surface: Surface?) {
        session?.attachRemoteSurface(surface)
    }

    fun dispose() {
        if (isScreenSharing) {
            runCatching { session?.setScreenShareEnabled(false, null) }
        }
        isScreenSharing = false
        isVideoEnabled = false
        session = null
    }

    private companion object {
        const val TAG = "SignalCamera"
    }
}
