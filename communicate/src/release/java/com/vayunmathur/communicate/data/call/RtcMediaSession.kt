package com.vayunmathur.communicate.data.call

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.view.Surface
import com.vayunmathur.library.log.Log
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocketFactory

/**
 * Shared pure-Rust WebRTC audio + video + TURN/TURNS + screen-share session controller combining
 * [CommunicateRtcNative] (`str0m` + `dimpl` DTLS 1.2 + SRTP + TURN + SCTP DataChannel),
 * [AndroidVoiceAudioEngine] (`AudioRecord`/`AudioTrack` + OS AEC/NS/AGC + `OpusMediaCodec` /
 * pure-Rust G.711), [VideoMediaEncoder], [VideoMediaDecoder], [Camera2VideoSource],
 * [ScreenShareVideoSource], and [TurnTlsProxy].
 *
 * Shared across Google Voice (Phase A), WhatsApp 1:1 (Phase B), Signal 1:1 (Phase C), and future
 * Signal Group SFU calls (Phase D) with zero `org.webrtc.*`.
 */
class RtcMediaSession(
    private val appContext: Context,
    val enableVideo: Boolean = false,
    private val stunUrls: List<String> = DEFAULT_STUN_URLS,
    private val loopbackOnly: Boolean = false,
    private val iceServers: List<IceServerSpec> = emptyList(),
    private val useRelayOnly: Boolean = false,
    private val enableDataChannel: Boolean = false,
    private val disableFingerprintVerification: Boolean = false,
    private val sslSocketFactoryProvider: () -> SSLSocketFactory? = { null },
) {
    private val lock = Any()
    private val mediaRunning = AtomicBoolean(false)

    @Volatile
    private var sessionHandle: Long = 0L

    private var turnTlsProxy: TurnTlsProxy? = null
    private var audioEngine: AndroidVoiceAudioEngine? = null
    private var cameraSource: Camera2VideoSource? = null
    private var screenShareSource: ScreenShareVideoSource? = null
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
    private var screenSharing = false

    @Volatile
    private var speakerEnabled = false

    /** Create the underlying pure-Rust `communicate_rtc` session (idempotent). */
    fun initialize() {
        synchronized(lock) {
            if (sessionHandle > 0L) return
            val allStun = stunUrls.toMutableList()
            val turnSpecs = if (iceServers.isNotEmpty()) {
                val proxy = TurnTlsProxy(sslSocketFactoryProvider).also { turnTlsProxy = it }
                val (extraStun, turns) = proxy.prepare(iceServers)
                allStun.addAll(extraStun)
                turns
            } else {
                emptyList()
            }
            val handle = CommunicateRtcNative.createSession(
                stunUrls = allStun,
                loopbackOnly = loopbackOnly,
                enableVideo = enableVideo,
                turnServers = turnSpecs,
                useRelayOnly = useRelayOnly,
                enableDataChannel = enableDataChannel,
                disableFingerprintVerification = disableFingerprintVerification,
            )
            sessionHandle = handle
            CommunicateRtcNative.setMuted(handle, muted)
            CommunicateRtcNative.setVideoEnabled(handle, videoEnabled)
        }
    }

    /** Gather ICE candidates (`GATHER_ONCE`) and return a complete SDP offer. */
    fun createOffer(): String = CommunicateRtcNative.createOffer(requireSession())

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

    /** Create an opaque Signal V4 `signaling.Offer` protobuf. */
    fun createSignalOfferV4(maxBitrateBps: Long = DEFAULT_MAX_BITRATE_BPS): ByteArray =
        CommunicateRtcNative.createSignalOfferV4(requireSession(), maxBitrateBps)

    /** Accept an opaque Signal V4 offer, start media pipelines, and return an opaque V4 answer. */
    fun acceptSignalOfferCreateAnswerV4(
        offerOpaque: ByteArray,
        localIdentityKey: ByteArray,
        remoteIdentityKey: ByteArray,
        maxBitrateBps: Long = DEFAULT_MAX_BITRATE_BPS,
    ): ByteArray {
        val handle = requireSession()
        val answer = CommunicateRtcNative.acceptSignalOfferCreateAnswerV4(
            handle = handle,
            offerOpaque = offerOpaque,
            localIdentityKey = localIdentityKey,
            remoteIdentityKey = remoteIdentityKey,
            maxBitrateBps = maxBitrateBps,
        )
        startMediaPipelines(handle)
        return answer
    }

    /** Accept an opaque Signal V4 answer and start media pipelines. */
    fun acceptSignalAnswerV4(
        answerOpaque: ByteArray,
        localIdentityKey: ByteArray,
        remoteIdentityKey: ByteArray,
    ): Boolean {
        val handle = requireSession()
        val ok = CommunicateRtcNative.acceptSignalAnswerV4(handle, answerOpaque, localIdentityKey, remoteIdentityKey)
        if (ok) startMediaPipelines(handle)
        return ok
    }

    /** Add a remote trickle ICE candidate (`candidate:...` or `a=candidate:...`). */
    fun addRemoteCandidate(candidate: String) {
        val handle = sessionHandle
        if (handle > 0L && candidate.isNotBlank()) {
            runCatching { CommunicateRtcNative.addIceCandidate(handle, candidate) }
        }
    }

    /** Add a remote opaque Signal `signaling.IceCandidate` protobuf blob. */
    fun addSignalIceCandidate(opaque: ByteArray): Boolean {
        val handle = sessionHandle
        return handle > 0L && CommunicateRtcNative.addSignalIceCandidate(handle, opaque)
    }

    /** Drain newly gathered local ICE candidates for trickle ICE signaling. */
    fun pollLocalIceCandidates(): List<String> {
        val handle = sessionHandle
        return if (handle > 0L) CommunicateRtcNative.pollLocalIceCandidates(handle) else emptyList()
    }

    /** Drain newly gathered local ICE candidates encoded as opaque Signal `signaling.IceCandidate` blobs. */
    fun pollSignalLocalIceCandidates(): List<ByteArray> {
        val handle = sessionHandle
        return if (handle > 0L) CommunicateRtcNative.pollSignalLocalIceCandidates(handle) else emptyList()
    }

    /** Send an encoded RingRTC `rtp_data.Message` protobuf over the Signal SCTP DataChannel. */
    fun sendSignalDataMessage(encodedProto: ByteArray): Boolean {
        val handle = sessionHandle
        return handle > 0L && CommunicateRtcNative.sendSignalDataMessage(handle, encodedProto)
    }

    /** Poll the next inbound Signal SCTP DataChannel event, or null if empty. */
    fun pollSignalDataEvent(): CommunicateRtcNative.SignalDataEvent? {
        val handle = sessionHandle
        return if (handle > 0L) CommunicateRtcNative.pollSignalDataEvent(handle) else null
    }

    /** True once the Signal SCTP DataChannel is open. */
    fun isDataChannelOpen(): Boolean =
        sessionHandle > 0L && CommunicateRtcNative.isDataChannelOpen(sessionHandle)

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
        if (!screenSharing) {
            cameraSource?.setVideoEnabled(enabled)
        }
        if (enabled) {
            videoEncoder?.requestSyncFrame()
        }
    }

    /**
     * Start or stop Android `MediaProjection` screen sharing onto the active [VideoMediaEncoder]'s
     * zero-copy [Surface]. Pauses Camera2 while screen sharing is active.
     */
    fun setScreenShareEnabled(
        enabled: Boolean,
        permission: Intent?,
        onStoppedBySystem: () -> Unit = {},
    ): Boolean = synchronized(lock) {
        if (!enabled) {
            runCatching { screenShareSource?.stop() }
            screenShareSource = null
            screenSharing = false
            cameraSource?.setVideoEnabled(videoEnabled)
            val handle = sessionHandle
            if (handle > 0L) {
                CommunicateRtcNative.setVideoEnabled(handle, videoEnabled)
            }
            return true
        }
        if (permission == null) return false
        val enc = videoEncoder ?: return false
        val inputSurface = enc.inputSurface ?: return false
        cameraSource?.setVideoEnabled(false)
        val source = ScreenShareVideoSource(appContext) {
            synchronized(lock) {
                screenShareSource = null
                screenSharing = false
            }
            onStoppedBySystem()
        }
        if (!source.start(permission, inputSurface, enc.width, enc.height)) {
            cameraSource?.setVideoEnabled(videoEnabled)
            return false
        }
        screenShareSource = source
        screenSharing = true
        videoEnabled = true
        val handle = sessionHandle
        if (handle > 0L) {
            CommunicateRtcNative.setVideoEnabled(handle, true)
        }
        enc.requestSyncFrame()
        true
    }

    fun switchCamera() {
        cameraSource?.switchCamera()
    }

    /** Attach or clear the local self-view preview [Surface]. */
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

    /** Attach or clear the remote decoder output [Surface]. */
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

    /** Shut down audio, video, camera, screen share, TURN TLS proxy, surfaces, and native Rust session. */
    fun close() {
        mediaRunning.set(false)
        if (speakerEnabled) {
            runCatching { setSpeaker(false) }
        }
        val txThread: Thread?
        val rxThread: Thread?
        val handle: Long
        val proxy: TurnTlsProxy?
        synchronized(lock) {
            txThread = videoTxThread
            rxThread = videoRxThread
            videoTxThread = null
            videoRxThread = null

            runCatching { screenShareSource?.stop() }
            screenShareSource = null
            screenSharing = false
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

            proxy = turnTlsProxy
            turnTlsProxy = null
            handle = sessionHandle
            sessionHandle = 0L
        }
        runCatching { txThread?.join(THREAD_JOIN_MS) }
        runCatching { rxThread?.join(THREAD_JOIN_MS) }
        if (handle > 0L) {
            runCatching { CommunicateRtcNative.closeSession(handle) }
        }
        runCatching { proxy?.close() }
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
            setVideoEnabled(videoEnabled && !screenSharing)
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
            if ((videoEnabled || screenSharing) && CommunicateRtcNative.isConnected(handle)) {
                val rot = if (screenSharing) 0 else camera.rotationDegrees
                CommunicateRtcNative.pushOutgoingVideo(
                    handle = handle,
                    data = frame.data,
                    timestamp90kHz = frame.timestamp90kHz,
                    isKeyframe = frame.isKeyframe,
                    rotationDeg = rot,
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
        private const val DEFAULT_MAX_BITRATE_BPS = 2_500_000L
        val DEFAULT_STUN_URLS = listOf("stun:stun.l.google.com:19302")
    }
}
