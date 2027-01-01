package com.vayunmathur.communicate.data.signal

import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.call.CallCapabilities
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.communicate.data.call.InAppCallSystemBridge
import com.vayunmathur.communicate.data.call.WebRtcProcessClient
import com.vayunmathur.communicate.data.signal.call.SignalCallManager
import com.vayunmathur.communicate.data.signal.call.accept
import com.vayunmathur.communicate.data.signal.call.ensureInitialized
import com.vayunmathur.communicate.data.signal.call.hangup
import com.vayunmathur.communicate.data.signal.call.placeCall
import com.vayunmathur.communicate.data.signal.call.receivedAnswer
import com.vayunmathur.communicate.data.signal.call.receivedBusy
import com.vayunmathur.communicate.data.signal.call.receivedHangup
import com.vayunmathur.communicate.data.signal.call.receivedIceCandidates
import com.vayunmathur.communicate.data.signal.call.receivedOffer
import com.vayunmathur.communicate.data.signal.call.setAudioEnabled
import com.vayunmathur.communicate.data.signal.call.toSignalHangupType
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.launch
import org.whispersystems.signalservice.internal.push.SignalServiceProtos

/**
 * SignalClient 1:1 + group calling (split from SignalClient.kt for file length).
 *
 * Routes all RingRTC execution to the `:webrtc` worker process via [SignalRemoteCallBridge] when
 * [WebRtcProcessClient.useRemoteProcess] is true (Android ART or test Binder override), and uses
 * direct [SignalClient.callManager] / [SignalClient.groupCallManager] on host JVM tests.
 */
internal suspend fun SignalClient.handleCallMessage(
    cm: SignalServiceProtos.CallMessage,
    senderAci: String,
    senderDeviceId: Int,
    env: SignalProtocol.SignalEnvelope,
    timestamp: Long,
) {
    val localDeviceId = authData?.deviceId ?: PRIMARY_DEVICE_ID
    if (cm.hasDestinationDeviceId() && cm.destinationDeviceId != localDeviceId) return
    val localAci = authData?.aci?.takeIf { it.isNotEmpty() } ?: return
    val remote = WebRtcProcessClient.useRemoteProcess
    val manager = if (remote) null else callManager ?: run {
        Log.status(TAG, "RingRTC unavailable, dropping a call message from $senderAci")
        return
    }
    val initialized = if (remote) {
        SignalRemoteCallBridge.ensureInitialized(localAci)
    } else {
        manager?.ensureInitialized(localAci) == true
    }
    if (!initialized) return

    when {
        cm.hasOffer() -> handleCallOffer(cm, senderAci, senderDeviceId, env, timestamp, manager, localDeviceId)
        cm.hasAnswer() -> {
            val opaque = cm.answer.opaque.toByteArray()
            if (remote) {
                SignalRemoteCallBridge.receivedAnswer(cm.answer.id, senderAci, senderDeviceId, opaque)
            } else {
                manager?.receivedAnswer(cm.answer.id, senderAci, senderDeviceId, opaque)
            }
        }
        cm.iceUpdateCount > 0 -> {
            val callId = cm.iceUpdateList.first().id
            val candidates = cm.iceUpdateList.map { it.opaque.toByteArray() }
            if (remote) {
                SignalRemoteCallBridge.receivedIceCandidates(callId, senderAci, senderDeviceId, candidates)
            } else {
                manager?.receivedIceCandidates(callId, senderAci, senderDeviceId, candidates)
            }
        }
        cm.hasHangup() -> {
            val hangupType = cm.hangup.type.toSignalHangupType()
            if (remote) {
                SignalRemoteCallBridge.receivedHangup(
                    cm.hangup.id, senderAci, senderDeviceId, hangupType, cm.hangup.deviceId,
                )
            } else {
                manager?.receivedHangup(cm.hangup.id, senderAci, senderDeviceId, hangupType, cm.hangup.deviceId)
            }
            eventsMutable.emit(SignalEvent.CallEnded(callId = cm.hangup.id.toString(), reason = "hangup"))
        }
        cm.hasBusy() -> {
            if (remote) {
                SignalRemoteCallBridge.receivedBusy(cm.busy.id, senderAci, senderDeviceId)
            } else {
                manager?.receivedBusy(cm.busy.id, senderAci, senderDeviceId)
            }
            eventsMutable.emit(SignalEvent.CallEnded(callId = cm.busy.id.toString(), reason = "busy"))
        }
        cm.hasOpaque() -> Log.status(TAG, "ignoring an opaque call message (group calling not implemented)")
    }
}

