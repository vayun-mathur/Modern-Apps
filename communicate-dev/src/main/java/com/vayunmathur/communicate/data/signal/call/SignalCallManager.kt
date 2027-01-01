package com.vayunmathur.communicate.data.signal.call

import android.content.Context
import android.view.Surface
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocketFactory

/**
 * Pure-Rust Signal 1:1 calling manager driven by `communicate_rtc` ([SignalCallSession]).
 *
 * Replaces RingRTC's `CallManager` for ALL Signal 1:1 audio/video/screen-share calls:
 *  - Outgoing offer fan-out (`deviceId = null`, `urgent = true`) with opaque `ConnectionParametersV4`
 *  - Incoming offer accept/decline/busy/hangup + sibling-device `HANGUP_ACCEPTED` on answer
 *  - Deterministic glare resolution when both peers call simultaneously
 *  - Trickle ICE (`CallMessage.IceUpdate`) with pre-session buffering
 *  - Pure-Rust TURN/TURNS relay with optional privacy mode ([alwaysRelayCalls])
 *  - SCTP DataChannel control messages (`Connected`, `Accepted`, `SenderStatus`, `Hangup`)
 *  - Camera2 + `MediaProjection` screen sharing via zero-copy [Surface]s
 *
 * Pure-Rust `communicate_rtc` implementation with zero RingRTC/libwebrtc dependencies.
 */
