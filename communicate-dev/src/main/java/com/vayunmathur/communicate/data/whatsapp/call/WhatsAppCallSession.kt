package com.vayunmathur.communicate.data.whatsapp.call

import android.content.Context
import com.vayunmathur.communicate.data.call.RtcMediaSession

/**
 * Pure-Rust WebRTC media leg of a WhatsApp 1:1 call (audio; extended for video by
 * [WhatsAppVideoCallSession]).
 *
 * Wraps a shared [RtcMediaSession] backed by `libcommunicate_rtc.so` (`str0m` + `dimpl` DTLS 1.2 +
 * SRTP + STUN) and Android platform `AudioRecord`/`AudioTrack` + `OpusMediaCodec` with zero
 * legacy libwebrtc / `libringrtc.so` dependencies. SDP is exchanged via the [WhatsAppCallSignaling]
 * `<webrtc>` extension with ICE gathered once (`GATHER_ONCE`) plus trickle ICE candidate support.
 *
 * The 32-byte WhatsApp call key ([WhatsAppCallCrypto]) is exchanged/verified over signaling; the
 * client-to-client media confidentiality is WebRTC DTLS-SRTP.
 */
open class WhatsAppCallSession(
    protected val appContext: Context,
    val enableVideo: Boolean = false,
    stunUrls: List<String> = RtcMediaSession.DEFAULT_STUN_URLS,
    loopbackOnly: Boolean = false,
) {
    protected val mediaSession = RtcMediaSession(
        appContext = appContext,
        enableVideo = enableVideo,
        stunUrls = stunUrls,
        loopbackOnly = loopbackOnly,
    )

    open fun initialize() {
        mediaSession.initialize()
    }

    /** Create an ICE-gathered (`GATHER_ONCE`) SDP offer. */
    suspend fun createOffer(): String = mediaSession.createOffer()

    /** Apply the remote answer SDP received in the peer's `<accept>`. */
    suspend fun setRemoteAnswer(sdp: String) = mediaSession.setRemoteAnswer(sdp)

    /** For an inbound call: apply the remote offer, gather ICE, and return the answer SDP. */
    suspend fun createAnswer(remoteOfferSdp: String): String = mediaSession.createAnswer(remoteOfferSdp)

    /** Add a remote trickle ICE candidate (`candidate:...` or `a=candidate:...`). */
    fun addRemoteCandidate(
        candidate: String,
        @Suppress("UNUSED_PARAMETER") sdpMid: String = "0",
        @Suppress("UNUSED_PARAMETER") sdpMLineIndex: Int = 0,
    ) {
        mediaSession.addRemoteCandidate(candidate)
    }

    /** Drain newly gathered local ICE candidate strings (`candidate:...`) for trickle ICE. */
    fun pollLocalIceCandidates(): List<String> = mediaSession.pollLocalIceCandidates()

    fun setMuted(muted: Boolean) = mediaSession.setMuted(muted)

    fun setSpeaker(on: Boolean) = mediaSession.setSpeaker(on)

    /** True once ICE + DTLS 1.2 have connected and SRTP keys are active. */
    fun isConnected(): Boolean = mediaSession.isConnected()

    /** Negotiated primary audio codec (`CommunicateRtcNative.CODEC_*`). */
    fun negotiatedCodec(): Int = mediaSession.negotiatedCodec()

    /** Negotiated primary video codec (`CommunicateRtcNative.VIDEO_CODEC_*`). */
    fun negotiatedVideoCodec(): Int = mediaSession.negotiatedVideoCodec()

    open fun close() {
        mediaSession.close()
    }
}
