package com.vayunmathur.communicate.data.signal.call

import android.content.Intent
import android.view.Surface
import com.vayunmathur.library.log.Log

/**
 * Outbound call controls & Surface bindings for [SignalCallManager] (split for file length).
 * Pure-Rust `communicate_rtc` implementation with zero RingRTC/libwebrtc dependencies.
 */
fun SignalCallManager.accept(callId: Long): Boolean {
    val call = synchronized(lock) {
        val current = activeCall
        if (current == null || current.callId != callId || current.isOutgoing) {
            null
        } else {
            current.accepted = true
            current.phase = SignalCallManager.CallState.Connected
            current
        }
    } ?: return false

    call.session?.setMuted(!call.audioEnabled)
    call.session?.setVideoEnabled(call.localVideoEnabled)
    call.session?.sendAccepted()
    assertOutgoingStatus(call)

    // Notify sibling devices that this device accepted the call so they stop ringing.
    val selfAci = localAci
    if (!selfAci.isNullOrBlank()) {
        sendSignaling(
            aci = selfAci,
            deviceId = null,
            message = SignalCallMessage.Hangup(
                callId = call.callId,
                type = SignalHangupType.ACCEPTED,
                deviceId = call.localDeviceId,
            ),
            urgent = true,
        )
    }
    signaling.onCallStateChanged(call.remoteAci, call.callId, SignalCallManager.CallState.Connected, call.videoOffered)
    return true
}

fun SignalCallManager.hangup(): Boolean {
    val call = synchronized(lock) { activeCall } ?: return false
    val hangupType = if (!call.isOutgoing && !call.accepted) {
        SignalHangupType.DECLINED
    } else {
        SignalHangupType.NORMAL
    }
    runCatching { call.session?.sendHangup(hangupType, call.localDeviceId) }
    sendSignaling(
        aci = call.remoteAci,
        deviceId = call.remoteDeviceId,
        message = SignalCallMessage.Hangup(
            callId = call.callId,
            type = hangupType,
            deviceId = call.localDeviceId,
        ),
        urgent = true,
    )
    concludeCall(call.callId, notifySignaling = true)
    return true
}

/** Turn our outgoing video on or off mid-call and notify peer over SCTP DataChannel. */
fun SignalCallManager.setVideoEnabled(enabled: Boolean): Boolean {
    val call = synchronized(lock) { activeCall } ?: return false
    call.localVideoEnabled = enabled
    call.session?.setVideoEnabled(enabled)
    assertOutgoingStatus(call)
    return true
}

/**
 * Share the screen instead of the camera via Android `MediaProjection` (`ScreenShareVideoSource`)
 * rendering directly into `VideoMediaEncoder`'s input Surface.
 */
fun SignalCallManager.setScreenShareEnabled(enabled: Boolean, permission: Intent?): Boolean {
    val call = synchronized(lock) { activeCall } ?: return false
    val session = call.session ?: return false
    val ok = session.setScreenShareEnabled(enabled, permission) {
        screenSharing = false
        assertOutgoingStatus(call)
    }
    if (enabled && !ok) return false
    screenSharing = enabled && ok
    assertOutgoingStatus(call)
    return ok
}

fun SignalCallManager.flipCamera() {
    val call = synchronized(lock) { activeCall } ?: return
    call.session?.flipCamera()
}

fun SignalCallManager.setAudioEnabled(enabled: Boolean): Boolean {
    val call = synchronized(lock) { activeCall } ?: return false
    call.audioEnabled = enabled
    call.session?.setMuted(!enabled)
    assertOutgoingStatus(call)
    return true
}

/** Attach or replace the local preview [Surface] directly on the pure-Rust video pipeline. */
fun SignalCallManager.attachLocalSurface(surface: Surface?, releaseOnDetach: Boolean = false) {
    val previous = synchronized(lock) {
        val old = localSurface
        localSurface = surface
        activeCall?.session?.attachLocalSurface(surface, releaseOnDetach = false)
        old
    }
    if (releaseOnDetach && previous != null && previous !== surface) {
        runCatching { previous.release() }
            .onFailure { Log.status(SignalCallManager.TAG, "local surface release failed", it) }
    }
}

/** Attach or replace the remote video decoder [Surface] directly on the pure-Rust video pipeline. */
fun SignalCallManager.attachRemoteSurface(surface: Surface?, releaseOnDetach: Boolean = false) {
    val previous = synchronized(lock) {
        val old = remoteSurface
        remoteSurface = surface
        activeCall?.session?.attachRemoteSurface(surface, releaseOnDetach = false)
        old
    }
    if (releaseOnDetach && previous != null && previous !== surface) {
        runCatching { previous.release() }
            .onFailure { Log.status(SignalCallManager.TAG, "remote surface release failed", it) }
    }
}
