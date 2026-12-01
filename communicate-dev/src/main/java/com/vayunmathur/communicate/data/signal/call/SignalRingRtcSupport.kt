package com.vayunmathur.communicate.data.signal.call

import org.signal.ringrtc.CallManager
import org.signal.ringrtc.CameraControl
import org.webrtc.CapturerObserver
import com.vayunmathur.library.log.Log as AndroidLog
import org.signal.ringrtc.Log as RingRtcLog

/** Routes RingRTC's internal logging into logcat. */
class SignalRingRtcLogger : RingRtcLog.Logger {
    override fun v(tag: String?, message: String?, t: Throwable?) {
        AndroidLog.debug(tag ?: TAG, message ?: "", t)
    }

    override fun d(tag: String?, message: String?, t: Throwable?) {
        AndroidLog.debug(tag ?: TAG, message ?: "", t)
    }

    override fun i(tag: String?, message: String?, t: Throwable?) {
        AndroidLog.status(tag ?: TAG, message ?: "", t)
    }

    override fun w(tag: String?, message: String?, t: Throwable?) {
        AndroidLog.status(tag ?: TAG, message ?: "", t)
    }

    override fun e(tag: String?, message: String?, t: Throwable?) {
        AndroidLog.error(tag ?: TAG, message ?: "", t)
    }

    private companion object {
        const val TAG = "RingRTC"
    }
}

/**
 * Camera control for a device with no usable camera. Reports no capturer, which makes RingRTC negotiate
 * without video — only safe when the peer's offer also has no video m-line, so [SignalCamera] is preferred.
 */
object NoCameraControl : CameraControl {
    override fun hasCapturer(): Boolean = false

    override fun initCapturer(observer: CapturerObserver) = Unit

    override fun setEnabled(enable: Boolean) = Unit

    override fun flip() = Unit

    override fun setOrientation(orientation: Int?) = Unit
}
fun ringRtcFieldTrials(): Map<String, String> = emptyMap()

fun CallManager.CallMediaType.isVideo(): Boolean =
    this == CallManager.CallMediaType.VIDEO_CALL
