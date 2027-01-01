package com.vayunmathur.communicate.data.signal.call

import android.content.Context
import android.content.Intent
import android.view.Surface
import com.vayunmathur.communicate.data.call.CommunicateRtcNative
import com.vayunmathur.communicate.data.call.IceServerSpec
import com.vayunmathur.communicate.data.call.RtcMediaSession
import com.vayunmathur.library.log.Log
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocketFactory

/**
 * Per-call pure-Rust Signal 1:1 media + SCTP DataChannel session over [RtcMediaSession].
 *
 * Drives Signal V4 offer/answer (`ConnectionParametersV4`), trickle `signaling.IceCandidate` blobs,
 * TURN/TURNS (via OS-TLS `TurnTlsProxy`) with optional relay-only privacy mode, Camera2 +
 * `MediaProjection` screen share, and RingRTC protobuf DataChannel control messages.
 *
 * Pure-Rust `communicate_rtc` session with zero RingRTC/libwebrtc dependencies.
 */
class SignalCallSession(
    appContext: Context,
    val callId: Long,
    iceServers: List<IceServerSpec>,
    useRelayOnly: Boolean,
    loopbackOnly: Boolean = false,
    sslSocketFactoryProvider: () -> SSLSocketFactory? = { null },
    private val listener: Listener,
) {
    /** Callbacks fired from the background DataChannel / ICE poll loop. */
    interface Listener {
        fun onLocalIceCandidates(candidates: List<ByteArray>)
        fun onTransportConnected()
        fun onDataChannelOpen()
        fun onPeerConnected(callId: Long)
        fun onPeerAccepted(callId: Long)
        fun onPeerHangup(callId: Long, type: SignalHangupType, deviceId: Int)
        fun onRemoteVideoEnabled(enabled: Boolean)
        fun onRemoteScreenSharing(enabled: Boolean)
    }

    private val mediaSession = RtcMediaSession(
        appContext = appContext,
        enableVideo = true,
        stunUrls = if (loopbackOnly || useRelayOnly) emptyList() else RtcMediaSession.DEFAULT_STUN_URLS,
        loopbackOnly = loopbackOnly,
        iceServers = iceServers,
        useRelayOnly = useRelayOnly,
        enableDataChannel = true,
        disableFingerprintVerification = true,
        sslSocketFactoryProvider = sslSocketFactoryProvider,
    )

    val camera = SignalCamera(appContext)
    private val running = AtomicBoolean(false)
    private val connectedNotified = AtomicBoolean(false)
    private val dcSeqnum = AtomicLong(0L)
    private var pollThread: Thread? = null

    fun initialize(localSurface: Surface?, remoteSurface: Surface?) {
        mediaSession.initialize()
        camera.bindSession(mediaSession)
        if (localSurface != null) mediaSession.attachLocalSurface(localSurface, releaseOnDetach = false)
        if (remoteSurface != null) mediaSession.attachRemoteSurface(remoteSurface, releaseOnDetach = false)
        startPollLoop()
    }

    fun createOfferV4(): ByteArray {
        val opaque = mediaSession.createSignalOfferV4()
        flushLocalIce()
        return opaque
    }

    fun acceptOfferCreateAnswerV4(
        offerOpaque: ByteArray,
        localIdentityKey: ByteArray,
        remoteIdentityKey: ByteArray,
    ): ByteArray {
        val opaque = mediaSession.acceptSignalOfferCreateAnswerV4(
            offerOpaque = offerOpaque,
            localIdentityKey = localIdentityKey,
            remoteIdentityKey = remoteIdentityKey,
        )
        flushLocalIce()
        return opaque
    }

    fun acceptAnswerV4(
        answerOpaque: ByteArray,
        localIdentityKey: ByteArray,
        remoteIdentityKey: ByteArray,
    ): Boolean = mediaSession.acceptSignalAnswerV4(answerOpaque, localIdentityKey, remoteIdentityKey)

    fun addRemoteIceCandidate(opaque: ByteArray): Boolean = mediaSession.addSignalIceCandidate(opaque)

    fun sendConnected() {
        val bytes = CommunicateRtcNative.encodeSignalConnected(callId, dcSeqnum.incrementAndGet())
        mediaSession.sendSignalDataMessage(bytes)
    }

    fun sendAccepted() {
        val bytes = CommunicateRtcNative.encodeSignalAccepted(callId, dcSeqnum.incrementAndGet())
        mediaSession.sendSignalDataMessage(bytes)
    }

    fun sendHangup(type: SignalHangupType, deviceId: Int) {
        val bytes = CommunicateRtcNative.encodeSignalHangup(
            callId = callId,
            typeCode = type.wireCode,
            deviceId = deviceId,
            seqnum = dcSeqnum.incrementAndGet(),
        )
        mediaSession.sendSignalDataMessage(bytes)
    }

    fun sendSenderStatus(videoEnabled: Boolean, screenSharing: Boolean, audioEnabled: Boolean?) {
        val bytes = CommunicateRtcNative.encodeSignalSenderStatus(
            callId = callId,
            videoEnabled = videoEnabled,
            screenSharing = screenSharing,
            audioEnabled = audioEnabled,
            seqnum = dcSeqnum.incrementAndGet(),
        )
        mediaSession.sendSignalDataMessage(bytes)
    }

    fun setMuted(muted: Boolean) = mediaSession.setMuted(muted)

    fun setVideoEnabled(enabled: Boolean) {
        camera.setEnabled(enabled)
        mediaSession.setVideoEnabled(enabled)
    }

    fun setScreenShareEnabled(
        enabled: Boolean,
        permission: Intent?,
        onStoppedBySystem: () -> Unit,
    ): Boolean = camera.setScreenShare(enabled, permission, onStoppedBySystem)

    fun flipCamera() = camera.flip()

    fun attachLocalSurface(surface: Surface?, releaseOnDetach: Boolean = false) =
        mediaSession.attachLocalSurface(surface, releaseOnDetach)

    fun attachRemoteSurface(surface: Surface?, releaseOnDetach: Boolean = false) =
        mediaSession.attachRemoteSurface(surface, releaseOnDetach)

    fun isConnected(): Boolean = mediaSession.isConnected()

    fun isDataChannelOpen(): Boolean = mediaSession.isDataChannelOpen()

    fun close() {
        running.set(false)
        val t = pollThread
        pollThread = null
        runCatching { t?.join(POLL_JOIN_MS) }
        camera.dispose()
        mediaSession.close()
    }

    private fun startPollLoop() {
        if (!running.compareAndSet(false, true)) return
        pollThread = Thread({ runPollLoop() }, "signal-rtc-poll-$callId").apply {
            isDaemon = true
            start()
        }
    }

    private fun runPollLoop() {
        while (running.get()) {
            flushLocalIce()
            if (mediaSession.isConnected() && connectedNotified.compareAndSet(false, true)) {
                runCatching { listener.onTransportConnected() }
                    .onFailure { Log.status(TAG, "onTransportConnected listener error", it) }
            }
            while (running.get()) {
                val ev = mediaSession.pollSignalDataEvent() ?: break
                dispatchDataEvent(ev)
            }
            runCatching { Thread.sleep(POLL_INTERVAL_MS) }
        }
    }

    private fun flushLocalIce() {
        val cands = mediaSession.pollSignalLocalIceCandidates()
        if (cands.isNotEmpty()) {
            runCatching { listener.onLocalIceCandidates(cands) }
                .onFailure { Log.status(TAG, "onLocalIceCandidates error", it) }
        }
    }

    private fun dispatchDataEvent(ev: CommunicateRtcNative.SignalDataEvent) {
        runCatching {
            when (ev) {
                CommunicateRtcNative.SignalDataEvent.ChannelOpen -> listener.onDataChannelOpen()
                is CommunicateRtcNative.SignalDataEvent.Connected -> listener.onPeerConnected(ev.callId)
                is CommunicateRtcNative.SignalDataEvent.Accepted -> listener.onPeerAccepted(ev.callId)
                is CommunicateRtcNative.SignalDataEvent.Hangup -> {
                    listener.onPeerHangup(ev.callId, SignalHangupType.fromWireCode(ev.typeCode), ev.deviceId)
                }
                is CommunicateRtcNative.SignalDataEvent.SenderStatus -> {
                    listener.onRemoteVideoEnabled(ev.videoEnabled)
                    listener.onRemoteScreenSharing(ev.screenSharing)
                }
                is CommunicateRtcNative.SignalDataEvent.ReceiverStatus -> Unit
                CommunicateRtcNative.SignalDataEvent.ChannelClosed -> Unit
            }
        }.onFailure { Log.status(TAG, "DataChannel event dispatch error", it) }
    }

    private companion object {
        const val TAG = "SignalCallSession"
        const val POLL_INTERVAL_MS = 20L
        const val POLL_JOIN_MS = 500L
    }
}
