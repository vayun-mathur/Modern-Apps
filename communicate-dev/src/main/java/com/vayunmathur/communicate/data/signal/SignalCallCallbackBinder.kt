package com.vayunmathur.communicate.data.signal

import android.os.Binder
import android.os.Parcel
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.readBytesList
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.writeOptionalBytes
import com.vayunmathur.communicate.data.call.WebRtcProcessContract.writeStringList
import com.vayunmathur.communicate.data.signal.call.SignalCallMessage
import com.vayunmathur.communicate.data.signal.call.SignalCallSignaling
import com.vayunmathur.communicate.data.signal.call.SignalGroupCallManager
import kotlinx.coroutines.runBlocking
import org.signal.ringrtc.CallManager
import com.vayunmathur.communicate.data.call.WebRtcProcessContract as C

/**
 * Main-process Binder stub receiving RingRTC signaling and state callbacks (`CB_*`) from
 * `WebRtcProcessService` (`:webrtc`) and dispatching them into [SignalCallSignaling] /
 * [SignalGroupCallManager.Signaling].
 */
internal class SignalCallCallbackBinder(
    private val callSignaling: SignalCallSignaling,
    private val groupSignaling: SignalGroupCallManager.Signaling?,
) : Binder() {

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code !in C.CB_SEND_CALL_MESSAGE..C.CB_GROUP_ENDED) return super.onTransact(code, data, reply, flags)
        val out = reply ?: return true
        data.enforceInterface(C.SIGNAL_CALLBACK_DESCRIPTOR)
        try {
            dispatchCallback(code, data, out)
        } catch (expected: Throwable) {
            out.writeInt(C.STATUS_ERROR)
            out.writeString(expected.message ?: expected::class.java.simpleName)
        }
        return true
    }

    private fun dispatchCallback(code: Int, data: Parcel, out: Parcel) {
        when (code) {
            C.CB_SEND_CALL_MESSAGE -> handleSendCallMessage(data, out)
            C.CB_IDENTITY_KEYS -> {
                val keys = runBlocking { callSignaling.identityKeys(data.readString().orEmpty()) }
                out.writeInt(C.STATUS_OK)
                if (keys == null) {
                    out.writeInt(0)
                } else {
                    out.writeInt(1)
                    out.writeByteArray(keys.local)
                    out.writeByteArray(keys.remote)
                }
            }
            C.CB_ICE_SERVERS -> {
                val servers = runBlocking { callSignaling.iceServers() }
                out.writeInt(C.STATUS_OK)
                out.writeInt(servers.size)
                servers.forEach { server ->
                    out.writeStringList(server.urls ?: listOfNotNull(server.uri))
                    out.writeString(server.username)
                    out.writeString(server.password)
                    out.writeString(server.hostname)
                }
            }
            C.CB_REMOTE_VIDEO -> {
                callSignaling.onRemoteVideo(data.readInt() != 0)
                out.writeInt(C.STATUS_OK)
            }
            C.CB_REMOTE_SCREEN_SHARE -> {
                callSignaling.onRemoteScreenShare(data.readInt() != 0)
                out.writeInt(C.STATUS_OK)
            }
            C.CB_CALL_STATE_CHANGED -> {
                val aci = data.readString().orEmpty()
                val callId = data.readLong()
                val state = SignalRemoteCallBridge.callStateFromCode(data.readInt())
                val isVideo = data.readInt() != 0
                callSignaling.onCallStateChanged(aci, callId, state, isVideo)
                out.writeInt(C.STATUS_OK)
            }
            C.CB_GROUP_MEMBERSHIP_PROOF -> {
                val groupId = data.createByteArray() ?: ByteArray(0)
                val proof = runBlocking { groupSignaling?.membershipProof(groupId) }
                out.writeInt(C.STATUS_OK)
                out.writeOptionalBytes(proof)
            }
            C.CB_GROUP_MEMBERS -> {
                val groupId = data.createByteArray() ?: ByteArray(0)
                val members = runBlocking { groupSignaling?.groupMembers(groupId).orEmpty() }
                out.writeInt(C.STATUS_OK)
                out.writeInt(members.size)
                members.forEach { (uuid, ct) ->
                    out.writeString(uuid.toString())
                    out.writeByteArray(ct)
                }
            }
            C.CB_GROUP_STATE_CHANGED -> {
                val groupId = data.createByteArray() ?: ByteArray(0)
                groupSignaling?.onGroupCallStateChanged(groupId, data.readInt() != 0, data.readInt())
                out.writeInt(C.STATUS_OK)
            }
            C.CB_GROUP_ENDED -> {
                val groupId = data.createByteArray() ?: ByteArray(0)
                val reasonName = data.readString()
                val reason = reasonName?.let { runCatching { CallManager.CallEndReason.valueOf(it) }.getOrNull() }
                groupSignaling?.onGroupCallEnded(groupId, reason)
                out.writeInt(C.STATUS_OK)
            }
            else -> out.writeInt(C.STATUS_OK)
        }
    }

    private fun handleSendCallMessage(data: Parcel, out: Parcel) {
        val aci = data.readString().orEmpty()
        val deviceId = data.readInt().takeIf { it >= 0 }
        val urgent = data.readInt() != 0
        val callId = data.readLong()
        val message: SignalCallMessage = when (data.readInt()) {
            C.MSG_KIND_OFFER -> SignalCallMessage.Offer(
                callId = callId,
                opaque = data.createByteArray() ?: ByteArray(0),
                video = data.readInt() != 0,
            )
            C.MSG_KIND_ANSWER -> SignalCallMessage.Answer(callId, data.createByteArray() ?: ByteArray(0))
            C.MSG_KIND_ICE -> SignalCallMessage.Ice(callId, data.readBytesList())
            C.MSG_KIND_HANGUP -> SignalCallMessage.Hangup(
                callId = callId,
                type = SignalRemoteCallBridge.hangupTypeFromCode(data.readInt()),
                deviceId = data.readInt(),
            )
            else -> SignalCallMessage.Busy(callId)
        }
        val ok = runBlocking { callSignaling.sendCallMessage(aci, deviceId, message, urgent) }
        out.writeInt(C.STATUS_OK)
        out.writeInt(if (ok) 1 else 0)
    }
}