class SignalCallManager(
    internal val appContext: Context,
    internal val signaling: SignalCallSignaling,
    internal val sslSocketFactory: () -> SSLSocketFactory?,
) {
    /** The lifecycle phase of the current Signal 1:1 call. */
    enum class CallState { Ringing, Connecting, Connected, Ended }

    internal data class ActiveCall(
        val callId: Long,
        val remoteAci: String,
        val isOutgoing: Boolean,
        val localDeviceId: Int,
        @Volatile var remoteDeviceId: Int?,
        val videoOffered: Boolean,
        @Volatile var phase: CallState = CallState.Ringing,
        @Volatile var accepted: Boolean = false,
        @Volatile var audioEnabled: Boolean = true,
        @Volatile var localVideoEnabled: Boolean = videoOffered,
        @Volatile var session: SignalCallSession? = null,
        val pendingRemoteIce: MutableList<ByteArray> = mutableListOf(),
    )

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Single-threaded lane preserving strict signaling order (offer -> answer -> ICE -> hangup). */
    internal val signalingLane = Dispatchers.IO.limitedParallelism(1)
    internal val initialized = AtomicBoolean(false)
    internal val lock = Any()
    internal val random = SecureRandom()

    @Volatile
    internal var localAci: String? = null

    @Volatile
    internal var activeCall: ActiveCall? = null

    /** Privacy toggle: restrict ICE strictly to TURN/TURNS `typ relay` candidates. */
    @Volatile
    var alwaysRelayCalls: Boolean = false

    /** Test seam: bind pure-Rust sockets to `127.0.0.1` for deterministic loopback tests. */
    @Volatile
    var loopbackOnlyForTest: Boolean = false

    /** Tracked so mid-call toggles keep reporting screen-share status accurately. */
    @Volatile
    var screenSharing: Boolean = false

    @Volatile
    internal var localSurface: Surface? = null

    @Volatile
    internal var remoteSurface: Surface? = null

    /** Media type per active/recent call, exposed for state checks. */
    val callMediaTypes = ConcurrentHashMap<Long, SignalCallMediaType>()

    internal fun nextCallId(): Long {
        var id = random.nextLong() and Long.MAX_VALUE
        while (id == 0L) {
            id = random.nextLong() and Long.MAX_VALUE
        }
        return id
    }

    internal fun buildSessionListener(call: ActiveCall): SignalCallSession.Listener =
        object : SignalCallSession.Listener {
            override fun onLocalIceCandidates(candidates: List<ByteArray>) {
                val targetDevice = if (call.isOutgoing) call.remoteDeviceId else call.remoteDeviceId
                sendSignaling(
                    aci = call.remoteAci,
                    deviceId = targetDevice,
                    message = SignalCallMessage.Ice(call.callId, candidates),
                    urgent = false,
                )
            }

            override fun onTransportConnected() {
                if (activeCall?.callId != call.callId) return
                call.session?.sendConnected()
                if (call.accepted || (!call.isOutgoing && call.accepted)) {
                    assertOutgoingStatus(call)
                }
            }

            override fun onDataChannelOpen() {
                if (activeCall?.callId != call.callId) return
                call.session?.sendConnected()
                if (call.accepted) {
                    if (!call.isOutgoing) call.session?.sendAccepted()
                    assertOutgoingStatus(call)
                }
            }

            override fun onPeerConnected(callId: Long) {
                if (activeCall?.callId != callId) return
                if (call.accepted) {
                    assertOutgoingStatus(call)
                }
            }

            override fun onPeerAccepted(callId: Long) {
                if (activeCall?.callId != callId) return
                if (!call.accepted) {
                    call.accepted = true
                    call.phase = CallState.Connected
                    call.session?.setMuted(!call.audioEnabled)
                    call.session?.setVideoEnabled(call.localVideoEnabled)
                    assertOutgoingStatus(call)
                    signaling.onCallStateChanged(call.remoteAci, call.callId, CallState.Connected, call.videoOffered)
                }
            }

            override fun onPeerHangup(callId: Long, type: SignalHangupType, deviceId: Int) {
                if (activeCall?.callId != callId) return
                Log.status(TAG, "received DataChannel hangup ($type) from ${call.remoteAci}:$deviceId")
                concludeCall(callId, notifySignaling = true)
            }

            override fun onRemoteVideoEnabled(enabled: Boolean) {
                if (activeCall?.callId != call.callId) return
                signaling.onRemoteVideo(enabled)
            }

            override fun onRemoteScreenSharing(enabled: Boolean) {
                if (activeCall?.callId != call.callId) return
                signaling.onRemoteScreenShare(enabled)
            }
        }

    internal fun assertOutgoingStatus(call: ActiveCall) {
        call.session?.sendSenderStatus(
            videoEnabled = call.localVideoEnabled || screenSharing,
            screenSharing = screenSharing,
            audioEnabled = call.audioEnabled,
        )
    }

    internal fun sendSignaling(
        aci: String,
        deviceId: Int?,
        message: SignalCallMessage,
        urgent: Boolean,
    ) {
        scope.launch(signalingLane) {
            val ok = try {
                signaling.sendCallMessage(aci, deviceId, message, urgent)
            } catch (expected: Throwable) {
                Log.status(TAG, "call signaling send failed", expected)
                false
            }
            Log.status(
                TAG,
                "sent ${message::class.simpleName} callId=${message.callId} to $aci " +
                    "device=${deviceId ?: "all"} urgent=$urgent ok=$ok",
            )
        }
    }

    internal fun concludeCall(expectedCallId: Long?, notifySignaling: Boolean) {
        val ended: ActiveCall? = synchronized(lock) {
            val current = activeCall ?: return
            if (expectedCallId != null && current.callId != expectedCallId) return
            activeCall = null
            screenSharing = false
            callMediaTypes.remove(current.callId)
            current
        }
        if (ended == null) return
        runCatching { ended.session?.close() }
        ended.session = null
        if (notifySignaling) {
            signaling.onCallStateChanged(ended.remoteAci, 0L, CallState.Ended, false)
        }
    }

    internal fun flushPendingRemoteIce(call: ActiveCall, session: SignalCallSession) {
        val buffered: List<ByteArray> = synchronized(lock) {
            val copy = call.pendingRemoteIce.toList()
            call.pendingRemoteIce.clear()
            copy
        }
        buffered.forEach { session.addRemoteIceCandidate(it) }
    }

    internal companion object {
        internal const val TAG = "SignalCallManager"
        internal const val MAX_OFFER_AGE_SEC = 120L
    }
}
