package com.vayunmathur.communicate.data.signal.call

import com.vayunmathur.communicate.data.call.CommunicateRtcNative
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.launch

/**
 * Call initialization and outgoing call setup for [SignalCallManager] (split for file length).
 * Pure-Rust `communicate_rtc` implementation with zero RingRTC/libwebrtc dependencies.
 */
fun SignalCallManager.ensureInitialized(localAci: String): Boolean {
    if (localAci.isBlank()) return false
    this.localAci = localAci
    return try {
        CommunicateRtcNative.ensureLoaded()
        initialized.set(true)
        true
    } catch (expected: Throwable) {
        initialized.set(false)
        Log.error(SignalCallManager.TAG, "communicate_rtc initialization failed", expected)
        false
    }
}

fun SignalCallManager.placeCall(
    localAci: String,
    localDeviceId: Int,
    remoteAci: String,
    video: Boolean,
): Boolean {
    if (!ensureInitialized(localAci)) return false
    val callId = nextCallId()
    val mediaType = if (video) SignalCallMediaType.VIDEO_CALL else SignalCallMediaType.AUDIO_CALL
    val call = SignalCallManager.ActiveCall(
        callId = callId,
        remoteAci = remoteAci,
        isOutgoing = true,
        localDeviceId = localDeviceId,
        remoteDeviceId = null,
        videoOffered = video,
        phase = SignalCallManager.CallState.Ringing,
        accepted = false,
        audioEnabled = true,
        localVideoEnabled = video,
    )
    val installed = synchronized(lock) {
        if (activeCall != null) {
            false
        } else {
            activeCall = call
            callMediaTypes[callId] = mediaType
            true
        }
    }
    if (!installed) {
        Log.status(SignalCallManager.TAG, "cannot place call to $remoteAci: another call is already active")
        return false
    }

    signaling.onCallStateChanged(remoteAci, callId, SignalCallManager.CallState.Ringing, video)
    scope.launch {
        startOutgoingSession(call)
    }
    return true
}

private suspend fun SignalCallManager.startOutgoingSession(call: SignalCallManager.ActiveCall) {
    val iceServers = try {
        if (loopbackOnlyForTest) emptyList() else signaling.iceServers()
    } catch (expected: Throwable) {
        Log.status(SignalCallManager.TAG, "could not fetch ICE servers for outgoing call", expected)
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
        // Mute outgoing media until callee accepts so ringback stays clean.
        session.setMuted(true)
        session.setVideoEnabled(false)
        synchronized(lock) {
            if (activeCall?.callId != call.callId) {
                session.close()
                return
            }
            call.session = session
        }
        val offerOpaque = session.createOfferV4()
        // Fan-out offer to all of peer's devices (broadcast: deviceId = null, urgent = true).
        sendSignaling(
            aci = call.remoteAci,
            deviceId = null,
            message = SignalCallMessage.Offer(
                callId = call.callId,
                opaque = offerOpaque,
                video = call.videoOffered,
            ),
            urgent = true,
        )
        flushPendingRemoteIce(call, session)
    } catch (expected: Throwable) {
        Log.status(SignalCallManager.TAG, "outgoing Signal V4 session setup failed", expected)
        runCatching { session.close() }
        concludeCall(call.callId, notifySignaling = true)
    }
}
