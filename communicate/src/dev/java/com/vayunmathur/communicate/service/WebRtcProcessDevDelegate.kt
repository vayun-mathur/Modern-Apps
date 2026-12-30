package com.vayunmathur.communicate.service

import android.content.Context
import android.os.Parcel
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.STATUS_OK
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_WA_ADD_REMOTE_CANDIDATE
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_WA_ATTACH_SURFACES
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_WA_CLOSE
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_WA_CREATE_ANSWER
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_WA_CREATE_OFFER
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_WA_INIT
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_WA_SET_MUTED
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_WA_SET_REMOTE_ANSWER
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_WA_SET_SPEAKER
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_WA_SET_VIDEO_ENABLED
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.TX_WA_SWITCH_CAMERA
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.WA_SURFACE_MASK_LOCAL
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.WA_SURFACE_MASK_REMOTE
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.readOptionalSurface
import com.vayunmathur.communicate.data.whatsapp.call.WhatsAppCallSession
import com.vayunmathur.communicate.data.whatsapp.call.WhatsAppVideoCallSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Dev-variant `:webrtc` process delegate hosting WhatsApp WebRTC sessions (`TX_WA_*`) and
 * forwarding Signal RingRTC transactions (`TX_SIGNAL_*`) to [WebRtcProcessSignalHost].
 */
internal object WebRtcProcessDevDelegate {
    private val waLock = Any()

    @Volatile
    private var waSession: WhatsAppCallSession? = null

    fun handleTransaction(context: Context, code: Int, data: Parcel, reply: Parcel): Boolean {
        if (handleWhatsApp(context, code, data, reply)) return true
        return WebRtcProcessSignalHost.handleTransaction(context, code, data, reply)
    }

    fun closeAll() {
        closeWhatsApp()
        WebRtcProcessSignalHost.closeAll()
    }

    private fun closeWhatsApp() {
        synchronized(waLock) {
            runCatching { waSession?.close() }
            waSession = null
        }
    }

    private fun handleWhatsApp(context: Context, code: Int, data: Parcel, reply: Parcel): Boolean {
        when (code) {
            TX_WA_INIT -> {
                val video = data.readInt() != 0
                synchronized(waLock) {
                    runCatching { waSession?.close() }
                    val session = if (video) WhatsAppVideoCallSession(context) else WhatsAppCallSession(context)
                    session.initialize()
                    waSession = session
                }
                reply.writeInt(STATUS_OK)
            }
            TX_WA_CREATE_OFFER -> {
                val session = requireWaSession()
                val sdp = runBlocking(Dispatchers.IO) { session.createOffer() }
                reply.writeInt(STATUS_OK)
                reply.writeString(sdp)
            }
            TX_WA_SET_REMOTE_ANSWER -> {
                val sdp = data.readString().orEmpty()
                val session = requireWaSession()
                runBlocking(Dispatchers.IO) { session.setRemoteAnswer(sdp) }
                reply.writeInt(STATUS_OK)
            }
            TX_WA_CREATE_ANSWER -> {
                val offerSdp = data.readString().orEmpty()
                val session = requireWaSession()
                val answer = runBlocking(Dispatchers.IO) { session.createAnswer(offerSdp) }
                reply.writeInt(STATUS_OK)
                reply.writeString(answer)
            }
            TX_WA_ADD_REMOTE_CANDIDATE -> {
                val candidate = data.readString().orEmpty()
                val sdpMid = data.readString().orEmpty()
                val sdpMLineIndex = data.readInt()
                waSession?.addRemoteCandidate(candidate, sdpMid, sdpMLineIndex)
                reply.writeInt(STATUS_OK)
            }
            TX_WA_SET_MUTED -> {
                waSession?.setMuted(data.readInt() != 0)
                reply.writeInt(STATUS_OK)
            }
            TX_WA_SET_SPEAKER -> {
                waSession?.setSpeaker(data.readInt() != 0)
                reply.writeInt(STATUS_OK)
            }
            TX_WA_SWITCH_CAMERA -> {
                (waSession as? WhatsAppVideoCallSession)?.switchCamera()
                reply.writeInt(STATUS_OK)
            }
            TX_WA_SET_VIDEO_ENABLED -> {
                (waSession as? WhatsAppVideoCallSession)?.setVideoEnabled(data.readInt() != 0)
                reply.writeInt(STATUS_OK)
            }
            TX_WA_ATTACH_SURFACES -> {
                val mask = data.readInt()
                val local = data.readOptionalSurface()
                val remote = data.readOptionalSurface()
                val videoSession = waSession as? WhatsAppVideoCallSession
                if (videoSession == null) {
                    runCatching { local?.release() }
                    runCatching { remote?.release() }
                } else {
                    if ((mask and WA_SURFACE_MASK_LOCAL) != 0) {
                        videoSession.attachLocalSurface(local)
                    } else {
                        runCatching { local?.release() }
                    }
                    if ((mask and WA_SURFACE_MASK_REMOTE) != 0) {
                        videoSession.attachRemoteSurface(remote)
                    } else {
                        runCatching { remote?.release() }
                    }
                }
                reply.writeInt(STATUS_OK)
            }
            TX_WA_CLOSE -> {
                closeWhatsApp()
                reply.writeInt(STATUS_OK)
            }
            else -> return false
        }
        return true
    }

    private fun requireWaSession(): WhatsAppCallSession =
        waSession ?: throw IllegalStateException("WhatsApp WebRTC session not initialized")
}
