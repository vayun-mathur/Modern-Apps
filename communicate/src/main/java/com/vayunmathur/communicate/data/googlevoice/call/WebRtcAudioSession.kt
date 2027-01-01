package com.vayunmathur.communicate.data.googlevoice.call

import android.content.Context
import android.media.AudioManager
import com.vayunmathur.communicate.data.call.AndroidVoiceAudioEngine
import com.vayunmathur.communicate.data.call.CommunicateRtcNative

/**
 * Pure-Rust WebRTC audio leg of a Google Voice call.
 *
 * Wraps a single `communicate_rtc` (`str0m` + `dimpl` DTLS 1.2 + SRTP + STUN) session paired with
 * [AndroidVoiceAudioEngine] (`AudioRecord`/`AudioTrack` + OS AEC/NS/AGC + `MediaCodec`
 * `audio/opus` / pure-Rust G.711 PCMU/PCMA). SDP is exchanged as full offers/answers over SIP, so
 * ICE gathers host + STUN server-reflexive candidates before returning SDP (`GATHER_ONCE`).
 *
 * Exposes mute, speaker routing ([AudioManager]), and RFC 4733 DTMF (`telephone-event`).
 */
class WebRtcAudioSession(
    private val appContext: Context,
    private val stunUrls: List<String> = DEFAULT_STUN_URLS,
    private val loopbackOnly: Boolean = false,
) {
    private var sessionHandle: Long = 0L
    private var audioEngine: AndroidVoiceAudioEngine? = null
    private var muted = false
    private var speakerEnabled = false

    fun initialize() {
        if (sessionHandle > 0L) return
        val handle = CommunicateRtcNative.createSession(stunUrls, loopbackOnly)
        sessionHandle = handle
        CommunicateRtcNative.setMuted(handle, muted)
    }

    /** Create an ICE-gathered SDP offer (`GATHER_ONCE`). */
    fun createOffer(): String {
        val handle = requireSession()
        return CommunicateRtcNative.createOffer(handle)
    }

    /** Apply the remote answer SDP received in the SIP 183/200 OK and start full-duplex audio. */
    fun setRemoteAnswer(sdp: String) {
        val handle = requireSession()
        CommunicateRtcNative.setRemoteAnswer(handle, sdp)
        startAudioEngine(handle)
    }

    /** For an inbound call: apply the remote offer, gather ICE, return answer SDP, start audio. */
    fun createAnswer(remoteOfferSdp: String): String {
        val handle = requireSession()
        val answer = CommunicateRtcNative.setRemoteOfferCreateAnswer(handle, remoteOfferSdp)
        startAudioEngine(handle)
        return answer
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

    /** Negotiated primary audio codec (`CommunicateRtcNative.CODEC_*`). */
    fun negotiatedCodec(): Int =
        if (sessionHandle > 0L) CommunicateRtcNative.negotiatedCodec(sessionHandle) else 0

    /** True once ICE + DTLS 1.2 have connected and SRTP keys are active. */
    fun isConnected(): Boolean =
        sessionHandle > 0L && CommunicateRtcNative.isConnected(sessionHandle)

    fun close() {
        if (speakerEnabled) {
            runCatching { setSpeaker(false) }
        }
        runCatching { audioEngine?.stop() }
        audioEngine = null
        val handle = sessionHandle
        sessionHandle = 0L
        if (handle > 0L) {
            runCatching { CommunicateRtcNative.closeSession(handle) }
        }
    }

    private fun startAudioEngine(handle: Long) {
        if (audioEngine != null) return
        audioEngine = AndroidVoiceAudioEngine(appContext, handle).also {
            it.setMuted(muted)
            it.start()
        }
    }

    private fun requireSession(): Long {
        val handle = sessionHandle
        check(handle > 0L) { "initialize() not called" }
        return handle
    }

    private companion object {
        private val DEFAULT_STUN_URLS = listOf("stun:stun.l.google.com:19302")
    }
}
