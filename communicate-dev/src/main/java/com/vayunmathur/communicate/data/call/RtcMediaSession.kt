package com.vayunmathur.communicate.data.call

import android.content.Context
import android.media.AudioManager
import android.view.Surface
import com.vayunmathur.library.log.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared pure-Rust WebRTC audio + video session controller combining [CommunicateRtcNative]
 * (`str0m` + `dimpl` DTLS 1.2 + SRTP), [AndroidVoiceAudioEngine] (`AudioRecord`/`AudioTrack` +
 * OS AEC/NS/AGC + `OpusMediaCodec` / pure-Rust G.711), [VideoMediaEncoder], [VideoMediaDecoder],
 * and [Camera2VideoSource].
 *
 * Designed for direct reuse across WhatsApp 1:1 audio/video calls (Phase B), Signal 1:1 calls
 * (Phase C), and Signal group / `MediaProjection` screen share (Phase D) with zero `org.webrtc.*`.
 */
class RtcMediaSession(
    private val appContext: Context,
    val enableVideo: Boolean = false,
    private val stunUrls: List<String> = DEFAULT_STUN_URLS,
    private val loopbackOnly: Boolean = false,
) {
    private val lock = Any()
    private val mediaRunning = AtomicBoolean(false)

    @Volatile
    private var sessionHandle: Long = 0L

    private var audioEngine: AndroidVoiceAudioEngine? = null
    private var cameraSource: Camera2VideoSource? = null
    private var videoEncoder: VideoMediaEncoder? = null
    private var videoDecoder: VideoMediaDecoder? = null
    private var videoTxThread: Thread? = null
    private var videoRxThread: Thread? = null

    private var localSurface: Surface? = null
    private var ownsLocalSurface = false
    private var remoteSurface: Surface? = null
    private var ownsRemoteSurface = false

    @Volatile
    private var muted = false

    @Volatile
    private var videoEnabled = enableVideo

    @Volatile
    private var speakerEnabled = false

    /** Create the underlying pure-Rust `communicate_rtc` session (idempotent). */
    fun initialize() {
        synchronized(lock) {
            if (sessionHandle > 0L) return
            val handle = CommunicateRtcNative.createSession(
                stunUrls = stunUrls,
                loopbackOnly = loopbackOnly,
                enableVideo = enableVideo,
            )
            sessionHandle = handle
            CommunicateRtcNative.setMuted(handle, muted)
            CommunicateRtcNative.setVideoEnabled(handle, videoEnabled)
        }
    }

    /** Gather ICE candidates (`GATHER_ONCE`) and return a complete SDP offer. */
    fun createOffer(): String {
        val handle = requireSession()
        return CommunicateRtcNative.createOffer(handle)
    }

    /** Apply the remote SDP answer and start full-duplex audio (+ video if enabled). */
    fun setRemoteAnswer(sdp: String) {
        val handle = requireSession()
        CommunicateRtcNative.setRemoteAnswer(handle, sdp)
        startMediaPipelines(handle)
    }

    /** Apply a remote SDP offer, gather ICE, return answer SDP, and start media pipelines. */
    fun createAnswer(remoteOfferSdp: String): String {
        val handle = requireSession()
        val answer = CommunicateRtcNative.setRemoteOfferCreateAnswer(handle, remoteOfferSdp)
        startMediaPipelines(handle)
        return answer
    }

    /** Add a remote trickle ICE candidate (`candidate:...` or `a=candidate:...`). */
    fun addRemoteCandidate(candidate: String) {
        val handle = sessionHandle
        if (handle > 0L && candidate.isNotBlank()) {
            runCatching { CommunicateRtcNative.addIceCandidate(handle, candidate) }
        }
    }

    /** Drain newly gathered local ICE candidates for trickle ICE signaling. */
    fun pollLocalIceCandidates(): List<String> {
        val handle = sessionHandle
        return if (handle > 0L) CommunicateRtcNative.pollLocalIceCandidates(handle) else emptyList()
    }

    fun setMuted(muted: Boolean) {
        this.muted = muted
        val handle = sessionHandle
        if (handle > 0L) {
            CommunicateRtcNative.setMuted(handle, muted)
        }
        audioEngine?.setMuted(muted)
    }

    fun setSpeaker(on: Boolean) {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        @Suppress("DEPRECATION")
        am.isSpeakerphoneOn = on
        speakerEnabled = on
    }

    fun sendDtmf(digits: String) {
        val handle = sessionHandle
        if (handle > 0L) {
            CommunicateRtcNative.sendDtmf(handle, digits)
        }
    }

    fun setVideoEnabled(enabled: Boolean) {
        videoEnabled = enabled
        val handle = sessionHandle
        if (handle > 0L) {
            CommunicateRtcNative.setVideoEnabled(handle, enabled)
        }
        cameraSource?.setVideoEnabled(enabled)
        if (enabled) {
            videoEncoder?.requestSyncFrame()
        }
    }

    fun switchCamera() {
        cameraSource?.switchCamera()
    }

    /**
     * Attach or clear the local self-view preview [Surface]. When [releaseOnDetach] is true
     * (default for Surfaces unparcelled over Binder in `:webrtc`), any replaced Surface is released.
     */
    fun attachLocalSurface(surface: Surface?, releaseOnDetach: Boolean = true) = synchronized(lock) {
        val previous = localSurface
        val shouldReleasePrev = ownsLocalSurface && previous != null && previous !== surface
        localSurface = surface
        ownsLocalSurface = surface != null && releaseOnDetach
        cameraSource?.attachPreviewSurface(surface)
        if (shouldReleasePrev) {
            runCatching { previous?.release() }
        }
    }

    /**
     * Attach or clear the remote decoder output [Surface]. When [releaseOnDetach] is true
     * (default for Surfaces unparcelled over Binder in `:webrtc`), any replaced Surface is released.
     */
    fun attachRemoteSurface(surface: Surface?, releaseOnDetach: Boolean = true) = synchronized(lock) {
        val previous = remoteSurface
        val shouldReleasePrev = ownsRemoteSurface && previous != null && previous !== surface
        remoteSurface = surface
        ownsRemoteSurface = surface != null && releaseOnDetach
        videoDecoder?.attachSurface(surface)
        if (shouldReleasePrev) {
            runCatching { previous?.release() }
        }
    }

    /** Expose the active hardware encoder's input [Surface] for `MediaProjection` screen share. */
    fun encoderInputSurface(): Surface? = videoEncoder?.inputSurface

    /** Negotiated primary audio codec (`CommunicateRtcNative.CODEC_*`). */
    fun negotiatedCodec(): Int =
        if (sessionHandle > 0L) CommunicateRtcNative.negotiatedCodec(sessionHandle) else 0

    /** Negotiated primary video codec (`CommunicateRtcNative.VIDEO_CODEC_*`). */
    fun negotiatedVideoCodec(): Int =
        if (sessionHandle > 0L) CommunicateRtcNative.negotiatedVideoCodec(sessionHandle) else 0

    /** Latest TWCC/REMB egress bitrate estimate in bps, or `-1L` if unavailable. */
    fun egressBitrateBps(): Long =
        if (sessionHandle > 0L) CommunicateRtcNative.egressBitrateBps(sessionHandle) else -1L

    /** Request a fresh keyframe (RTCP PLI/FIR) from the remote video sender. */
    fun requestRemoteKeyframe(): Boolean =
        sessionHandle > 0L && CommunicateRtcNative.requestRemoteKeyframe(sessionHandle)

    /** True once ICE + DTLS 1.2 have connected and SRTP keys are active. */
    fun isConnected(): Boolean =
        sessionHandle > 0L && CommunicateRtcNative.isConnected(sessionHandle)

    /** Shut down audio, video, camera, owned surfaces, and the native Rust session (idempotent). */
    fun close() {
        mediaRunning.set(false)
        if (speakerEnabled) {
            runCatching { setSpeaker(false) }
        }
        val txThread: Thread?
        val rxThread: Thread?
        val handle: Long
        synchronized(lock) {
            txThread = videoTxThread
            rxThread = videoRxThread
            videoTxThread = null
            videoRxThread = null

            runCatching { cameraSource?.close() }
            cameraSource = null
            runCatching { videoEncoder?.close() }
            videoEncoder = null
            runCatching { videoDecoder?.close() }
            videoDecoder = null
            runCatching { audioEngine?.stop() }
            audioEngine = null

            if (ownsLocalSurface) {
                runCatching { localSurface?.release() }
            }
            if (ownsRemoteSurface) {
                runCatching { remoteSurface?.release() }
            }
            localSurface = null
            remoteSurface = null
            ownsLocalSurface = false
            ownsRemoteSurface = false

            handle = sessionHandle
            sessionHandle = 0L
        }
        runCatching { txThread?.join(THREAD_JOIN_MS) }
        runCatching { rxThread?.join(THREAD_JOIN_MS) }
        if (handle > 0L) {
            runCatching { CommunicateRtcNative.closeSession(handle) }
        }
    }

    private fun startMediaPipelines(handle: Long) {
        synchronized(lock) {
            if (!mediaRunning.compareAndSet(false, true)) return
            audioEngine = AndroidVoiceAudioEngine(appContext, handle).also {
                it.setMuted(muted)
                it.start()
            }
            if (enableVideo && WebRtcInit.isAndroidArtRuntime) {
                startVideoPipelineLocked(handle)
            }
        }
    }

    private fun startVideoPipelineLocked(handle: Long) {
        val negotiatedVideo = CommunicateRtcNative.negotiatedVideoCodec(handle)
            .takeIf { it != CommunicateRtcNative.VIDEO_CODEC_UNKNOWN }
            ?: CommunicateRtcNative.VIDEO_CODEC_H264

        val encoder = VideoMediaEncoder(videoCodec = negotiatedVideo)
        val encoderReady = encoder.start()
        if (encoderReady) {
            videoEncoder = encoder
        } else {
            Log.error(TAG, "VideoMediaEncoder failed to start; continuing audio + receive-only video")
        }

        val cam = Camera2VideoSource(appContext).apply {
            setVideoEnabled(videoEnabled)
            attachPreviewSurface(localSurface)
            if (encoderReady) {
                attachEncoderSurface(encoder.inputSurface)
            }
            start()
        }
        cameraSource = cam

        val decoder = VideoMediaDecoder(
            onKeyframeNeeded = { CommunicateRtcNative.requestRemoteKeyframe(handle) },
        ).apply {
            attachSurface(remoteSurface)
        }
        videoDecoder = decoder

        if (encoderReady) {
            videoTxThread = Thread({ runVideoTxLoop(handle, encoder, cam) }, "rtc-video-tx").apply { start() }
        }
        videoRxThread = Thread({ runVideoRxLoop(handle, decoder) }, "rtc-video-rx").apply { start() }
    }

    private fun runVideoTxLoop(handle: Long, encoder: VideoMediaEncoder, camera: Camera2VideoSource) {
        while (mediaRunning.get()) {
            if (CommunicateRtcNative.pollKeyframeRequest(handle)) {
                encoder.requestSyncFrame()
            }
            val estBps = CommunicateRtcNative.egressBitrateBps(handle)
            if (estBps > 0L) {
                encoder.updateBitrateIfDue(estBps)
            }
            val frame = encoder.drainEncodedFrame() ?: continue
            if (videoEnabled && CommunicateRtcNative.isConnected(handle)) {
                CommunicateRtcNative.pushOutgoingVideo(
                    handle = handle,
                    data = frame.data,
                    timestamp90kHz = frame.timestamp90kHz,
                    isKeyframe = frame.isKeyframe,
                    rotationDeg = camera.rotationDegrees,
                )
            }
        }
    }

    private fun runVideoRxLoop(handle: Long, decoder: VideoMediaDecoder) {
        while (mediaRunning.get()) {
            val frame = CommunicateRtcNative.pullIncomingVideo(handle)
            if (frame == null) {
                runCatching { Thread.sleep(VIDEO_RX_IDLE_SLEEP_MS) }
                continue
            }
            decoder.decodeFrame(frame)
        }
    }

    private fun requireSession(): Long {
        val handle = sessionHandle
        check(handle > 0L) { "initialize() not called" }
        return handle
    }

    companion object {
        private const val TAG = "RtcMediaSession"
        private const val THREAD_JOIN_MS = 1_000L
        private const val VIDEO_RX_IDLE_SLEEP_MS = 5L
        val DEFAULT_STUN_URLS = listOf("stun:stun.l.google.com:19302")
    }
}
