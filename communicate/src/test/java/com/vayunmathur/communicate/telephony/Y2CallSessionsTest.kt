package com.vayunmathur.communicate.telephony

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.call.CallCapabilities
import com.vayunmathur.communicate.data.call.IceServerSpec
import com.vayunmathur.communicate.data.call.InAppCallConnectionBridge
import com.vayunmathur.communicate.data.call.InAppCallController
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.communicate.data.call.InAppCallVideoController
import com.vayunmathur.communicate.data.call.WebRtcInit
import com.vayunmathur.communicate.data.googlevoice.call.WebRtcAudioSession
import com.vayunmathur.communicate.data.signal.call.IdentityKeyPairBytes
import com.vayunmathur.communicate.data.signal.call.SignalCallManager
import com.vayunmathur.communicate.data.signal.call.SignalCallMediaType
import com.vayunmathur.communicate.data.signal.call.SignalCallMessage
import com.vayunmathur.communicate.data.signal.call.SignalCallSignaling
import com.vayunmathur.communicate.data.signal.call.SignalCamera
import com.vayunmathur.communicate.data.signal.call.SignalGroupCallManager
import com.vayunmathur.communicate.data.signal.call.SignalHangupType
import com.vayunmathur.communicate.data.signal.call.SignalRemote
import com.vayunmathur.communicate.data.signal.call.accept
import com.vayunmathur.communicate.data.signal.call.ensureInitialized
import com.vayunmathur.communicate.data.signal.call.flipCamera
import com.vayunmathur.communicate.data.signal.call.hangup
import com.vayunmathur.communicate.data.signal.call.isVideo
import com.vayunmathur.communicate.data.signal.call.placeCall
import com.vayunmathur.communicate.data.signal.call.receivedAnswer
import com.vayunmathur.communicate.data.signal.call.receivedBusy
import com.vayunmathur.communicate.data.signal.call.receivedHangup
import com.vayunmathur.communicate.data.signal.call.receivedIceCandidates
import com.vayunmathur.communicate.data.signal.call.receivedOffer
import com.vayunmathur.communicate.data.signal.call.remoteWinsGlare
import com.vayunmathur.communicate.data.signal.call.setAudioEnabled
import com.vayunmathur.communicate.data.signal.call.setScreenShareEnabled
import com.vayunmathur.communicate.data.signal.call.setVideoEnabled
import com.vayunmathur.communicate.data.whatsapp.WhatsAppEvent
import com.vayunmathur.communicate.data.whatsapp.WhatsAppProtocol
import com.vayunmathur.communicate.data.whatsapp.call.WhatsAppCallManager
import com.vayunmathur.communicate.data.whatsapp.call.WhatsAppCallPhase
import com.vayunmathur.communicate.data.whatsapp.call.WhatsAppCallSession
import com.vayunmathur.communicate.data.whatsapp.call.WhatsAppCallSignaling
import com.vayunmathur.communicate.data.whatsapp.call.WhatsAppVideoCallSession
import com.vayunmathur.communicate.data.whatsapp.padMessage
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Y2 wave-1: call sessions / managers that wrap WebRTC + RingRTC natives.
 *
 * Everything reachable without native init is asserted for real: session
 * pre-init guards and state holders, offer-constraint shapes, call-manager
 * place/answer/reject/hangup transitions against fake bridges, RingRTC
 * observer dispatch against a fake signaling seam, group-call early returns,
 * camera/capturer selection on a camera-less (Robolectric) device, and the
 * shared [InAppCallRegistry] driven by fake controllers.
 *
 * Truly native-bound (documented in the wave report, only guard paths run
 * here): `PeerConnectionFactory` creation / SDP offer-answer once
 * `initialize()` succeeds, RingRTC `CallManager.createCallManager`, EGL
 * rendering, and real camera capture.
 */
