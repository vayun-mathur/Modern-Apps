package com.vayunmathur.communicate.data.signal

import android.content.Intent
import android.os.IBinder
import android.view.Surface
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.communicate.data.call.WebRtcProcessClient
import com.vayunmathur.communicate.data.signal.call.IdentityKeyPairBytes
import com.vayunmathur.communicate.data.signal.call.SignalCallManager
import com.vayunmathur.communicate.data.signal.call.SignalCallMessage
import com.vayunmathur.communicate.data.signal.call.SignalCallSignaling
import com.vayunmathur.communicate.data.signal.call.SignalGroupCallManager
import com.vayunmathur.communicate.data.signal.call.toContent
import com.vayunmathur.communicate.data.signal.e2e.callIdentityKey
import com.vayunmathur.communicate.data.signal.transport.SignalCallingApi
import com.vayunmathur.communicate.data.signal.transport.SignalGroupsApi
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.launch
import org.signal.ringrtc.CallManager
import org.webrtc.PeerConnection
import java.util.UUID
import com.vayunmathur.communicate.data.call.WebRtcProcessContract as C

/**
 * Main-process bridge for Signal 1:1 & group RingRTC calls running inside `:webrtc`.
 *
 * Keeps `SignalCallManager` / `SignalGroupCallManager` and `libringrtc.so` completely out of the
 * main app process while handling signaling, identity keys, ICE servers, and group membership in
 * the main process (where the authenticated sockets and SQLCipher database live).
 */
object SignalRemoteCallBridge {
    private const val TAG = "SignalRemoteCallBridge"

    private val defaultCallbackBinder: IBinder by lazy {
        createCallbackBinder(buildSignalCallSignaling(), buildSignalGroupSignaling())
    }

    internal fun buildSignalCallSignaling(): SignalCallSignaling = object : SignalCallSignaling {
        override suspend fun sendCallMessage(
            aci: String,
            deviceId: Int?,
            message: SignalCallMessage,
            urgent: Boolean,
        ): Boolean = SignalClient.sendContent(aci, message.toContent(deviceId), urgent = urgent)

        override suspend fun identityKeys(aci: String): IdentityKeyPairBytes? {
            val e = SignalClient.e2e ?: return null
            val remote = e.callIdentityKey(aci) ?: return null
            val local = e.ownIdentityPublicKey
            Log.status(
                SignalClient.TAG,
                "call identity keys for $aci:" +
                    "local=${local.size}B(0x${"%02x".format(local.firstOrNull() ?: 0)}) " +
                    "remote=${remote.size}B(0x${"%02x".format(remote.firstOrNull() ?: 0)})",
            )
            return IdentityKeyPairBytes(local = local, remote = remote)
        }

        override suspend fun iceServers(): List<PeerConnection.IceServer> =
            SignalCallingApi.fetchIceServers(SignalClient.basicAuthHeader(), SignalClient.signalTls())

        override fun onRemoteVideo(enabled: Boolean) = InAppCallRegistry.onRemoteVideo(enabled)

        override fun onRemoteScreenShare(enabled: Boolean) = InAppCallRegistry.onRemoteScreenShare(enabled)

        override fun onCallStateChanged(
            aci: String,
            callId: Long,
            state: SignalCallManager.CallState,
            isVideo: Boolean,
        ) {
            SignalClient.scope.launch {
                SignalClient.publishCallState(aci, state, isVideo)
                SignalClient.emitCallState(callId, state, isVideo)
            }
        }
    }

    internal fun buildSignalGroupSignaling(): SignalGroupCallManager.Signaling =
        object : SignalGroupCallManager.Signaling {
            override suspend fun membershipProof(groupId: ByteArray): ByteArray? =
                SignalClient.groupAuthorization(groupId)?.let {
                    SignalGroupsApi.fetchMembershipProof(it, SignalClient.signalTls())
                }

