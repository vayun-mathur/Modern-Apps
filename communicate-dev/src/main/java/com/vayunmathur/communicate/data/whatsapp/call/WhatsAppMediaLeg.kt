package com.vayunmathur.communicate.data.whatsapp.call

import android.content.Context
import android.view.Surface
import com.vayunmathur.communicate.data.call.WebRtcProcessClient
import org.webrtc.SurfaceViewRenderer

/**
 * Media leg for a WhatsApp WebRTC call. Runs remotely in the `:webrtc` process on Android ART (or
 * when [WebRtcProcessClient.binderOverrideForTest] is set), and directly on host JVM tests.
 */
internal interface WhatsAppMediaLeg {
    fun initialize()
    suspend fun createOffer(): String
    suspend fun setRemoteAnswer(sdp: String)
    suspend fun createAnswer(remoteOfferSdp: String): String
    fun addRemoteCandidate(candidate: String, sdpMid: String = "0", sdpMLineIndex: Int = 0)
    fun setMuted(muted: Boolean)
    fun setSpeaker(on: Boolean)
    fun switchCamera()
    fun setVideoEnabled(enabled: Boolean)
    fun attachRenderers(local: SurfaceViewRenderer?, remote: SurfaceViewRenderer?)
    fun attachSurfaces(local: Surface?, remote: Surface?)
    fun attachLocalSurface(local: Surface?)
    fun attachRemoteSurface(remote: Surface?)
    fun close()
}

internal fun createWhatsAppMediaLeg(context: Context, video: Boolean): WhatsAppMediaLeg =
    if (WebRtcProcessClient.useRemoteProcess) {
        RemoteWhatsAppMediaLeg(video)
    } else {
        DirectWhatsAppMediaLeg(context, video)
    }

private class RemoteWhatsAppMediaLeg(private val video: Boolean) : WhatsAppMediaLeg {
    override fun initialize() = WebRtcProcessClient.waInit(video)
    override suspend fun createOffer(): String = WebRtcProcessClient.waCreateOffer()
    override suspend fun setRemoteAnswer(sdp: String) = WebRtcProcessClient.waSetRemoteAnswer(sdp)
    override suspend fun createAnswer(remoteOfferSdp: String): String =
        WebRtcProcessClient.waCreateAnswer(remoteOfferSdp)
    override fun addRemoteCandidate(candidate: String, sdpMid: String, sdpMLineIndex: Int) =
        WebRtcProcessClient.waAddRemoteCandidate(candidate, sdpMid, sdpMLineIndex)
    override fun setMuted(muted: Boolean) = WebRtcProcessClient.waSetMuted(muted)
    override fun setSpeaker(on: Boolean) = WebRtcProcessClient.waSetSpeaker(on)
    override fun switchCamera() = WebRtcProcessClient.waSwitchCamera()
    override fun setVideoEnabled(enabled: Boolean) = WebRtcProcessClient.waSetVideoEnabled(enabled)
    override fun attachRenderers(local: SurfaceViewRenderer?, remote: SurfaceViewRenderer?) = Unit
    override fun attachSurfaces(local: Surface?, remote: Surface?) = WebRtcProcessClient.waAttachSurfaces(local, remote)
    override fun attachLocalSurface(local: Surface?) = WebRtcProcessClient.waAttachLocalSurface(local)
    override fun attachRemoteSurface(remote: Surface?) = WebRtcProcessClient.waAttachRemoteSurface(remote)
    override fun close() = WebRtcProcessClient.waClose()
}

private class DirectWhatsAppMediaLeg(context: Context, video: Boolean) : WhatsAppMediaLeg {
    private val session: WhatsAppCallSession =
        if (video) WhatsAppVideoCallSession(context) else WhatsAppCallSession(context)

    override fun initialize() = session.initialize()
    override suspend fun createOffer(): String = session.createOffer()
    override suspend fun setRemoteAnswer(sdp: String) = session.setRemoteAnswer(sdp)
    override suspend fun createAnswer(remoteOfferSdp: String): String = session.createAnswer(remoteOfferSdp)
    override fun addRemoteCandidate(candidate: String, sdpMid: String, sdpMLineIndex: Int) =
        session.addRemoteCandidate(candidate, sdpMid, sdpMLineIndex)
    override fun setMuted(muted: Boolean) = session.setMuted(muted)
    override fun setSpeaker(on: Boolean) = session.setSpeaker(on)
    override fun switchCamera() {
        (session as? WhatsAppVideoCallSession)?.switchCamera()
    }
    override fun setVideoEnabled(enabled: Boolean) {
        (session as? WhatsAppVideoCallSession)?.setVideoEnabled(enabled)
    }
    override fun attachRenderers(local: SurfaceViewRenderer?, remote: SurfaceViewRenderer?) {
        (session as? WhatsAppVideoCallSession)?.attachRenderers(local, remote)
    }
    override fun attachSurfaces(local: Surface?, remote: Surface?) {
        (session as? WhatsAppVideoCallSession)?.attachSurfaces(local, remote)
    }
    override fun attachLocalSurface(local: Surface?) {
        (session as? WhatsAppVideoCallSession)?.attachLocalSurface(local)
    }
    override fun attachRemoteSurface(remote: Surface?) {
        (session as? WhatsAppVideoCallSession)?.attachRemoteSurface(remote)
    }
    override fun close() = session.close()
}
