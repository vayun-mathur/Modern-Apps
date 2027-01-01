package com.vayunmathur.communicate.data.signal.call

import com.vayunmathur.library.log.Log
import kotlinx.coroutines.launch

/**
 * Inbound call signaling handlers for [SignalCallManager] (split for file length).
 * Handles V4 offers, V4 answers, trickle ICE candidates, hangups, busy, and simultaneous-call glare.
 * Pure-Rust `communicate_rtc` implementation with zero RingRTC/libwebrtc dependencies.
 */
fun SignalCallManager.receivedOffer(
    callId: Long,
    senderAci: String,
    senderDeviceId: Int,
    localDeviceId: Int,
    opaque: ByteArray,
    messageAgeSec: Long,
    video: Boolean,
) {
    if (!initialized.get()) return
    if (messageAgeSec > SignalCallManager.MAX_OFFER_AGE_SEC) {
        Log.status(SignalCallManager.TAG, "dropping stale Signal offer callId=$callId age=${messageAgeSec}s")
        return
    }
    val mediaType = if (video) SignalCallMediaType.VIDEO_CALL else SignalCallMediaType.AUDIO_CALL
    var abortedGlareCall: SignalCallManager.ActiveCall? = null
    val decision = synchronized(lock) {
        val existing = activeCall
        when {
            existing == null -> {
                val incoming = SignalCallManager.ActiveCall(
                    callId = callId,
                    remoteAci = senderAci,
                    isOutgoing = false,
                    localDeviceId = localDeviceId,
                    remoteDeviceId = senderDeviceId,
                    videoOffered = video,
                    phase = SignalCallManager.CallState.Ringing,
                    accepted = false,
                    audioEnabled = true,
                    localVideoEnabled = video,
                )
                activeCall = incoming
                callMediaTypes[callId] = mediaType
                OfferDecision.Accept(incoming)
            }
            existing.isOutgoing &&
                existing.remoteAci.equals(senderAci, ignoreCase = true) &&
                !existing.accepted -> {
                val selfAci = localAci.orEmpty()
                if (remoteWinsGlare(selfAci, senderAci, existing.callId, callId)) {
                    abortedGlareCall = existing
                    callMediaTypes.remove(existing.callId)
                    val incoming = SignalCallManager.ActiveCall(
                        callId = callId,
                        remoteAci = senderAci,
                        isOutgoing = false,
                        localDeviceId = localDeviceId,
                        remoteDeviceId = senderDeviceId,
                        videoOffered = video,
                        phase = SignalCallManager.CallState.Ringing,
                        accepted = false,
                        audioEnabled = true,
                        localVideoEnabled = video,
                    )
                    activeCall = incoming
                    callMediaTypes[callId] = mediaType
                    OfferDecision.Accept(incoming)
                } else {
                    OfferDecision.IgnoreGlare
                }
            }
            else -> OfferDecision.SendBusy
        }
    }

    abortedGlareCall?.let { old ->
        Log.status(SignalCallManager.TAG, "glare lost to $senderAci; yielding outgoing callId=${old.callId}")
        runCatching { old.session?.close() }
    }

    when (decision) {
        OfferDecision.IgnoreGlare -> {
            Log.status(SignalCallManager.TAG, "glare won against $senderAci; ignoring remote offer $callId")
            return
        }
        OfferDecision.SendBusy -> {
            sendSignaling(
                aci = senderAci,
                deviceId = senderDeviceId,
                message = SignalCallMessage.Busy(callId),
                urgent = false,
            )
            return
        }
        is OfferDecision.Accept -> {
            val call = decision.call
            signaling.onCallStateChanged(senderAci, callId, SignalCallManager.CallState.Ringing, video)
            scope.launch {
                prepareIncomingSession(call, opaque)
            }
        }
    }
}

private sealed interface OfferDecision {
    data class Accept(val call: SignalCallManager.ActiveCall) : OfferDecision
    data object IgnoreGlare : OfferDecision
    data object SendBusy : OfferDecision
}

