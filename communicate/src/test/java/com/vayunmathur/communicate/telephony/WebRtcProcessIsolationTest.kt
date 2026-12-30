package com.vayunmathur.communicate.telephony

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.call.InAppCallVideoController
import com.vayunmathur.communicate.data.call.WebRtcInit
import com.vayunmathur.communicate.data.call.WebRtcProcessClient
import com.vayunmathur.communicate.data.signal.SignalRemoteCallBridge
import com.vayunmathur.communicate.data.signal.call.IdentityKeyPairBytes
import com.vayunmathur.communicate.data.signal.call.SignalCallManager
import com.vayunmathur.communicate.data.signal.call.SignalCallMessage
import com.vayunmathur.communicate.data.signal.call.SignalCallSignaling
import com.vayunmathur.communicate.data.signal.call.SignalGroupCallManager
import com.vayunmathur.communicate.service.BinderSignalCallSignaling
import com.vayunmathur.communicate.service.BinderSignalGroupSignaling
import com.vayunmathur.communicate.service.WebRtcProcessService
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.signal.ringrtc.CallManager
import org.webrtc.EglBase
import org.webrtc.PeerConnection
import org.webrtc.VideoSink
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Deterministic Robolectric verification of `:webrtc` process isolation:
 * - [WebRtcInit.isWebRtcProcessName] guard
 * - Binder `Parcel` round-trips through [WebRtcProcessService.createBinderForTest] for Google Voice,
 *   WhatsApp, and Signal RingRTC
 * - [SignalRemoteCallBridge] callback Binder marshaling (`CB_*`)
 * - [InAppCallVideoController.usesCrossProcessSurface] default
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebRtcProcessIsolationTest {

    private companion object {
        const val PEER_ACI = "7c1d9b4e-aaaa-bbbb-cccc-ddddeeeeffff"
        const val MEMBER_UUID = "11111111-2222-3333-4444-555555555555"
        const val FIXED_CALL_ID = 42_000_001L
    }

    private lateinit var ctx: Context

    @BeforeTest
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        WebRtcProcessClient.binderOverrideForTest = WebRtcProcessService.createBinderForTest(ctx)
    }

    @AfterTest
    fun tearDown() {
        WebRtcProcessClient.binderOverrideForTest = null
    }

    @Test
    fun webRtcProcessNameGuard_acceptsOnlyWebRtcSuffix() {
        assertTrue(WebRtcInit.isWebRtcProcessName("com.vayunmathur.communicate:webrtc"))
        assertFalse(WebRtcInit.isWebRtcProcessName("com.vayunmathur.communicate"))
        assertFalse(WebRtcInit.isWebRtcProcessName("com.vayunmathur.communicate:signal_net"))
        assertFalse(WebRtcInit.isWebRtcProcessName(""))
        assertFalse(WebRtcInit.isWebRtcProcessName(null))
    }

    @Test
    fun googleVoiceBinderRoundTrip_controlsAndPreInitIllegalState() {
        assertTrue(WebRtcProcessClient.useRemoteProcess)
        WebRtcProcessClient.gvSetMuted(true)
        WebRtcProcessClient.gvSendDtmf("123#")
        WebRtcProcessClient.gvSetSpeaker(true)
        WebRtcProcessClient.gvSetSpeaker(false)
        WebRtcProcessClient.gvClose()

        assertFailsWith<IllegalStateException> { WebRtcProcessClient.gvCreateOffer() }
        assertFailsWith<IllegalStateException> { WebRtcProcessClient.gvCreateAnswer("v=0\r\n") }
        assertFailsWith<IllegalStateException> { WebRtcProcessClient.gvSetRemoteAnswer("v=0\r\n") }
    }

    @Test
    fun whatsAppBinderRoundTrip_controlsAndPreInitIllegalState() {
        WebRtcProcessClient.waSetMuted(true)
        WebRtcProcessClient.waSetSpeaker(true)
        WebRtcProcessClient.waSwitchCamera()
        WebRtcProcessClient.waSetVideoEnabled(true)
        WebRtcProcessClient.waAttachSurfaces(null, null)
        WebRtcProcessClient.waClose()

        assertFailsWith<IllegalStateException> { WebRtcProcessClient.waCreateOffer() }
        assertFailsWith<IllegalStateException> { WebRtcProcessClient.waCreateAnswer("v=0\r\n") }
        assertFailsWith<IllegalStateException> { WebRtcProcessClient.waSetRemoteAnswer("v=0\r\n") }
    }

    @Test
    fun signalBinderRoundTrip_failsClosedWithoutNativeRingRtc() {
        assertFalse(WebRtcProcessClient.signalAccept(FIXED_CALL_ID))
        assertFalse(WebRtcProcessClient.signalHangup())
        assertFalse(WebRtcProcessClient.signalSetAudioEnabled(true))
        assertFalse(WebRtcProcessClient.signalSetVideoEnabled(false))
        assertFalse(WebRtcProcessClient.signalSetScreenShare(false, null))
        WebRtcProcessClient.signalFlipCamera()
        WebRtcProcessClient.signalAttachLocalSurface(null)
        WebRtcProcessClient.signalAttachRemoteSurface(null)
        WebRtcProcessClient.signalGroupJoin()
        WebRtcProcessClient.signalGroupSetAudioMuted(true)
        WebRtcProcessClient.signalGroupSetVideoMuted(true, isScreenShare = false)
        WebRtcProcessClient.signalGroupLeave()
    }

    @Test
    fun signalRemoteCallBridge_marshalsAllCallbacksOverBinder() = runBlocking {
        val sentMessages = mutableListOf<Triple<String, Int?, SignalCallMessage>>()
        var remoteVideo: Boolean? = null
        var remoteScreen: Boolean? = null
        var lastState: Triple<String, Long, SignalCallManager.CallState>? = null
        var lastStateVideo: Boolean? = null
        var groupJoined: Pair<Boolean, Int>? = null
        var groupEndReason: CallManager.CallEndReason? = null

        val fakeCallSignaling = object : SignalCallSignaling {
            override suspend fun sendCallMessage(
                aci: String,
                deviceId: Int?,
                message: SignalCallMessage,
                urgent: Boolean,
            ): Boolean {
                sentMessages.add(Triple(aci, deviceId, message))
                return urgent
            }

            override suspend fun identityKeys(aci: String): IdentityKeyPairBytes? =
                if (aci == PEER_ACI) {
                    IdentityKeyPairBytes(local = byteArrayOf(1, 2, 3), remote = byteArrayOf(4, 5, 6))
                } else {
                    null
                }

            override suspend fun iceServers(): List<PeerConnection.IceServer> = listOf(
                PeerConnection.IceServer.builder(listOf("turns:turn.example:443"))
                    .setUsername("user-1")
                    .setPassword("pass-1")
                    .setHostname("turn.example")
                    .createIceServer(),
            )

            override fun onRemoteVideo(enabled: Boolean) {
                remoteVideo = enabled
            }

            override fun onRemoteScreenShare(enabled: Boolean) {
                remoteScreen = enabled
            }

            override fun onCallStateChanged(
                aci: String,
                callId: Long,
                state: SignalCallManager.CallState,
                isVideo: Boolean,
            ) {
                lastState = Triple(aci, callId, state)
                lastStateVideo = isVideo
            }
        }

        val fakeGroupSignaling = object : SignalGroupCallManager.Signaling {
            override suspend fun membershipProof(groupId: ByteArray): ByteArray = byteArrayOf(9, 8, 7)

            override suspend fun groupMembers(groupId: ByteArray): List<Pair<UUID, ByteArray>> =
                listOf(UUID.fromString(MEMBER_UUID) to byteArrayOf(10, 11))

            override fun onGroupCallStateChanged(groupId: ByteArray, joined: Boolean, participants: Int) {
                groupJoined = joined to participants
            }

            override fun onGroupCallEnded(groupId: ByteArray, reason: CallManager.CallEndReason?) {
                groupEndReason = reason
            }
        }

        val cbBinder = SignalRemoteCallBridge.createCallbackBinder(fakeCallSignaling, fakeGroupSignaling)
        val proxy = BinderSignalCallSignaling { cbBinder }
        val groupProxy = BinderSignalGroupSignaling { cbBinder }

        proxy.onRemoteVideo(true)
        assertEquals(true, remoteVideo)

        proxy.onRemoteScreenShare(true)
        assertEquals(true, remoteScreen)

        proxy.onCallStateChanged(PEER_ACI, FIXED_CALL_ID, SignalCallManager.CallState.Connected, true)
        assertEquals(Triple(PEER_ACI, FIXED_CALL_ID, SignalCallManager.CallState.Connected), lastState)
        assertEquals(true, lastStateVideo)

        val keys = proxy.identityKeys(PEER_ACI)
        assertNotNull(keys)
        assertContentEquals(byteArrayOf(1, 2, 3), keys.local)
        assertContentEquals(byteArrayOf(4, 5, 6), keys.remote)
        assertNull(proxy.identityKeys("unknown-aci"))

        val ice = proxy.iceServers()
        assertEquals(1, ice.size)
        assertEquals(listOf("turns:turn.example:443"), ice.first().urls)
        assertEquals("user-1", ice.first().username)
        assertEquals("pass-1", ice.first().password)
        assertEquals("turn.example", ice.first().hostname)

        val offer = SignalCallMessage.Offer(FIXED_CALL_ID, byteArrayOf(0x11, 0x22), video = true)
        assertTrue(proxy.sendCallMessage(PEER_ACI, 2, offer, urgent = true))
        val iceMsg = SignalCallMessage.Ice(FIXED_CALL_ID, listOf(byteArrayOf(0x33), byteArrayOf(0x44)))
        assertFalse(proxy.sendCallMessage(PEER_ACI, null, iceMsg, urgent = false))
        assertEquals(2, sentMessages.size)
        assertEquals(2, sentMessages[0].second)
        assertNull(sentMessages[1].second)

        val groupId = byteArrayOf(1, 2, 3, 4)
        assertContentEquals(byteArrayOf(9, 8, 7), groupProxy.membershipProof(groupId))
        val members = groupProxy.groupMembers(groupId)
        assertEquals(1, members.size)
        assertEquals(UUID.fromString(MEMBER_UUID), members.first().first)
        groupProxy.onGroupCallStateChanged(groupId, joined = true, participants = 3)
        assertEquals(true to 3, groupJoined)
        groupProxy.onGroupCallEnded(groupId, CallManager.CallEndReason.LOCAL_HANGUP)
        assertEquals(CallManager.CallEndReason.LOCAL_HANGUP, groupEndReason)
    }

    @Test
    fun inAppCallVideoController_defaultsToNonCrossProcessSurface() {
        val controller = object : InAppCallVideoController {
            override fun setVideoEnabled(enabled: Boolean) = Unit
            override fun flipCamera() = Unit
            override fun eglContext(): EglBase.Context? = null
            override fun attachLocalRenderer(sink: VideoSink?) = Unit
            override fun attachRemoteRenderer(sink: VideoSink?) = Unit
            override fun setScreenShareEnabled(enabled: Boolean, permission: Intent?) = Unit
        }
        assertFalse(controller.usesCrossProcessSurface())
    }
}
