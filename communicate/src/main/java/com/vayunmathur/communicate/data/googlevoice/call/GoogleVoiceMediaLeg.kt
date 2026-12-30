package com.vayunmathur.communicate.data.googlevoice.call

import android.content.Context
import com.vayunmathur.communicate.data.call.WebRtcProcessClient

/**
 * Media leg for a Google Voice call. On Android ART (and when [WebRtcProcessClient.binderOverrideForTest]
 * is set), all WebRTC execution runs in the `:webrtc` worker process via [RemoteGoogleVoiceMediaLeg].
 */
internal interface GoogleVoiceMediaLeg {
    fun initialize()
    suspend fun createOffer(): String
    suspend fun setRemoteAnswer(sdp: String)
    suspend fun createAnswer(remoteOfferSdp: String): String
    fun setMuted(muted: Boolean)
    fun setSpeaker(on: Boolean)
    fun sendDtmf(digits: String)
    fun close()
}

internal fun createGoogleVoiceMediaLeg(context: Context): GoogleVoiceMediaLeg =
    if (WebRtcProcessClient.useRemoteProcess) {
        RemoteGoogleVoiceMediaLeg()
    } else {
        DirectGoogleVoiceMediaLeg(context)
    }

private class RemoteGoogleVoiceMediaLeg : GoogleVoiceMediaLeg {
    override fun initialize() = WebRtcProcessClient.gvInit()
    override suspend fun createOffer(): String = WebRtcProcessClient.gvCreateOffer()
    override suspend fun setRemoteAnswer(sdp: String) = WebRtcProcessClient.gvSetRemoteAnswer(sdp)
    override suspend fun createAnswer(remoteOfferSdp: String): String =
        WebRtcProcessClient.gvCreateAnswer(remoteOfferSdp)
    override fun setMuted(muted: Boolean) = WebRtcProcessClient.gvSetMuted(muted)
    override fun setSpeaker(on: Boolean) = WebRtcProcessClient.gvSetSpeaker(on)
    override fun sendDtmf(digits: String) = WebRtcProcessClient.gvSendDtmf(digits)
    override fun close() = WebRtcProcessClient.gvClose()
}

private class DirectGoogleVoiceMediaLeg(context: Context) : GoogleVoiceMediaLeg {
    private val session = WebRtcAudioSession(context)

    override fun initialize() = session.initialize()
    override suspend fun createOffer(): String = session.createOffer()
    override suspend fun setRemoteAnswer(sdp: String) = session.setRemoteAnswer(sdp)
    override suspend fun createAnswer(remoteOfferSdp: String): String = session.createAnswer(remoteOfferSdp)
    override fun setMuted(muted: Boolean) = session.setMuted(muted)
    override fun setSpeaker(on: Boolean) = session.setSpeaker(on)
    override fun sendDtmf(digits: String) = session.sendDtmf(digits)
    override fun close() = session.close()
}
