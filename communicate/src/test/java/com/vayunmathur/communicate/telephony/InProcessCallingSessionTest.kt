package com.vayunmathur.communicate.telephony

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.call.IceServerSpec
import com.vayunmathur.communicate.data.call.InAppCallVideoController
import com.vayunmathur.communicate.data.googlevoice.call.WebRtcAudioSession
import com.vayunmathur.communicate.data.signal.call.IdentityKeyPairBytes
import com.vayunmathur.communicate.data.signal.call.SignalCallManager
import com.vayunmathur.communicate.data.signal.call.SignalCallMessage
import com.vayunmathur.communicate.data.signal.call.SignalCallSignaling
import com.vayunmathur.communicate.data.signal.call.accept
import com.vayunmathur.communicate.data.signal.call.attachLocalSurface
import com.vayunmathur.communicate.data.signal.call.attachRemoteSurface
import com.vayunmathur.communicate.data.signal.call.flipCamera
import com.vayunmathur.communicate.data.signal.call.hangup
import com.vayunmathur.communicate.data.signal.call.setAudioEnabled
import com.vayunmathur.communicate.data.signal.call.setScreenShareEnabled
import com.vayunmathur.communicate.data.signal.call.setVideoEnabled
import com.vayunmathur.communicate.data.whatsapp.call.WhatsAppCallSession
import com.vayunmathur.communicate.data.whatsapp.call.WhatsAppVideoCallSession
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Deterministic Robolectric verification of direct in-process calling sessions:
 * - [WebRtcAudioSession] (Google Voice) pre-init guards and controls
 * - [WhatsAppCallSession] / [WhatsAppVideoCallSession] pre-init guards and direct [Surface] attachment
 * - [SignalCallManager] direct in-process controls and [Surface] attachment (without releasing caller-owned surfaces)
 * - [InAppCallVideoController] direct surface attachment contract
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InProcessCallingSessionTest {

    private companion object {
        const val FIXED_CALL_ID = 42_000_001L
    }

    private lateinit var ctx: Context

    @BeforeTest
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun googleVoiceSession_directInProcessControlsAndPreInitGuards() {
        val session = WebRtcAudioSession(ctx)
        session.setMuted(true)
        session.sendDtmf("123#")
        session.setSpeaker(true)
        session.setSpeaker(false)
        assertFalse(session.isConnected())

        assertFailsWith<IllegalStateException> { session.createOffer() }
        assertFailsWith<IllegalStateException> { session.createAnswer("v=0\r\n") }
        assertFailsWith<IllegalStateException> { session.setRemoteAnswer("v=0\r\n") }
        session.close()
    }

    @Test
    fun whatsAppVideoSession_directInProcessSurfaceAttachmentDoesNotReleaseCallerSurfaces(): Unit = runBlocking {
        val session = WhatsAppVideoCallSession(ctx)
        val localTex = SurfaceTexture(1)
        val remoteTex = SurfaceTexture(2)
        val localSurface = Surface(localTex)
        val remoteSurface = Surface(remoteTex)
        try {
            session.setMuted(true)
            session.setSpeaker(true)
            session.switchCamera()
            session.setVideoEnabled(true)
            session.attachSurfaces(localSurface, remoteSurface)
            session.attachLocalSurface(null)
            session.attachRemoteSurface(null)
            session.close()

            assertTrue(localSurface.isValid, "in-process attachLocalSurface must not release caller Surface")
            assertTrue(remoteSurface.isValid, "in-process attachRemoteSurface must not release caller Surface")
            assertFailsWith<IllegalStateException> { session.createOffer() }
            assertFailsWith<IllegalStateException> { session.createAnswer("v=0\r\n") }
            assertFailsWith<IllegalStateException> { session.setRemoteAnswer("v=0\r\n") }
        } finally {
            localSurface.release()
            remoteSurface.release()
            localTex.release()
            remoteTex.release()
        }
    }

    @Test
    fun whatsAppAudioSession_preInitGuards() = runBlocking {
        val session = WhatsAppCallSession(ctx)
        assertFalse(session.enableVideo)
        assertFailsWith<IllegalStateException> { session.createOffer() }
        assertFailsWith<IllegalStateException> { session.createAnswer("v=0\r\n") }
        assertFailsWith<IllegalStateException> { session.setRemoteAnswer("v=0\r\n") }
        session.close()
    }

    @Test
    fun signalCallManager_directInProcessControlsAndSurfaceAttachment() {
        val signaling = object : SignalCallSignaling {
            override suspend fun sendCallMessage(
                aci: String,
                deviceId: Int?,
                message: SignalCallMessage,
                urgent: Boolean,
            ): Boolean = false
            override suspend fun identityKeys(aci: String): IdentityKeyPairBytes? = null
            override suspend fun iceServers(): List<IceServerSpec> = emptyList()
            override fun onRemoteVideo(enabled: Boolean) = Unit
            override fun onRemoteScreenShare(enabled: Boolean) = Unit
            override fun onCallStateChanged(
                aci: String,
                callId: Long,
                state: SignalCallManager.CallState,
                isVideo: Boolean,
            ) = Unit
        }
        val manager = SignalCallManager(ctx, signaling) { null }
        val localTex = SurfaceTexture(3)
        val remoteTex = SurfaceTexture(4)
        val localSurface = Surface(localTex)
        val remoteSurface = Surface(remoteTex)
        try {
            assertFalse(manager.accept(FIXED_CALL_ID))
            assertFalse(manager.hangup())
            assertFalse(manager.setAudioEnabled(true))
            assertFalse(manager.setVideoEnabled(false))
            assertFalse(manager.setScreenShareEnabled(false, null))
            manager.flipCamera()
            manager.attachLocalSurface(localSurface)
            manager.attachRemoteSurface(remoteSurface)
            manager.attachLocalSurface(null)
            manager.attachRemoteSurface(null)

            assertTrue(localSurface.isValid, "in-process SignalCallManager must not release caller local Surface")
            assertTrue(remoteSurface.isValid, "in-process SignalCallManager must not release caller remote Surface")
        } finally {
            localSurface.release()
            remoteSurface.release()
            localTex.release()
            remoteTex.release()
        }
    }

    @Test
    fun inAppCallVideoController_acceptsDirectSurfaces() {
        var attachedLocal: Surface? = null
        var attachedRemote: Surface? = null
        val controller = object : InAppCallVideoController {
            override fun setVideoEnabled(enabled: Boolean) = Unit
            override fun flipCamera() = Unit
            override fun setScreenShareEnabled(enabled: Boolean, permission: android.content.Intent?) = Unit
            override fun attachLocalSurface(surface: Surface?) {
                attachedLocal = surface
            }
            override fun attachRemoteSurface(surface: Surface?) {
                attachedRemote = surface
            }
        }
        val tex = SurfaceTexture(5)
        val surface = Surface(tex)
        try {
            controller.attachLocalSurface(surface)
            controller.attachRemoteSurface(surface)
            assertTrue(attachedLocal === surface)
            assertTrue(attachedRemote === surface)
            controller.attachLocalSurface(null)
            controller.attachRemoteSurface(null)
            assertTrue(attachedLocal == null && attachedRemote == null)
        } finally {
            surface.release()
            tex.release()
        }
    }
}