@RunWith(RobolectricTestRunner::class)
class Y2CallSessionsTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun awaitUntil(timeoutMs: Long = 10_000, what: String = "condition", cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return
            Thread.sleep(25)
        }
        assertTrue(cond(), "$what not met within ${timeoutMs}ms")
    }

    // ---------------------------------------------------------------- fakes

    private class FakeWaBridge : WhatsAppCallManager.Bridge {
        private val ids = AtomicInteger(0)
        override val ownJid: String = "me@s.whatsapp.net"
        val sent = Collections.synchronizedList(mutableListOf<WhatsAppProtocol.Node>())
        val events = Collections.synchronizedList(mutableListOf<WhatsAppEvent>())
        @Volatile var decryptResult: ByteArray? = null
        @Volatile var sendResult: Boolean = true
        override fun newId(): String = "id-${ids.incrementAndGet()}"
        override suspend fun sendCallStanza(node: WhatsAppProtocol.Node): Boolean {
            sent.add(node); return sendResult
        }
        override suspend fun encryptCallKey(
            toJid: String, paddedCallKey: ByteArray,
        ): List<WhatsAppProtocol.ParticipantEnc> =
            listOf(WhatsAppProtocol.ParticipantEnc("dev@s.whatsapp.net", "msg", byteArrayOf(3)))
        override suspend fun decryptCallKey(senderJid: String, encType: String, ciphertext: ByteArray): ByteArray? =
            decryptResult
        override fun emit(event: WhatsAppEvent) { events.add(event) }
        override fun resolveName(jid: String): String = "Peer"
    }

    private data class SentSignal(val aci: String, val deviceId: Int?, val message: SignalCallMessage, val urgent: Boolean)
    private data class SignalStateEvent(val aci: String, val callId: Long, val state: SignalCallManager.CallState, val isVideo: Boolean)

    private class FakeSignalSignaling : SignalCallSignaling {
        val sent = Collections.synchronizedList(mutableListOf<SentSignal>())
        val states = Collections.synchronizedList(mutableListOf<SignalStateEvent>())
        val remoteVideo = Collections.synchronizedList(mutableListOf<Boolean>())
        val remoteShare = Collections.synchronizedList(mutableListOf<Boolean>())
        @Volatile var sendResult: Boolean = true
        override suspend fun sendCallMessage(aci: String, deviceId: Int?, message: SignalCallMessage, urgent: Boolean): Boolean {
            sent.add(SentSignal(aci, deviceId, message, urgent)); return sendResult
        }
        override suspend fun identityKeys(aci: String): IdentityKeyPairBytes =
            IdentityKeyPairBytes(ByteArray(33) { 1 }, ByteArray(33) { 2 })
        override fun onRemoteVideo(enabled: Boolean) { remoteVideo.add(enabled) }
        override fun onRemoteScreenShare(enabled: Boolean) { remoteShare.add(enabled) }
        override suspend fun iceServers(): List<IceServerSpec> = emptyList()
        override fun onCallStateChanged(aci: String, callId: Long, state: SignalCallManager.CallState, isVideo: Boolean) {
            states.add(SignalStateEvent(aci, callId, state, isVideo))
        }
    }

    private class FakeVideoController : InAppCallVideoController {
        val calls = Collections.synchronizedList(mutableListOf<String>())
        override fun setVideoEnabled(enabled: Boolean) { calls.add("video=$enabled") }
        override fun flipCamera() { calls.add("flip") }
        override fun setScreenShareEnabled(enabled: Boolean, permission: Intent?) {
            calls.add("share=$enabled perm=${permission != null}")
        }
    }

    private class FakeConnectionBridge : InAppCallConnectionBridge {
        @Volatile var active = 0
        @Volatile var ended = 0
        override fun onCallActive() { active++ }
        override fun onCallEnded() { ended++ }
    }

    private class FakeController : InAppCallController {
        val calls = Collections.synchronizedList(mutableListOf<String>())
        override fun answer() { calls.add("answer") }
        override fun reject() { calls.add("reject") }
        override fun hangup() { calls.add("hangup") }
        override fun setMuted(muted: Boolean) { calls.add("muted=$muted") }
        override fun setSpeaker(on: Boolean) { calls.add("speaker=$on") }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> allocate(cls: Class<T>): T {
        val field = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null) as sun.misc.Unsafe
        return unsafe.allocateInstance(cls) as T
    }

    @BeforeTest
    fun setUp() {
        resetRegistry()
        resetWhatsAppManager()
    }

    private fun resetRegistry() {
        InAppCallRegistry.onEnded("reset")
        InAppCallRegistry.clearEnded()
        InAppCallRegistry.videoController = null
        InAppCallRegistry.dtmfController = null
        InAppCallRegistry.holdController = null
        InAppCallRegistry.connection = null
    }

    private fun resetWhatsAppManager() {
        // End whatever a previous test left live, then clear the terminal state.
        runCatching { WhatsAppCallManager.hangup("reset") }
        awaitUntil(5_000, "whatsapp manager settles") {
            val p = WhatsAppCallManager.state.value.phase
            p == WhatsAppCallPhase.Ended || p == WhatsAppCallPhase.Idle
        }
        WhatsAppCallManager.clearEnded()
    }

    // ------------------------------------------------- WebRtcInit guard

    @Test
    fun webRtcInitLoadsPureRustCommunicateRtcIdempotently() {
        WebRtcInit.ensureInitialized(ctx)
        assertTrue(WebRtcInit.isInitialized())
        WebRtcInit.ensureInitialized(ctx)
        assertTrue(WebRtcInit.isInitialized())
    }

    // ------------------------------------------- WhatsAppCallSession (audio)

    @Test
    fun whatsAppSessionPreInitGuardsAndStateHolders() = runBlocking {
        val session = WhatsAppCallSession(ctx)
        assertFalse(session.enableVideo)
        assertFalse(session.isConnected())
        // Every media op before initialize() fails with the explicit guard.
        assertFailsWith<IllegalStateException> { session.createOffer() }
        assertFailsWith<IllegalStateException> { session.createAnswer("v=0 offer") }
        assertFailsWith<IllegalStateException> { session.setRemoteAnswer("v=0 answer") }
        // No-session ops are safe no-ops.
        session.setMuted(true)
        session.setMuted(false)
        session.addRemoteCandidate("candidate:1 1 udp 1 127.0.0.1 9 typ host")
        assertTrue(session.pollLocalIceCandidates().isEmpty())
        session.close()
        session.close() // idempotent
    }

    @Test
    fun whatsAppSessionSpeakerRoutesThroughAudioManager() {
        val session = WhatsAppCallSession(ctx)
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        session.setSpeaker(true)
        assertTrue(am.isSpeakerphoneOn)
        session.setSpeaker(false)
        assertFalse(am.isSpeakerphoneOn)
        session.close()
    }

    // ------------------------------------------- WhatsAppVideoCallSession

    @Test
    fun whatsAppVideoSessionConstraintsAndNoCapturerOps() = runBlocking {
        val session = WhatsAppVideoCallSession(ctx)
        assertTrue(session.enableVideo)
        // Inherited guards still fire before init.
        assertFailsWith<IllegalStateException> { session.setRemoteAnswer("v=0 answer") }
        // Surface / camera ops before init are safe no-ops.
        session.attachSurfaces(null, null)
        session.switchCamera()
        session.setVideoEnabled(true)
        session.setVideoEnabled(false)
        assertFalse(session.requestRemoteKeyframe())
        assertEquals(-1L, session.egressBitrateBps())
        session.close()
        session.close()
    }

    @Test
    fun whatsAppVideoOfferConstraintsRequestVideo() {
        val session = WhatsAppVideoCallSession(ctx)
        assertTrue(session.enableVideo)
        session.setVideoEnabled(true) // no active camera yet: no-op, must not throw
        session.close()
    }

    // ------------------------------------------------ WebRtcAudioSession (GV)

    @Test
    fun webRtcAudioSessionPreInitGuardsAndStateHolders() = runBlocking {
        val session = WebRtcAudioSession(ctx)
        assertFailsWith<IllegalStateException> { session.createOffer() }
        assertFailsWith<IllegalStateException> { session.createAnswer("v=0 offer") }
        assertFailsWith<IllegalStateException> { session.setRemoteAnswer("v=0 answer") }
        // No sender / no track yet: DTMF, mute are no-ops; speaker still routes.
        session.sendDtmf("5")
        session.sendDtmf("0123456789*#")
        session.setMuted(true)
        session.setMuted(false)
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        session.setSpeaker(true)
        assertTrue(am.isSpeakerphoneOn)
        session.setSpeaker(false)
        assertFalse(am.isSpeakerphoneOn)
        session.close()
        session.close()
    }

    // ------------------------------------------------- WhatsAppCallManager

    private fun waManagerWithBridge(): FakeWaBridge {
        val bridge = FakeWaBridge()
        WhatsAppCallManager.init(ctx, bridge)
        resetWhatsAppManager()
        bridge.sent.clear(); bridge.events.clear()
        return bridge
    }

    @Test
    fun whatsAppManagerPlaceCallSendsPureRustOfferAndHangupEnds() {
        val bridge = waManagerWithBridge()
        WhatsAppCallManager.placeCall("peer@s.whatsapp.net", video = false)
        // Synchronously Outgoing with a bridge-minted id and resolved name.
        val dialing = WhatsAppCallManager.state.value
        assertEquals(WhatsAppCallPhase.Outgoing, dialing.phase)
        assertEquals("peer@s.whatsapp.net", dialing.peerJid)
        assertEquals("Peer", dialing.peerName)
        assertTrue(dialing.callId.isNotEmpty())
        // Pure-Rust communicate_rtc initializes on host JVM and sends a real <offer> stanza with SDP.
        awaitUntil(what = "pure-Rust offer stanza sent") {
            bridge.sent.isNotEmpty()
        }
        val offerNode = bridge.sent.first()
        assertEquals("call", offerNode.tag)
        val parsed = assertNotNull(WhatsAppCallSignaling.parse(offerNode.copy(attrs = offerNode.attrs + ("from" to "peer@s.whatsapp.net"))))
        assertEquals(WhatsAppCallSignaling.InboundCall.Kind.OFFER, parsed.kind)
        val offerSdp = assertNotNull(parsed.sdp)
        assertTrue(offerSdp.contains("UDP/TLS/RTP/SAVPF"), "expected DTLS-SRTP SDP offer")
        assertTrue(offerSdp.contains("opus/48000/2"), "expected Opus in SDP offer")

        WhatsAppCallManager.hangup("done")
        awaitUntil(what = "hangup ends call") {
            WhatsAppCallManager.state.value.phase == WhatsAppCallPhase.Ended
        }
        assertTrue(bridge.events.filterIsInstance<WhatsAppEvent.CallEnded>().isNotEmpty())
        WhatsAppCallManager.clearEnded()
        assertEquals(WhatsAppCallPhase.Idle, WhatsAppCallManager.state.value.phase)
    }

    @Test
    fun whatsAppManagerAnswerWithoutOfferFailsAndHangupEnds() {
        val bridge = waManagerWithBridge()
        WhatsAppCallManager.answer() // no pending offer SDP: synchronous fail
        assertEquals(WhatsAppCallPhase.Ended, WhatsAppCallManager.state.value.phase)
        assertTrue(bridge.events.filterIsInstance<WhatsAppEvent.CallEnded>().isNotEmpty())
        WhatsAppCallManager.clearEnded()
        // Hangup with no call id ends immediately (no stanza needed).
        bridge.events.clear()
        WhatsAppCallManager.hangup("ui")
        assertEquals(WhatsAppCallPhase.Ended, WhatsAppCallManager.state.value.phase)
        assertTrue(bridge.events.filterIsInstance<WhatsAppEvent.CallEnded>().isNotEmpty())
    }

    @Test
    fun whatsAppManagerInboundOfferRingsThenRejectEnds() {
        val bridge = waManagerWithBridge()
        bridge.decryptResult = WhatsAppProtocol.padMessage(ByteArray(32) { it.toByte() })
        val inbound = WhatsAppCallSignaling.InboundCall(
            callId = "call-1", from = "peer@s.whatsapp.net", creator = "peer@s.whatsapp.net",
            isVideo = true, kind = WhatsAppCallSignaling.InboundCall.Kind.OFFER,
            enc = WhatsAppCallSignaling.Enc("msg", byteArrayOf(7)), sdp = "v=0 remote-offer",
        )
        WhatsAppCallManager.onInbound(inbound)
        awaitUntil(what = "incoming state") {
            WhatsAppCallManager.state.value.phase == WhatsAppCallPhase.Incoming
        }
        val ringing = WhatsAppCallManager.state.value
        assertEquals("call-1", ringing.callId)
        assertEquals("peer@s.whatsapp.net", ringing.peerJid)
        assertTrue(ringing.isVideo)
        val offer = bridge.events.filterIsInstance<WhatsAppEvent.CallOffer>().single()
        assertEquals("call-1", offer.callId)
        assertTrue(offer.isVideo)
        // Reject sends a <reject> stanza for the ringing call, then ends locally.
        WhatsAppCallManager.reject()
        awaitUntil(what = "reject ends call") {
            WhatsAppCallManager.state.value.phase == WhatsAppCallPhase.Ended
        }
        val rejectNode = bridge.sent.single()
        assertEquals("call", rejectNode.tag)
        assertEquals("call-1", rejectNode.getChildByTag("reject")!!.attrs["call-id"])
        WhatsAppCallManager.clearEnded()
    }

    @Test
    fun whatsAppManagerSecondOfferWhileBusyIsAutoRejected() {
        val bridge = waManagerWithBridge()
        bridge.decryptResult = WhatsAppProtocol.padMessage(ByteArray(32))
        fun offer(id: String) = WhatsAppCallSignaling.InboundCall(
            callId = id, from = "peer@s.whatsapp.net", creator = "peer@s.whatsapp.net",
            isVideo = false, kind = WhatsAppCallSignaling.InboundCall.Kind.OFFER,
            enc = WhatsAppCallSignaling.Enc("msg", byteArrayOf(1)), sdp = "v=0 o",
        )
        WhatsAppCallManager.onInbound(offer("first"))
        awaitUntil(what = "first rings") {
            WhatsAppCallManager.state.value.phase == WhatsAppCallPhase.Incoming
        }
        bridge.sent.clear()
        WhatsAppCallManager.onInbound(offer("second"))
        awaitUntil(what = "busy auto-reject sent") { bridge.sent.isNotEmpty() }
        assertEquals("second", bridge.sent.single().getChildByTag("reject")!!.attrs["call-id"])
        // The ringing call is untouched.
        assertEquals("first", WhatsAppCallManager.state.value.callId)
        assertEquals(WhatsAppCallPhase.Incoming, WhatsAppCallManager.state.value.phase)
        WhatsAppCallManager.reject()
        awaitUntil(what = "cleanup ends") {
            WhatsAppCallManager.state.value.phase == WhatsAppCallPhase.Ended
        }
        WhatsAppCallManager.clearEnded()
    }

    @Test
    fun whatsAppManagerTerminateAndUnknownInboundKinds() {
        val bridge = waManagerWithBridge()
        bridge.decryptResult = WhatsAppProtocol.padMessage(ByteArray(32))
        // UNKNOWN while idle: dropped, no state change, no events.
        WhatsAppCallManager.onInbound(
            WhatsAppCallSignaling.InboundCall(
                callId = "x", from = "p@s.whatsapp.net", creator = "p@s.whatsapp.net",
                isVideo = false, kind = WhatsAppCallSignaling.InboundCall.Kind.UNKNOWN,
            ),
        )
        Thread.sleep(150)
        assertEquals(WhatsAppCallPhase.Idle, WhatsAppCallManager.state.value.phase)
        assertTrue(bridge.events.isEmpty())
        // Ring, then a peer TERMINATE ends the call.
        WhatsAppCallManager.onInbound(
            WhatsAppCallSignaling.InboundCall(
                callId = "t1", from = "p@s.whatsapp.net", creator = "p@s.whatsapp.net",
                isVideo = false, kind = WhatsAppCallSignaling.InboundCall.Kind.OFFER,
                enc = WhatsAppCallSignaling.Enc("msg", byteArrayOf(2)), sdp = "v=0 o",
            ),
        )
        awaitUntil(what = "rings") { WhatsAppCallManager.state.value.phase == WhatsAppCallPhase.Incoming }
        WhatsAppCallManager.onInbound(
            WhatsAppCallSignaling.InboundCall(
                callId = "t1", from = "p@s.whatsapp.net", creator = "p@s.whatsapp.net",
                isVideo = false, kind = WhatsAppCallSignaling.InboundCall.Kind.TERMINATE,
            ),
        )
        assertEquals(WhatsAppCallPhase.Ended, WhatsAppCallManager.state.value.phase)
        WhatsAppCallManager.clearEnded()
        // Media toggles with no session only move the published state.
        WhatsAppCallManager.setMuted(true)
        assertTrue(WhatsAppCallManager.state.value.muted)
        WhatsAppCallManager.setSpeaker(true)
        assertTrue(WhatsAppCallManager.state.value.speaker)
        WhatsAppCallManager.switchCamera() // no session: no-op
        WhatsAppCallManager.setVideoEnabled(true) // no session: no-op
        WhatsAppCallManager.attachVideoSurfaces(null, null) // no session: no-op
        WhatsAppCallManager.setMuted(false)
        WhatsAppCallManager.setSpeaker(false)
    }

    // ------------------------------------------------ SignalCallManager core

    private fun newSignalManager(signaling: FakeSignalSignaling = FakeSignalSignaling()): SignalCallManager =
        SignalCallManager(ctx, signaling) { null }.apply { loopbackOnlyForTest = true }

    @Test
    fun signalPureRustPlaceCallSendsV4OfferAndHangupEnds() {
        val signaling = FakeSignalSignaling()
        val manager = newSignalManager(signaling)
        val localAci = "aaaaaaaa-1111-2222-3333-444455556666"
        val remoteAci = "bbbbbbbb-1111-2222-3333-444455556666"

        assertFalse(manager.ensureInitialized(""))
        assertTrue(manager.ensureInitialized(localAci))
        assertFalse(manager.accept(1L))
        assertFalse(manager.hangup())
        assertFalse(manager.setAudioEnabled(true))
        assertFalse(manager.setVideoEnabled(true))
        assertFalse(manager.setScreenShareEnabled(true, null))

        assertTrue(manager.placeCall(localAci, 1, remoteAci, video = true))
        awaitUntil(what = "pure-Rust Signal V4 offer sent") {
            signaling.sent.any { it.message is SignalCallMessage.Offer }
        }
        val offerSent = signaling.sent.first { it.message is SignalCallMessage.Offer }
        val offer = assertIs<SignalCallMessage.Offer>(offerSent.message)
        assertTrue(offer.video)
        assertTrue(offer.opaque.isNotEmpty())
        assertNull(offerSent.deviceId, "outgoing offer must broadcast (deviceId = null)")
        assertTrue(offerSent.urgent)
        assertEquals(SignalCallMediaType.VIDEO_CALL, manager.callMediaTypes[offer.callId])

        assertTrue(manager.setAudioEnabled(false))
        assertTrue(manager.setVideoEnabled(false))
        manager.flipCamera()

        assertTrue(manager.hangup())
        awaitUntil(what = "hangup message sent") {
            signaling.sent.any { it.message is SignalCallMessage.Hangup }
        }
        val hangupSent = signaling.sent.last { it.message is SignalCallMessage.Hangup }
        val hangup = assertIs<SignalCallMessage.Hangup>(hangupSent.message)
        assertEquals(SignalHangupType.NORMAL, hangup.type)
        assertEquals(SignalCallManager.CallState.Ended, signaling.states.last().state)
        assertTrue(manager.callMediaTypes.isEmpty())
    }

    @Test
    fun signalIncomingBusyGlareAndHangupFsm() {
        val signaling = FakeSignalSignaling()
        val manager = newSignalManager(signaling)
        val localAci = "aaaaaaaa-1111-2222-3333-444455556666"
        val remoteAci = "bbbbbbbb-1111-2222-3333-444455556666"
        val thirdAci = "cccccccc-1111-2222-3333-444455556666"
        assertTrue(manager.ensureInitialized(localAci))

        // Glare tie-breaker is deterministic and antisymmetric.
        assertTrue(remoteWinsGlare(localAci, remoteAci, 10L, 11L))
        assertFalse(remoteWinsGlare(remoteAci, localAci, 10L, 11L))

        // Outgoing call to remoteAci, then simultaneous offer from thirdAci receives Busy.
        assertTrue(manager.placeCall(localAci, 1, remoteAci, video = false))
        manager.receivedOffer(99L, thirdAci, 2, 1, byteArrayOf(1, 2, 3), 0L, video = false)
        awaitUntil(what = "busy sent to third peer") {
            signaling.sent.any { it.aci == thirdAci && it.message is SignalCallMessage.Busy }
        }
        val busyMsg = assertIs<SignalCallMessage.Busy>(
            signaling.sent.first { it.aci == thirdAci && it.message is SignalCallMessage.Busy }.message,
        )
        assertEquals(99L, busyMsg.callId)

        // Incoming hangup matching active call ends it cleanly.
        val activeCallId = manager.callMediaTypes.keys.first()
        manager.receivedHangup(activeCallId, remoteAci, 1, SignalHangupType.DECLINED, 1)
        assertEquals(SignalCallManager.CallState.Ended, signaling.states.last().state)
        assertTrue(manager.callMediaTypes.isEmpty())

        // Stale offers (>120s old) are dropped without signaling.
        val sentBefore = signaling.sent.size
        manager.receivedOffer(100L, remoteAci, 1, 1, byteArrayOf(1), 500L, video = false)
        Thread.sleep(100)
        assertEquals(sentBefore, signaling.sent.size)
        manager.receivedBusy(100L, remoteAci, 1)
        manager.receivedAnswer(100L, remoteAci, 1, byteArrayOf(1))
        manager.receivedIceCandidates(100L, remoteAci, 1, listOf(byteArrayOf(1)))
    }

    // ------------------------------------------------ SignalGroupCallManager

    @Test
    fun signalGroupCallManagerPureRustLifecycleAndGuards() {
        val states = Collections.synchronizedList(mutableListOf<Pair<Boolean, Int>>())
        val ended = Collections.synchronizedList(mutableListOf<String?>())
        val signaling = object : SignalGroupCallManager.Signaling {
            override suspend fun membershipProof(groupId: ByteArray): ByteArray? = null
            override suspend fun groupMembers(groupId: ByteArray): List<Pair<UUID, ByteArray>> = emptyList()
            override fun onGroupCallStateChanged(groupId: ByteArray, joined: Boolean, participants: Int) {
                states.add(joined to participants)
            }
            override fun onGroupCallEnded(groupId: ByteArray, reason: String?) {
                ended.add(reason)
            }
        }
        val groupManager = SignalGroupCallManager.create(
            appContext = ctx,
            localAci = "11111111-1111-1111-1111-111111111111",
            sslSocketFactory = { null },
            signaling = signaling,
        )
        assertNotNull(groupManager)
        groupManager.loopbackOnlyForTest = true
        assertFalse(groupManager.isActive)
        assertTrue(groupManager.connect(byteArrayOf(1, 2, 3, 4)))
        assertTrue(groupManager.isActive)
        // Double-connect while active returns false cleanly.
        assertFalse(groupManager.connect(byteArrayOf(5, 6, 7, 8)))
        groupManager.setAudioMuted(true)
        groupManager.setAudioMuted(false)
        groupManager.setVideoMuted(true)
        groupManager.leave()
        assertFalse(groupManager.isActive)
    }

    // ------------------------------------------------------- SignalCamera

    @Test
    fun signalCameraOnCameraLessDeviceSelectsNoCapturer() {
        val camera = SignalCamera(ctx)
        assertFalse(camera.hasCapturer())
        camera.setEnabled(true)
        camera.setEnabled(false)
        camera.flip()
        assertFalse(camera.setScreenShare(true, Intent()))
        assertFalse(camera.setScreenShare(true, null))
        assertTrue(camera.setScreenShare(false, null))
        camera.dispose()
        camera.dispose()
    }

    @Test
    fun signalCallMediaTypeHelpers() {
        assertTrue(SignalCallMediaType.VIDEO_CALL.isVideo())
        assertFalse(SignalCallMediaType.AUDIO_CALL.isVideo())
    }

    // ------------------------------------------- InAppCall registry fakes

    @Test
    fun registryDrivesFakeVideoAndConnectionBridges() {
        val controller = FakeController()
        val video = FakeVideoController()
        val bridge = FakeConnectionBridge()
        InAppCallRegistry.bind(CommunicateLine.Signal, controller, CallCapabilities.AudioAndVideo)
        InAppCallRegistry.videoController = video
        InAppCallRegistry.connection = bridge
        InAppCallRegistry.onCallStarting(
            line = CommunicateLine.Signal, peerId = "aci-1", peerName = "Sam",
            isVideo = true, incoming = false, capabilities = CallCapabilities.AudioAndVideo,
        )
        assertTrue(InAppCallRegistry.state.value.localVideoEnabled)
        assertTrue(InAppCallRegistry.state.value.speaker)
        InAppCallRegistry.onPhase(InAppCallPhase.Active)
        assertEquals(1, bridge.active)
        assertTrue(InAppCallRegistry.state.value.connectedAtMs > 0L)
        // Video toggles fan out to the fake video controller.
        InAppCallRegistry.flipCamera()
        InAppCallRegistry.toggleVideo() // off
        assertFalse(InAppCallRegistry.state.value.localVideoEnabled)
        InAppCallRegistry.toggleVideo() // on again
        assertTrue(InAppCallRegistry.state.value.localVideoEnabled)
        assertEquals(listOf("flip", "video=false", "video=true"), video.calls.toList())
        // Screen share: refused without permission, forwarded with one.
        InAppCallRegistry.setScreenShare(true, null)
        assertFalse(InAppCallRegistry.state.value.screenSharing)
        InAppCallRegistry.setScreenShare(true, Intent())
        assertTrue(InAppCallRegistry.state.value.screenSharing)
        assertEquals("share=true perm=true", video.calls.last())
        InAppCallRegistry.setScreenShare(false, null)
        assertFalse(InAppCallRegistry.state.value.screenSharing)
        // End notifies the bridge; clearing drops every controller.
        InAppCallRegistry.onEnded("done")
        assertEquals(1, bridge.ended)
        InAppCallRegistry.clearEnded()
        assertEquals(InAppCallPhase.Idle, InAppCallRegistry.state.value.phase)
        assertNull(InAppCallRegistry.videoController)
        controller.calls.clear()
        InAppCallRegistry.answer()
        InAppCallRegistry.hangup()
        assertTrue(controller.calls.isEmpty(), "cleared registry must not reach the old controller")
    }

    @Test
    fun registryActionsForwardToBoundControllerOnly() {
        val controller = FakeController()
        InAppCallRegistry.bind(CommunicateLine.WhatsApp, controller)
        InAppCallRegistry.onCallStarting(
            line = CommunicateLine.WhatsApp, peerId = "p@s.whatsapp.net", peerName = "",
            isVideo = false, incoming = true,
        )
        // Blank peer name falls back to the id; incoming starts ringing.
        assertEquals("p@s.whatsapp.net", InAppCallRegistry.state.value.peerName)
        assertTrue(InAppCallRegistry.state.value.isRinging)
        InAppCallRegistry.answer("test")
        InAppCallRegistry.toggleMuted()
        InAppCallRegistry.toggleSpeaker()
        InAppCallRegistry.reject("test")
        assertEquals(listOf("answer", "muted=true", "speaker=true", "reject"), controller.calls.toList())
        assertTrue(InAppCallRegistry.state.value.muted)
        assertTrue(InAppCallRegistry.state.value.speaker)
    }
}
