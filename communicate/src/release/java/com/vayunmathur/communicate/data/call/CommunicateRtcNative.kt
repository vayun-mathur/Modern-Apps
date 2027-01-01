package com.vayunmathur.communicate.data.call

import android.app.Application
import com.vayunmathur.library.log.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Guarded JNI bridge to `libcommunicate_rtc.so` — the pure-Rust WebRTC audio + video engine
 * (`str0m` + `dimpl` DTLS 1.2 + SRTP + STUN + adaptive audio jitter buffer + G.711 PCMU/PCMA +
 * RFC 4733 DTMF + H.264 Constrained Baseline / VP8 video tracks + RTCP PLI/FIR/NACK + TWCC/BWE +
 * RTP CVO rotation).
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

    const val VIDEO_CODEC_UNKNOWN = 0
    const val VIDEO_CODEC_H264 = 1
    const val VIDEO_CODEC_VP8 = 2

    const val PULLED_TAG_OPUS = 1
    const val PULLED_TAG_PCM48 = 2
    const val PULLED_TAG_MISSING_OPUS = 3

    const val VIDEO_HEADER_LEN = 12
    const val VIDEO_FLAG_KEYFRAME = 0x01

    /** One assembled incoming video frame pulled from `communicate_rtc`. */
    data class PulledVideoFrame(
        val codec: Int,
        val isKeyframe: Boolean,
        val rotationDeg: Int,
        val timestamp90kHz: Long,
        val data: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is PulledVideoFrame) return false
            return codec == other.codec &&
                isKeyframe == other.isKeyframe &&
                rotationDeg == other.rotationDeg &&
                timestamp90kHz == other.timestamp90kHz &&
                data.contentEquals(other.data)
        }

        override fun hashCode(): Int {
            var result = codec
            result = 31 * result + isKeyframe.hashCode()
            result = 31 * result + rotationDeg
            result = 31 * result + timestamp90kHz.hashCode()
            result = 31 * result + data.contentHashCode()
            return result
        }
    }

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

    /** Create a new native WebRTC audio-only session and return its positive handle. */
    fun createSession(stunUrls: List<String>, loopbackOnly: Boolean = false): Long =
        createSession(stunUrls, loopbackOnly, enableVideo = false)

    /** Create a new native WebRTC audio (+ optional video) session and return its positive handle. */
    fun createSession(
        stunUrls: List<String>,
        loopbackOnly: Boolean = false,
        enableVideo: Boolean,
    ): Long {
        ensureLoaded()
        val urls = stunUrls.joinToString("\n")
        val handle = if (enableVideo) {
            nativeCreateSessionWithConfig(urls, loopbackOnly, true)
        } else {
            nativeCreateSession(urls, loopbackOnly)
        }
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

    /** Add a remote trickle ICE candidate string (`candidate:...` or `a=candidate:...`). */
    fun addIceCandidate(handle: Long, candidate: String) {
        ensureLoaded()
        val rc = nativeAddIceCandidate(handle, candidate)
        check(rc == 0) { "communicate_rtc: addIceCandidate failed ($rc)" }
    }

    /** Drain newly gathered local ICE candidate strings (`candidate:...`) for trickle ICE signaling. */
    fun pollLocalIceCandidates(handle: Long): List<String> {
        if (!loaded.get() || handle <= 0L) return emptyList()
        val joined = nativePollLocalIceCandidates(handle) ?: return emptyList()
        return joined.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
    }

    /** Push one outgoing 20 ms audio frame (Opus bytes when [isPcm48] is false, else 48 kHz LE PCM). */
    fun pushOutgoingAudio(handle: Long, data: ByteArray, isPcm48: Boolean): Boolean {
        if (!loaded.get()) return false
        return nativePushOutgoingAudio(handle, data, isPcm48) == 0
    }

    /**
     * Pull the next incoming 20 ms audio frame prefixed with a 1-byte tag
     * ([PULLED_TAG_OPUS], [PULLED_TAG_PCM48], or [PULLED_TAG_MISSING_OPUS]), or null while buffering.
     */
    fun pullIncomingAudio(handle: Long): ByteArray? {
        if (!loaded.get()) return null
        return nativePullIncomingAudio(handle)
    }

    /** Push one outgoing encoded video frame (Annex-B H.264 or VP8) with 90 kHz RTP timestamp and CVO rotation. */
    fun pushOutgoingVideo(
        handle: Long,
        data: ByteArray,
        timestamp90kHz: Long,
        isKeyframe: Boolean,
        rotationDeg: Int = 0,
    ): Boolean {
        if (!loaded.get() || handle <= 0L || data.isEmpty()) return false
        return nativePushOutgoingVideo(handle, data, timestamp90kHz, isKeyframe, rotationDeg) == 0
    }

    /** Pull the next assembled incoming video frame (Annex-B H.264 or VP8), or null when empty. */
    fun pullIncomingVideo(handle: Long): PulledVideoFrame? {
        if (!loaded.get() || handle <= 0L) return null
        val raw = nativePullIncomingVideo(handle) ?: return null
        return parsePackedVideoFrame(raw)
    }

    /** Atomically consume any pending remote keyframe request (RTCP PLI/FIR). */
    fun pollKeyframeRequest(handle: Long): Boolean {
        if (!loaded.get() || handle <= 0L) return false
        return nativePollKeyframeRequest(handle)
    }

    /** Latest TWCC/REMB egress bitrate estimate in bits/second, or `-1L` if unavailable. */
    fun egressBitrateBps(handle: Long): Long {
        if (!loaded.get() || handle <= 0L) return -1L
        return nativeEgressBitrateBps(handle)
    }

    /** Send an RTCP PLI (or FIR fallback) requesting a keyframe from the remote video sender. */
    fun requestRemoteKeyframe(handle: Long): Boolean {
        if (!loaded.get() || handle <= 0L) return false
        return nativeRequestRemoteKeyframe(handle) == 0
    }

    /** Enable or pause outgoing RTP video transmission. */
    fun setVideoEnabled(handle: Long, enabled: Boolean) {
        if (!loaded.get() || handle <= 0L) return
        nativeSetVideoEnabled(handle, enabled)
    }

    /** Return the negotiated primary video codec constant (`VIDEO_CODEC_*`). */
    fun negotiatedVideoCodec(handle: Long): Int {
        if (!loaded.get() || handle <= 0L) return VIDEO_CODEC_UNKNOWN
        return nativeNegotiatedVideoCodec(handle)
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

    /** Parse the 12-byte big-endian JNI video frame packet produced by `communicate_rtc`. */
    fun parsePackedVideoFrame(raw: ByteArray): PulledVideoFrame? {
        if (raw.size < VIDEO_HEADER_LEN) return null
        val codec = raw[0].toInt() and BYTE_MASK
        if (codec != VIDEO_CODEC_H264 && codec != VIDEO_CODEC_VP8) return null
        val flags = raw[1].toInt() and BYTE_MASK
        val bb = ByteBuffer.wrap(raw, 2, VIDEO_HEADER_LEN - 2).order(ByteOrder.BIG_ENDIAN)
        val rotationDeg = bb.short.toInt() and SHORT_MASK
        val timestamp90kHz = bb.long
        val payload = raw.copyOfRange(VIDEO_HEADER_LEN, raw.size)
        return PulledVideoFrame(
            codec = codec,
            isKeyframe = (flags and VIDEO_FLAG_KEYFRAME) != 0,
            rotationDeg = rotationDeg,
            timestamp90kHz = timestamp90kHz,
            data = payload,
        )
    }

    private const val BYTE_MASK = 0xFF
    private const val SHORT_MASK = 0xFFFF

    @JvmStatic private external fun nativeCreateSession(stunUrlsNewline: String, loopbackOnly: Boolean): Long
    @JvmStatic private external fun nativeCreateSessionWithConfig(
        stunUrlsNewline: String,
        loopbackOnly: Boolean,
        enableVideo: Boolean,
    ): Long
    @JvmStatic private external fun nativeCreateOffer(handle: Long): String?
    @JvmStatic private external fun nativeSetRemoteAnswer(handle: Long, sdp: String): Int
    @JvmStatic private external fun nativeSetRemoteOfferCreateAnswer(handle: Long, remoteSdp: String): String?
    @JvmStatic private external fun nativeAddIceCandidate(handle: Long, candidate: String): Int
    @JvmStatic private external fun nativePollLocalIceCandidates(handle: Long): String?
    @JvmStatic private external fun nativePushOutgoingAudio(handle: Long, data: ByteArray, isPcm48: Boolean): Int
    @JvmStatic private external fun nativePullIncomingAudio(handle: Long): ByteArray?
    @JvmStatic private external fun nativePushOutgoingVideo(
        handle: Long,
        data: ByteArray,
        timestamp90kHz: Long,
        isKeyframe: Boolean,
        rotationDeg: Int,
    ): Int
    @JvmStatic private external fun nativePullIncomingVideo(handle: Long): ByteArray?
    @JvmStatic private external fun nativePollKeyframeRequest(handle: Long): Boolean
    @JvmStatic private external fun nativeEgressBitrateBps(handle: Long): Long
    @JvmStatic private external fun nativeRequestRemoteKeyframe(handle: Long): Int
    @JvmStatic private external fun nativeSetVideoEnabled(handle: Long, enabled: Boolean): Int
    @JvmStatic private external fun nativeNegotiatedVideoCodec(handle: Long): Int
    @JvmStatic private external fun nativeSendDtmf(handle: Long, digits: String): Int
    @JvmStatic private external fun nativeSetMuted(handle: Long, muted: Boolean): Int
    @JvmStatic private external fun nativeNegotiatedCodec(handle: Long): Int
    @JvmStatic private external fun nativeIsConnected(handle: Long): Boolean
    @JvmStatic private external fun nativeCloseSession(handle: Long): Int
}