private suspend fun SignalClient.handleCallOffer(
    cm: SignalServiceProtos.CallMessage,
    senderAci: String,
    senderDeviceId: Int,
    env: SignalProtocol.SignalEnvelope,
    timestamp: Long,
    manager: SignalCallManager?,
    localDeviceId: Int,
) {
    val offer = cm.offer
    val isVideo = offer.type == SignalServiceProtos.CallMessage.Offer.Type.OFFER_VIDEO_CALL
    val ageSec = ((env.serverTimestamp - env.timestamp).coerceAtLeast(0L)) / 1000
    Log.status(
        TAG,
        "inbound Offer callId=${offer.id} from $senderAci:$senderDeviceId " +
            "opaque=${offer.opaque.size()}B type=${offer.type} " +
            "hasDestinationDeviceId=${cm.hasDestinationDeviceId()} " +
            "destinationDeviceId=${cm.destinationDeviceId} ageSec=$ageSec urgent=${env.urgent}",
    )
    pendingIncomingCallAci = senderAci
    pendingIncomingCallId = offer.id
    eventsMutable.emit(
        SignalEvent.CallOffer(
            callId = offer.id.toString(),
            from = senderAci,
            callCreator = senderAci,
            isVideo = isVideo,
            peerName = displayNameFor(senderAci),
            timestamp = timestamp,
        ),
    )
    appContext?.let { ctx ->
        InAppCallSystemBridge.addIncoming(ctx, senderAci)
        runCatching { InAppCallSystemBridge.startForegroundService(ctx) }
    }
    val opaque = offer.opaque.toByteArray()
    if (WebRtcProcessClient.useRemoteProcess) {
        SignalRemoteCallBridge.receivedOffer(
            offer.id, senderAci, senderDeviceId, localDeviceId, opaque, ageSec, isVideo,
        )
    } else {
        manager?.receivedOffer(offer.id, senderAci, senderDeviceId, localDeviceId, opaque, ageSec, isVideo)
    }
}

internal suspend fun SignalClient.publishCallState(
    aci: String,
    state: SignalCallManager.CallState,
    isVideo: Boolean,
) {
    val current = InAppCallRegistry.state.value
    if (current.phase == InAppCallPhase.Idle && state != SignalCallManager.CallState.Ended) {
        InAppCallRegistry.bind(CommunicateLine.Signal, signalCallController, CallCapabilities.AudioAndVideo)
        InAppCallRegistry.videoController = signalVideoController
        InAppCallRegistry.onCallStarting(
            line = CommunicateLine.Signal,
            peerId = aci,
            peerName = displayNameFor(aci),
            isVideo = isVideo,
            incoming = pendingIncomingCallAci == aci,
            capabilities = CallCapabilities.AudioAndVideo,
        )
    }
    when (state) {
        SignalCallManager.CallState.Ringing -> InAppCallRegistry.onPhase(
            if (pendingIncomingCallAci == aci) InAppCallPhase.Incoming else InAppCallPhase.Outgoing,
        )
        SignalCallManager.CallState.Connecting -> InAppCallRegistry.onPhase(InAppCallPhase.Connecting)
        SignalCallManager.CallState.Connected -> InAppCallRegistry.onPhase(InAppCallPhase.Active)
        SignalCallManager.CallState.Ended -> {
            InAppCallRegistry.onEnded(null)
            pendingIncomingCallAci = null
        }
    }
}

internal suspend fun SignalClient.emitCallState(
    callId: Long,
    state: SignalCallManager.CallState,
    isVideo: Boolean,
) {
    val id = callId.toString()
    when (state) {
        SignalCallManager.CallState.Ringing ->
            eventsMutable.emit(SignalEvent.CallStateChanged(callId = id, phase = "ringing", isVideo = isVideo))
        SignalCallManager.CallState.Connecting ->
            eventsMutable.emit(SignalEvent.CallStateChanged(callId = id, phase = "connecting", isVideo = isVideo))
        SignalCallManager.CallState.Connected ->
            eventsMutable.emit(SignalEvent.CallStateChanged(callId = id, phase = "connected", isVideo = isVideo))
        SignalCallManager.CallState.Ended ->
            eventsMutable.emit(SignalEvent.CallEnded(callId = id, reason = "ended"))
    }
}