            override suspend fun groupMembers(groupId: ByteArray): List<Pair<UUID, ByteArray>> {
                val conversation = SignalClient.conversationForGroupId(groupId) ?: return emptyList()
                val masterKey = conversation.groupMasterKey ?: return emptyList()
                val secretParamsBytes = SignalGroups.secretParamsFor(masterKey)
                val acis = conversation.participants.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                return SignalGroupsApi.groupMemberInfo(secretParamsBytes, acis)
            }

            override fun onGroupCallStateChanged(groupId: ByteArray, joined: Boolean, participants: Int) {
                SignalClient.scope.launch {
                    val conversationId = SignalProtocol.groupConversationId(groupId)
                    InAppCallRegistry.onPhase(if (joined) InAppCallPhase.Active else InAppCallPhase.Connecting)
                    Log.status(SignalClient.TAG, "group call $conversationId joined=$joined participants=$participants")
                }
            }

            override fun onGroupCallEnded(groupId: ByteArray, reason: CallManager.CallEndReason?) {
                SignalClient.scope.launch { InAppCallRegistry.onEnded(reason?.toString()) }
            }
        }

    /** Creates an [IBinder] dispatching `:webrtc` callbacks (`CB_*`) into [callSignaling] / [groupSignaling]. */
    fun createCallbackBinder(
        callSignaling: SignalCallSignaling,
        groupSignaling: SignalGroupCallManager.Signaling? = null,
    ): IBinder = SignalCallCallbackBinder(callSignaling, groupSignaling)

    // ---- Main-process -> :webrtc forwarders (fail closed on IPC error) ----

    fun ensureInitialized(localAci: String): Boolean = safeCall("ensureInitialized", false) {
        WebRtcProcessClient.signalEnsureInit(localAci, defaultCallbackBinder)
    }

    fun placeCall(localAci: String, localDeviceId: Int, remoteAci: String, video: Boolean): Boolean =
        safeCall("placeCall", false) {
            WebRtcProcessClient.signalPlaceCall(localAci, localDeviceId, remoteAci, video, defaultCallbackBinder)
        }

    fun accept(callId: Long): Boolean = safeCall("accept", false) { WebRtcProcessClient.signalAccept(callId) }
    fun hangup(): Boolean = safeCall("hangup", false) { WebRtcProcessClient.signalHangup() }
    fun setAudioEnabled(enabled: Boolean): Boolean =
        safeCall("setAudioEnabled", false) { WebRtcProcessClient.signalSetAudioEnabled(enabled) }
    fun setVideoEnabled(enabled: Boolean): Boolean =
        safeCall("setVideoEnabled", false) { WebRtcProcessClient.signalSetVideoEnabled(enabled) }
    fun setScreenShareEnabled(enabled: Boolean, permission: Intent?): Boolean =
        safeCall("setScreenShareEnabled", false) { WebRtcProcessClient.signalSetScreenShare(enabled, permission) }
    fun flipCamera() = safeCall("flipCamera", Unit) { WebRtcProcessClient.signalFlipCamera() }

    fun receivedOffer(
        callId: Long,
        senderAci: String,
        senderDeviceId: Int,
        localDeviceId: Int,
        opaque: ByteArray,
        messageAgeSec: Long,
        video: Boolean,
    ) = safeCall("receivedOffer", Unit) {
        WebRtcProcessClient.signalReceivedOffer(
            callId, senderAci, senderDeviceId, localDeviceId, opaque, messageAgeSec, video,
        )
    }

    fun receivedAnswer(callId: Long, senderAci: String, senderDeviceId: Int, opaque: ByteArray) =
        safeCall("receivedAnswer", Unit) {
            WebRtcProcessClient.signalReceivedAnswer(callId, senderAci, senderDeviceId, opaque)
        }

    fun receivedIceCandidates(callId: Long, senderAci: String, senderDeviceId: Int, candidates: List<ByteArray>) =
        safeCall("receivedIceCandidates", Unit) {
            WebRtcProcessClient.signalReceivedIce(callId, senderAci, senderDeviceId, candidates)
        }

