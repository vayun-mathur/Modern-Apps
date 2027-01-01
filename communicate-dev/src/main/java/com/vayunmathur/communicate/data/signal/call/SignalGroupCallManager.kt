package com.vayunmathur.communicate.data.signal.call

import android.content.Context
import androidx.core.util.size
import com.vayunmathur.communicate.data.call.WebRtcInit
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import org.signal.ringrtc.CallId
import org.signal.ringrtc.CallManager
import org.signal.ringrtc.CallSummary
import org.signal.ringrtc.CameraControl
import org.signal.ringrtc.GroupCall
import org.signal.ringrtc.HttpHeader
import org.signal.ringrtc.NetworkRoute
import org.signal.ringrtc.Remote
import org.webrtc.CapturerObserver
import org.webrtc.EglBase
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocketFactory
import org.signal.ringrtc.Log as RingRtcLog

/**
 * A Signal group call, via RingRTC's SFU client (Phase D pending).
 *
 * Self-contained RingRTC group host: 1:1 Signal calling now runs exclusively on pure-Rust
 * `communicate_rtc`, so `libringrtc.so` is lazily loaded ONLY if a Signal Group SFU call starts.
 */
class SignalGroupCallManager(
    private val appContext: Context,
    private val callManager: CallManager,
    @Suppress("UNUSED_PARAMETER") private val eglBase: EglBase,
    private val signaling: Signaling,
) : GroupCall.Observer {

    /** What the group call needs from the app, and what it reports back. */
    interface Signaling {
        /** A fresh membership proof for [groupId], or null if one cannot be obtained. */
        suspend fun membershipProof(groupId: ByteArray): ByteArray?

        /** The group's members, as ACI/ciphertext pairs. */
        suspend fun groupMembers(groupId: ByteArray): List<Pair<UUID, ByteArray>>

        fun onGroupCallStateChanged(groupId: ByteArray, joined: Boolean, participants: Int)

        fun onGroupCallEnded(groupId: ByteArray, reason: String?)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var groupCall: GroupCall? = null
    @Volatile private var groupId: ByteArray? = null

    val localVideoSink = GroupSwappableVideoSink()

    /** True while a group call object exists, whether or not we have joined the media session. */
    val isActive: Boolean get() = groupCall != null

    /**
     * Create and connect a group call. [join] happens separately so the UI can show who is already on the call
     * before committing to being seen and heard.
     */
    fun connect(groupIdentifier: ByteArray): Boolean {
        if (groupCall != null) {
            Log.status(TAG, "a group call is already active")
            return false
        }
        return try {
            val call = callManager.createGroupCall(
                groupIdentifier,
                SFU_URL,
                ByteArray(0),
                AUDIO_LEVEL_INTERVAL_MS,
                null,
                org.signal.ringrtc.AudioConfig(),
                null,
                this,
            ) ?: return false
            groupCall = call
            groupId = groupIdentifier
            call.connect()
            Log.status(TAG, "connecting to the group call for ${groupIdentifier.toHex()}")
            true
        } catch (expected: Throwable) {
            Log.status(TAG, "could not create the group call", expected)
            groupCall = null
            groupId = null
            false
        }
    }

    /** Join the media session, so we can be heard. */
    fun join() {
        val call = groupCall ?: return
        try {
            call.setOutgoingVideoSource(localVideoSink, GroupNoCameraControl)
            call.join()
        } catch (expected: Throwable) {
            Log.status(TAG, "could not join the group call", expected)
        }
    }

    fun leave() {
        val call = groupCall ?: return
        try {
            runCatching { call.leave() }.onFailure {
                Log.status(TAG, "could not leave the group call", it)
            }
            runCatching { call.disconnect() }.onFailure {
                Log.status(TAG, "could not disconnect the group call", it)
            }
        } finally {
            groupCall = null
            groupId = null
            localVideoSink.attach(null)
            scope.coroutineContext.cancelChildren()
        }
    }

    fun setAudioMuted(muted: Boolean) {
        try {
            groupCall?.setOutgoingAudioMuted(muted)
        } catch (expected: Throwable) {
            Log.status(TAG, "could not change the group call mute state", expected)
        }
    }

    fun setVideoMuted(muted: Boolean, isScreenShare: Boolean = false) {
        try {
            groupCall?.setOutgoingVideoMuted(muted, isScreenShare)
        } catch (expected: Throwable) {
            Log.status(TAG, "could not change the group call video state", expected)
        }
    }

    // -- GroupCall.Observer --

    override fun requestMembershipProof(groupCall: GroupCall) {
        val id = groupId ?: return
        scope.launch {
            val proof = signaling.membershipProof(id)
            if (proof == null) {
                Log.status(TAG, "no membership proof; the SFU will refuse this call")
                return@launch
            }
            try {
                groupCall.setMembershipProof(proof)
            } catch (expected: Throwable) {
                Log.status(TAG, "could not set the membership proof", expected)
            }
        }
    }

    override fun requestGroupMembers(groupCall: GroupCall) {
        val id = groupId ?: return
        scope.launch {
            val members = signaling.groupMembers(id)
            if (members.isEmpty()) {
                Log.status(TAG, "no group members; participants cannot be identified")
                return@launch
            }
            try {
                groupCall.setGroupMembers(
                    members.map { (uuid, ciphertext) -> GroupCall.GroupMemberInfo(uuid, ciphertext) },
                )
            } catch (expected: Throwable) {
                Log.status(TAG, "could not set the group members", expected)
            }
        }
    }

    override fun onLocalDeviceStateChanged(groupCall: GroupCall) {
        val id = groupId ?: return
        val state = try { groupCall.localDeviceState } catch (_: Throwable) { null }
        val joined = state?.joinState == GroupCall.JoinState.JOINED
        val participants = try { groupCall.remoteDeviceStates?.size ?: 0 } catch (_: Throwable) { 0 }
        Log.status(TAG, "group call state: joinState=${state?.joinState} participants=$participants")
        signaling.onGroupCallStateChanged(id, joined, participants)
    }

    override fun onRemoteDeviceStatesChanged(groupCall: GroupCall) {
        val id = groupId ?: return
        val participants = try { groupCall.remoteDeviceStates?.size ?: 0 } catch (_: Throwable) { 0 }
        val joined = try {
            groupCall.localDeviceState?.joinState == GroupCall.JoinState.JOINED
        } catch (_: Throwable) {
            false
        }
        signaling.onGroupCallStateChanged(id, joined, participants)
    }

    override fun onPeekChanged(groupCall: GroupCall) {
        val peek = try { groupCall.peekInfo } catch (_: Throwable) { null }
        Log.status(TAG, "group call peek: devices=${peek?.deviceCount} creator=${peek?.creator}")
    }

    override fun onEnded(
        groupCall: GroupCall,
        reason: CallManager.CallEndReason,
        summary: CallSummary,
    ) {
        val id = groupId
        Log.status(TAG, "group call ended: $reason")
        this.groupCall = null
        this.groupId = null
        localVideoSink.attach(null)
        scope.coroutineContext.cancelChildren()
        if (id != null) signaling.onGroupCallEnded(id, reason.name)
    }

    override fun onAudioLevels(groupCall: GroupCall) = Unit
    override fun onSpeakingNotification(groupCall: GroupCall, event: GroupCall.SpeechEvent?) = Unit
    override fun onLowBandwidthForVideo(groupCall: GroupCall, recovered: Boolean) = Unit
    override fun onReactions(groupCall: GroupCall, reactions: List<GroupCall.Reaction>?) = Unit
    override fun onRaisedHands(groupCall: GroupCall, raisedHands: List<Long>?) = Unit
    override fun onRemoteMuteRequest(groupCall: GroupCall, sourceDemuxId: Long) = Unit
    override fun onObservedRemoteMute(groupCall: GroupCall, sourceDemuxId: Long, targetDemuxId: Long) = Unit

    private fun ByteArray.toHex(): String =
        take(HEX_PREFIX_BYTES).joinToString("") { "%02x".format(it) }

    class GroupSwappableVideoSink : VideoSink {
        @Volatile
        private var delegate: VideoSink? = null

        fun attach(sink: VideoSink?) {
            delegate = sink
        }

        override fun onFrame(frame: VideoFrame?) {
            delegate?.onFrame(frame)
        }
    }

    private object GroupNoCameraControl : CameraControl {
        override fun hasCapturer(): Boolean = false
        override fun initCapturer(observer: CapturerObserver) = Unit
        override fun setEnabled(enable: Boolean) = Unit
        override fun flip() = Unit
        override fun setOrientation(orientation: Int?) = Unit
    }

    private class GroupRingRtcLogger : RingRtcLog.Logger {
        override fun v(tag: String?, message: String?, t: Throwable?) = Log.debug(tag ?: TAG, message ?: "", t)
        override fun d(tag: String?, message: String?, t: Throwable?) = Log.debug(tag ?: TAG, message ?: "", t)
        override fun i(tag: String?, message: String?, t: Throwable?) = Log.status(tag ?: TAG, message ?: "", t)
        override fun w(tag: String?, message: String?, t: Throwable?) = Log.status(tag ?: TAG, message ?: "", t)
        override fun e(tag: String?, message: String?, t: Throwable?) = Log.error(tag ?: TAG, message ?: "", t)
    }

    private class GroupOnlyObserver(
        private val sslSocketFactory: () -> SSLSocketFactory?,
    ) : CallManager.Observer {
        private val httpScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        @Volatile var manager: CallManager? = null

        override fun onStartCall(r: Remote?, id: CallId?, o: Boolean?, t: CallManager.CallMediaType?) = Unit
        override fun onCallEvent(r: Remote?, e: CallManager.CallEvent?) = Unit
        override fun onCallEnded(r: Remote?, reason: CallManager.CallEndReason, s: CallSummary) = Unit
        override fun onCallConcluded(r: Remote?) = Unit
        override fun onNetworkRouteChanged(r: Remote?, route: NetworkRoute?) = Unit
        override fun onAudioLevels(r: Remote?, c: Int, rx: Int) = Unit
        override fun onLowBandwidthForVideo(r: Remote?, rec: Boolean) = Unit
        override fun onSendOffer(id: CallId?, r: Remote?, d: Int?, b: Boolean?, o: ByteArray, t: CallManager.CallMediaType?) = Unit
        override fun onSendAnswer(id: CallId?, r: Remote?, d: Int?, b: Boolean?, o: ByteArray) = Unit
        override fun onSendIceCandidates(id: CallId?, r: Remote?, d: Int?, b: Boolean?, c: List<ByteArray>?) = Unit
        override fun onSendHangup(id: CallId?, r: Remote?, d: Int?, b: Boolean?, t: CallManager.HangupType?, dev: Int?) = Unit
        override fun onSendBusy(id: CallId?, r: Remote?, d: Int?, b: Boolean?) = Unit
        override fun onSendCallMessage(u: UUID, m: ByteArray, urg: CallManager.CallMessageUrgency) = Unit
        override fun onSendCallMessageToGroup(g: ByteArray, m: ByteArray, urg: CallManager.CallMessageUrgency, o: List<UUID>) = Unit
        override fun onSendCallMessageToAdhocGroup(m: ByteArray, urg: CallManager.CallMessageUrgency, e: Instant, r: Map<UUID, ByteArray>) = Unit
        override fun onGroupCallRingUpdate(g: ByteArray, id: Long, s: UUID, u: CallManager.RingUpdate?) = Unit

        override fun onSendHttpRequest(
            requestId: Long,
            url: String,
            method: CallManager.HttpMethod,
            headers: List<HttpHeader>?,
            body: ByteArray?,
        ) {
            val mgr = manager ?: return
            httpScope.launch {
                try {
                    val resp = NetworkClient.execute(
                        url,
                        method = method.name,
                        headers = headers?.associate { it.name to it.value }.orEmpty(),
                        body = body,
                        sslSocketFactory = sslSocketFactory(),
                    )
                    mgr.receivedHttpResponse(requestId, resp.status, resp.bytes)
                } catch (expected: kotlinx.coroutines.CancellationException) {
                    throw expected
                } catch (expected: Throwable) {
                    Log.status(TAG, "RingRTC group HTTP request failed", expected)
                    runCatching { mgr.httpRequestFailed(requestId) }
                }
            }
        }
    }

    companion object {
        private const val TAG = "SignalGroupCall"
        private const val AUDIO_LEVEL_INTERVAL_MS = 200
        private const val SFU_URL = "https://sfu.voip.signal.org"
        private const val HEX_PREFIX_BYTES = 8
        private val ringRtcInitialized = AtomicBoolean(false)

        /** Lazily initialize RingRTC solely for Signal Group SFU calls (Phase D pending). */
        fun create(
            appContext: Context,
            localAci: String,
            sslSocketFactory: () -> SSLSocketFactory?,
            signaling: Signaling,
        ): SignalGroupCallManager? = try {
            if (ringRtcInitialized.compareAndSet(false, true)) {
                WebRtcInit.ensureInitialized(appContext)
                CallManager.initialize(appContext, GroupRingRtcLogger(), emptyMap())
            }
            val observer = GroupOnlyObserver(sslSocketFactory)
            val mgr = CallManager.createCallManager(observer) ?: return null
            observer.manager = mgr
            mgr.setSelfUuid(UUID.fromString(localAci))
            val egl = EglBase.create()
            SignalGroupCallManager(appContext, mgr, egl, signaling)
        } catch (expected: Throwable) {
            ringRtcInitialized.set(false)
            Log.status(TAG, "RingRTC group-call init unavailable", expected)
            null
        }
    }
}