/** Place a 1:1 call; requires an established session with the peer's ACI. */
fun SignalClient.placeCall(conversationId: String, video: Boolean) {
    val localAci = authData?.aci?.takeIf { it.isNotEmpty() } ?: run {
        Log.status(TAG, "cannot call before registration")
        return
    }
    val remote = WebRtcProcessClient.useRemoteProcess
    val manager = if (remote) null else callManager ?: run {
        Log.status(TAG, "RingRTC unavailable, cannot place a call")
        return
    }
    scope.launch {
        val resolved = resolveDestinationAci(conversationId)
        if (resolved == null) {
            Log.status(TAG, "cannot call $conversationId: no Signal identity for it")
            eventsMutable.emit(SignalEvent.CallEnded(callId = "", reason = "not a Signal user"))
            return@launch
        }
        if (!ACI_REGEX.matches(resolved)) {
            Log.status(TAG, "cannot call $resolved: calling needs an ACI, which arrives with their first message")
            eventsMutable.emit(SignalEvent.CallEnded(callId = "", reason = "cannot call this contact yet"))
            return@launch
        }
        val e = e2e
        if (e == null || (!e.hasSession(resolved, PRIMARY_DEVICE_ID) && !establishSession(e, resolved))) {
            Log.status(TAG, "no session with $resolved, cannot place a call")
            eventsMutable.emit(SignalEvent.CallEnded(callId = "", reason = "no session"))
            return@launch
        }
        val localDeviceId = authData?.deviceId ?: PRIMARY_DEVICE_ID
        if (remote) {
            SignalRemoteCallBridge.placeCall(localAci, localDeviceId, resolved, video)
        } else {
            manager?.placeCall(localAci, localDeviceId, resolved, video)
        }
        appContext?.let { ctx -> InAppCallSystemBridge.addOutgoing(ctx, resolved) }
    }
}

fun SignalClient.acceptCall(callId: String): Boolean {
    val id = callId.toLongOrNull() ?: return false
    return if (WebRtcProcessClient.useRemoteProcess) {
        SignalRemoteCallBridge.accept(id)
    } else {
        callManager?.accept(id) ?: false
    }
}

suspend fun SignalClient.rejectCall(callId: String): Boolean {
    val ok = if (WebRtcProcessClient.useRemoteProcess) {
        SignalRemoteCallBridge.hangup()
    } else {
        callManager?.hangup() ?: false
    }
    if (!ok) eventsMutable.emit(SignalEvent.CallEnded(callId = callId, reason = "rejected"))
    return true
}

fun SignalClient.endCall(): Boolean =
    if (WebRtcProcessClient.useRemoteProcess) SignalRemoteCallBridge.hangup() else callManager?.hangup() ?: false

fun SignalClient.setCallAudioEnabled(enabled: Boolean): Boolean =
    if (WebRtcProcessClient.useRemoteProcess) {
        SignalRemoteCallBridge.setAudioEnabled(enabled)
    } else {
        callManager?.setAudioEnabled(enabled) ?: false
    }

/** Start or join the group call for [conversationId]. */
suspend fun SignalClient.placeGroupCall(conversationId: String): Boolean {
    if (!SignalProtocol.isGroupConversation(conversationId)) return false
    val remote = WebRtcProcessClient.useRemoteProcess
    val localAci = authData?.aci?.takeIf { it.isNotEmpty() }
    val manager = if (remote) null else groupCallManager ?: run {
        Log.status(TAG, "RingRTC unavailable, cannot place a group call")
        return false
    }
    if (remote && localAci == null) return false
    val conversation = try { db?.conversationDao()?.getConversation(conversationId) } catch (_: Exception) { null }
    val masterKey = conversation?.groupMasterKey ?: run {
        Log.status(TAG, "no master key for $conversationId, cannot place a group call")
        return false
    }
    refreshGroup(conversationId)
    val groupIdentifier = SignalGroups.groupIdentifierBytes(masterKey) ?: return false

    InAppCallRegistry.bind(CommunicateLine.Signal, signalCallController, CallCapabilities.AudioAndVideo)
    InAppCallRegistry.videoController = signalVideoController
    InAppCallRegistry.onCallStarting(
        line = CommunicateLine.Signal,
        peerId = conversationId,
        peerName = conversation.name ?: conversationId,
        isVideo = false,
        incoming = false,
        capabilities = CallCapabilities.AudioAndVideo,
    )
    val connected = if (remote) {
        SignalRemoteCallBridge.groupConnect(localAci!!, groupIdentifier)
    } else {
        manager?.connect(groupIdentifier) ?: false
    }
    if (!connected) {
        InAppCallRegistry.onEnded("could not start the group call")
        return false
    }
    if (remote) SignalRemoteCallBridge.groupJoin() else manager?.join()
    appContext?.let { ctx -> InAppCallSystemBridge.addOutgoing(ctx, conversationId) }
    return true
}
