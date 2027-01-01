package com.vayunmathur.communicate.data.call

import android.app.Application
import com.vayunmathur.library.log.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Guarded JNI bridge to `libcommunicate_rtc.so` — the pure-Rust WebRTC audio engine
 * (`str0m` + `dimpl` DTLS 1.2 + SRTP + STUN + adaptive jitter buffer + G.711 PCMU/PCMA +
 * RFC 4733 DTMF).
 *
 * Strictly isolated to the `:webrtc` worker process on real Android ART (never loaded in the
 * main app process). Host JVM unit tests load the host cdylib from `build/rustHostLibs`.
 */
object CommunicateRtcNative {
    private const val TAG = "CommunicateRtcNative"

    const val CODEC_UNKNOWN = 0
    const val CODEC_OPUS = 1
    const val CODEC_PCMU = 2
    const val CODEC_PCMA = 3

    const val PULLED_TAG_OPUS = 1
    const val PULLED_TAG_PCM48 = 2
    const val PULLED_TAG_MISSING_OPUS = 3

    private val loaded = AtomicBoolean(false)

    /** True once `libcommunicate_rtc.so` has been loaded in this process. */
    val isLoaded: Boolean get() = loaded.get()

    /**
     * Load `libcommunicate_rtc.so` idempotently. On real Android ART this fails closed unless
     * invoked inside the dedicated `:webrtc` process.
     */
    fun ensureLoaded(): Boolean {
        if (WebRtcInit.isAndroidArtRuntime) {
            val processName = runCatching { Application.getProcessName() }.getOrNull()
            check(WebRtcInit.isWebRtcProcessName(processName)) {
                "CommunicateRtcNative may only run in the :webrtc process"
            }
        }
        if (loaded.get()) return true
        return synchronized(this) {
            if (loaded.get()) {
                true
            } else {
                try {
                    System.loadLibrary("communicate_rtc")
                    loaded.set(true)
                    true
                } catch (expected: UnsatisfiedLinkError) {
                    Log.error(TAG, "Failed to load libcommunicate_rtc.so", expected)
                    throw expected
                }
            }
        }
    }

    /** Create a new native WebRTC audio session and return its positive handle. */
    fun createSession(stunUrls: List<String>, loopbackOnly: Boolean = false): Long {
        ensureLoaded()
        val handle = nativeCreateSession(stunUrls.joinToString("\n"), loopbackOnly)
        check(handle > 0L) { "communicate_rtc: failed to create native session" }
        return handle
    }

    /** Gather ICE candidates (`GATHER_ONCE`) and return a complete SDP offer. */
    fun createOffer(handle: Long): String {
        ensureLoaded()
        return checkNotNull(nativeCreateOffer(handle)) { "communicate_rtc: createOffer failed" }
    }

    /** Apply a remote SDP answer to the session's pending offer. */
    fun setRemoteAnswer(handle: Long, sdp: String) {
        ensureLoaded()
        val rc = nativeSetRemoteAnswer(handle, sdp)
        check(rc == 0) { "communicate_rtc: setRemoteAnswer failed ($rc)" }
    }

    /** Apply a remote SDP offer, gather candidates, and return the complete SDP answer. */
    fun setRemoteOfferCreateAnswer(handle: Long, remoteSdp: String): String {
        ensureLoaded()
        return checkNotNull(nativeSetRemoteOfferCreateAnswer(handle, remoteSdp)) {
            "communicate_rtc: setRemoteOfferCreateAnswer failed"
        }
    }

    /** Add a remote trickle ICE candidate string. */
    fun addIceCandidate(handle: Long, candidate: String) {
        ensureLoaded()
        val rc = nativeAddIceCandidate(handle, candidate)
        check(rc == 0) { "communicate_rtc: addIceCandidate failed ($rc)" }
    }

    /** Push one outgoing 20 ms frame (Opus bytes when [isPcm48] is false, else 48 kHz LE PCM). */
    fun pushOutgoingAudio(handle: Long, data: ByteArray, isPcm48: Boolean): Boolean {
        if (!loaded.get()) return false
        return nativePushOutgoingAudio(handle, data, isPcm48) == 0
    }

    /**
     * Pull the next incoming 20 ms frame prefixed with a 1-byte tag
     * ([PULLED_TAG_OPUS], [PULLED_TAG_PCM48], or [PULLED_TAG_MISSING_OPUS]), or null while buffering.
     */
    fun pullIncomingAudio(handle: Long): ByteArray? {
        if (!loaded.get()) return null
        return nativePullIncomingAudio(handle)
    }

    /** Enqueue RFC 4733 DTMF digits (`0-9`, `*`, `#`, `A-D`). */
    fun sendDtmf(handle: Long, digits: String) {
        if (!loaded.get()) return
        nativeSendDtmf(handle, digits)
    }

    /** Mute or unmute outgoing RTP audio transmission. */
    fun setMuted(handle: Long, muted: Boolean) {
        if (!loaded.get()) return
        nativeSetMuted(handle, muted)
    }

    /** Return the negotiated primary audio codec constant (`CODEC_*`). */
    fun negotiatedCodec(handle: Long): Int {
        if (!loaded.get()) return CODEC_UNKNOWN
        return nativeNegotiatedCodec(handle)
    }

    /** True once ICE + DTLS 1.2 have completed and SRTP keys are active. */
    fun isConnected(handle: Long): Boolean {
        if (!loaded.get()) return false
        return nativeIsConnected(handle)
    }

    /** Close the native session and join its driver thread. */
    fun closeSession(handle: Long) {
        if (!loaded.get() || handle <= 0L) return
        nativeCloseSession(handle)
    }

    @JvmStatic private external fun nativeCreateSession(stunUrlsNewline: String, loopbackOnly: Boolean): Long
    @JvmStatic private external fun nativeCreateOffer(handle: Long): String?
    @JvmStatic private external fun nativeSetRemoteAnswer(handle: Long, sdp: String): Int
    @JvmStatic private external fun nativeSetRemoteOfferCreateAnswer(handle: Long, remoteSdp: String): String?
    @JvmStatic private external fun nativeAddIceCandidate(handle: Long, candidate: String): Int
    @JvmStatic private external fun nativePushOutgoingAudio(handle: Long, data: ByteArray, isPcm48: Boolean): Int
    @JvmStatic private external fun nativePullIncomingAudio(handle: Long): ByteArray?
    @JvmStatic private external fun nativeSendDtmf(handle: Long, digits: String): Int
    @JvmStatic private external fun nativeSetMuted(handle: Long, muted: Boolean): Int
    @JvmStatic private external fun nativeNegotiatedCodec(handle: Long): Int
    @JvmStatic private external fun nativeIsConnected(handle: Long): Boolean
    @JvmStatic private external fun nativeCloseSession(handle: Long): Int
}