    fun receivedHangup(
        callId: Long,
        senderAci: String,
        senderDeviceId: Int,
        type: CallManager.HangupType,
        deviceId: Int,
    ) = safeCall("receivedHangup", Unit) {
        WebRtcProcessClient.signalReceivedHangup(callId, senderAci, senderDeviceId, hangupTypeToCode(type), deviceId)
    }

    fun receivedBusy(callId: Long, senderAci: String, senderDeviceId: Int) =
        safeCall("receivedBusy", Unit) { WebRtcProcessClient.signalReceivedBusy(callId, senderAci, senderDeviceId) }

    fun attachLocalSurface(surface: Surface?) =
        safeCall("attachLocalSurface", Unit) { WebRtcProcessClient.signalAttachLocalSurface(surface) }
    fun attachRemoteSurface(surface: Surface?) =
        safeCall("attachRemoteSurface", Unit) { WebRtcProcessClient.signalAttachRemoteSurface(surface) }

    fun groupConnect(localAci: String, groupIdentifier: ByteArray): Boolean = safeCall("groupConnect", false) {
        WebRtcProcessClient.signalGroupConnect(localAci, groupIdentifier, defaultCallbackBinder)
    }
    fun groupJoin() = safeCall("groupJoin", Unit) { WebRtcProcessClient.signalGroupJoin() }
    fun groupLeave() = safeCall("groupLeave", Unit) { WebRtcProcessClient.signalGroupLeave() }
    fun groupSetAudioMuted(muted: Boolean) =
        safeCall("groupSetAudioMuted", Unit) { WebRtcProcessClient.signalGroupSetAudioMuted(muted) }
    fun groupSetVideoMuted(muted: Boolean, isScreenShare: Boolean = false) =
        safeCall("groupSetVideoMuted", Unit) { WebRtcProcessClient.signalGroupSetVideoMuted(muted, isScreenShare) }

    private inline fun <T> safeCall(what: String, fallback: T, block: () -> T): T = try {
        block()
    } catch (expected: Throwable) {
        Log.status(TAG, "$what over :webrtc failed", expected)
        fallback
    }

    // ---- Shared enum <-> wire code mappers ----

    fun hangupTypeToCode(type: CallManager.HangupType): Int = when (type) {
        CallManager.HangupType.NORMAL -> C.HANGUP_NORMAL
        CallManager.HangupType.ACCEPTED -> C.HANGUP_ACCEPTED
        CallManager.HangupType.DECLINED -> C.HANGUP_DECLINED
        CallManager.HangupType.BUSY -> C.HANGUP_BUSY
        CallManager.HangupType.NEED_PERMISSION -> C.HANGUP_NEED_PERMISSION
    }

    fun hangupTypeFromCode(code: Int): CallManager.HangupType = when (code) {
        C.HANGUP_ACCEPTED -> CallManager.HangupType.ACCEPTED
        C.HANGUP_DECLINED -> CallManager.HangupType.DECLINED
        C.HANGUP_BUSY -> CallManager.HangupType.BUSY
        C.HANGUP_NEED_PERMISSION -> CallManager.HangupType.NEED_PERMISSION
        else -> CallManager.HangupType.NORMAL
    }

    fun callStateToCode(state: SignalCallManager.CallState): Int = when (state) {
        SignalCallManager.CallState.Ringing -> C.CALL_STATE_RINGING
        SignalCallManager.CallState.Connecting -> C.CALL_STATE_CONNECTING
        SignalCallManager.CallState.Connected -> C.CALL_STATE_CONNECTED
        SignalCallManager.CallState.Ended -> C.CALL_STATE_ENDED
    }

    fun callStateFromCode(code: Int): SignalCallManager.CallState = when (code) {
        C.CALL_STATE_CONNECTING -> SignalCallManager.CallState.Connecting
        C.CALL_STATE_CONNECTED -> SignalCallManager.CallState.Connected
        C.CALL_STATE_ENDED -> SignalCallManager.CallState.Ended
        else -> SignalCallManager.CallState.Ringing
    }
}