private suspend fun SignalCallManager.prepareIncomingSession(
    call: SignalCallManager.ActiveCall,
    offerOpaque: ByteArray,
) {
    val keys = signaling.identityKeys(call.remoteAci) ?: run {
        Log.status(SignalCallManager.TAG, "no identity keys for ${call.remoteAci}, cannot accept offer")
        concludeCall(call.callId, notifySignaling = true)
        return
    }
    val iceServers = try {
        if (loopbackOnlyForTest) emptyList() else signaling.iceServers()
    } catch (expected: Throwable) {
        Log.status(SignalCallManager.TAG, "could not fetch ICE servers for incoming call", expected)
        emptyList()
    }
    val session = SignalCallSession(
        appContext = appContext,
        callId = call.callId,
        iceServers = iceServers,
        useRelayOnly = alwaysRelayCalls,
        loopbackOnly = loopbackOnlyForTest,
        sslSocketFactoryProvider = sslSocketFactory,
        listener = buildSessionListener(call),
    )
    try {
        session.initialize(localSurface, remoteSurface)
        // Stay muted until user explicitly invokes accept(callId).
        session.setMuted(true)
        session.setVideoEnabled(false)
        synchronized(lock) {
            if (activeCall?.callId != call.callId) {
                session.close()
                return
            }
            call.session = session
        }
        val answerOpaque = session.acceptOfferCreateAnswerV4(
            offerOpaque = offerOpaque,
            localIdentityKey = keys.local,
            remoteIdentityKey = keys.remote,
        )
        sendSignaling(
            aci = call.remoteAci,
            deviceId = call.remoteDeviceId,
            message = SignalCallMessage.Answer(call.callId, answerOpaque),
            urgent = false,
        )
        flushPendingRemoteIce(call, session)
        if (call.accepted) {
            session.setMuted(!call.audioEnabled)
            session.setVideoEnabled(call.localVideoEnabled)
            session.sendAccepted()
            assertOutgoingStatus(call)
        }
    } catch (expected: Throwable) {
        Log.status(SignalCallManager.TAG, "incoming Signal V4 session setup failed", expected)
        runCatching { session.close() }
        concludeCall(call.callId, notifySignaling = true)
    }
}

fun SignalCallManager.receivedAnswer(
    callId: Long,
    senderAci: String,
    senderDeviceId: Int,
    opaque: ByteArray,
) {
    val call = synchronized(lock) {
        val current = activeCall
        if (current == null || current.callId != callId || !current.isOutgoing ||
            !current.remoteAci.equals(senderAci, ignoreCase = true)
        ) {
            return
        }
        val lockedDevice = current.remoteDeviceId
        if (lockedDevice != null && lockedDevice != senderDeviceId) {
            sendSignaling(
                aci = senderAci,
                deviceId = senderDeviceId,
                message = SignalCallMessage.Hangup(callId, SignalHangupType.ACCEPTED, lockedDevice),
                urgent = false,
            )
            return
        }
        current.remoteDeviceId = senderDeviceId
        current.phase = SignalCallManager.CallState.Connecting
        current
    }

    signaling.onCallStateChanged(senderAci, callId, SignalCallManager.CallState.Connecting, call.videoOffered)
    scope.launch {
        val keys = signaling.identityKeys(senderAci) ?: run {
            Log.status(SignalCallManager.TAG, "no identity keys for $senderAci on answer")
            concludeCall(callId, notifySignaling = true)
            return@launch
        }
        val session = call.session ?: run {
            Log.status(SignalCallManager.TAG, "no active SignalCallSession for answer callId=$callId")
            return@launch
        }
        val ok = runCatching {
            session.acceptAnswerV4(opaque, keys.local, keys.remote)
        }.getOrDefault(false)
        if (!ok) {
            Log.status(SignalCallManager.TAG, "acceptAnswerV4 failed for callId=$callId")
            concludeCall(callId, notifySignaling = true)
            return@launch
        }
        flushPendingRemoteIce(call, session)
    }
}

fun SignalCallManager.receivedIceCandidates(
    callId: Long,
    senderAci: String,
    senderDeviceId: Int,
    candidates: List<ByteArray>,
) {
    if (candidates.isEmpty()) return
    val sessionToFeed: SignalCallSession? = synchronized(lock) {
        val current = activeCall
        if (current == null || current.callId != callId ||
            !current.remoteAci.equals(senderAci, ignoreCase = true)
        ) {
            return
        }
        val targetDev = current.remoteDeviceId
        if (targetDev != null && targetDev != senderDeviceId) return
        val session = current.session
        if (session == null) {
            current.pendingRemoteIce.addAll(candidates)
            null
        } else {
            session
        }
    }
    sessionToFeed?.let { session ->
        candidates.forEach { session.addRemoteIceCandidate(it) }
    }
}

fun SignalCallManager.receivedHangup(
    callId: Long,
    senderAci: String,
    senderDeviceId: Int,
    type: SignalHangupType,
    deviceId: Int,
) {
    val matches = synchronized(lock) {
        val current = activeCall
        current != null && current.callId == callId &&
            (current.remoteAci.equals(senderAci, ignoreCase = true) ||
                localAci.equals(senderAci, ignoreCase = true))
    }
    if (!matches) return
    Log.status(
        SignalCallManager.TAG,
        "received Hangup($type) callId=$callId from $senderAci:$senderDeviceId originDevice=$deviceId",
    )
    concludeCall(callId, notifySignaling = true)
}

fun SignalCallManager.receivedBusy(callId: Long, senderAci: String, senderDeviceId: Int) {
    val matches = synchronized(lock) {
        val current = activeCall
        current != null && current.callId == callId && current.isOutgoing &&
            current.remoteAci.equals(senderAci, ignoreCase = true)
    }
    if (!matches) return
    Log.status(SignalCallManager.TAG, "received Busy callId=$callId from $senderAci:$senderDeviceId")
    concludeCall(callId, notifySignaling = true)
}
