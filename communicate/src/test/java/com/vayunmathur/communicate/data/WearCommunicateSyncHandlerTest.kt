package com.vayunmathur.communicate.data

import android.Manifest
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.communicate.data.call.InAppCallController
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.library.wearlink.communicate.WearCommLine
import com.vayunmathur.library.wearlink.communicate.WearCommOp
import com.vayunmathur.library.wearlink.communicate.WearOpKind
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * End-to-end regression tests for [WearCommunicateSync]'s real op handler:
 * - Google Voice quick replies classify as terminal failures (no Activity in background).
 * - SIM quick replies without SEND_SMS classify as terminal failures without opening composer.
 * - SIM mark-read and voicemail mark-read succeed idempotently when already read/deleted.
 * - DeclineCall is terminal when no matching incoming call is active, and rejects when ringing.
 */
@RunWith(AndroidJUnit4::class)
class WearCommunicateSyncHandlerTest {

    @AfterTest
    fun tearDown() {
        InAppCallRegistry.onEnded("test")
        InAppCallRegistry.clearEnded()
    }

    @Test
    fun googleVoiceQuickReplyReturnsTerminalFailure() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sync = WearCommunicateSync.get(app)
        val op = WearCommOp(
            opId = "gv-reply-1",
            kind = WearOpKind.QuickReply,
            threadKey = "GoogleVoice:t1",
            line = WearCommLine.GoogleVoice,
            remoteId = "t1",
            address = "+15550100",
            body = "On my way",
        )
        val result = sync.executeOpForTest(op)
        assertFalse(result.success)
        assertTrue(result.terminal, "Google Voice quick reply from background must be terminal")
    }

    @Test
    fun simQuickReplyWithoutSendSmsPermissionIsTerminalAndDoesNotOpenComposer() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).denyPermissions(Manifest.permission.SEND_SMS)
        val sync = WearCommunicateSync.get(app)
        val op = WearCommOp(
            opId = "sim-no-perm-1",
            kind = WearOpKind.QuickReply,
            threadKey = "Sim:7",
            line = WearCommLine.Sim,
            threadId = 7L,
            address = "+15550101",
            body = "OK",
        )
        val result = sync.executeOpForTest(op)
        assertFalse(result.success)
        assertTrue(result.terminal, "SIM reply without SEND_SMS must be terminal")
        assertNull(shadowOf(app).nextStartedActivity, "must not launch BAL-blocked SMS composer")
    }

    @Test
    fun markReadAndMarkVoicemailReadAreIdempotentWhenAlreadyGone() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.READ_SMS, Manifest.permission.READ_CALL_LOG)
        val sync = WearCommunicateSync.get(app)

        val simMarkRead = sync.executeOpForTest(
            WearCommOp(
                opId = "sim-read-idempotent-1",
                kind = WearOpKind.MarkRead,
                threadKey = "Sim:999",
                line = WearCommLine.Sim,
                threadId = 999L,
            ),
        )
        assertTrue(simMarkRead.success, "missing/already-read SIM thread mark-read must be idempotent")

        val vmMarkRead = sync.executeOpForTest(
            WearCommOp(
                opId = "vm-read-idempotent-1",
                kind = WearOpKind.MarkVoicemailRead,
                line = WearCommLine.Sim,
                targetKey = "Sim:888",
            ),
        )
        assertTrue(vmMarkRead.success, "deleted voicemail mark-read must be idempotent")
    }

    @Test
    fun declineCallIsTerminalWhenIdleAndRejectsWhenIncomingMatches() = runTest {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sync = WearCommunicateSync.get(app)

        // When Idle, DeclineCall returns terminal failure (never retries).
        val stale = sync.executeOpForTest(
            WearCommOp(
                opId = "decline-idle-1",
                kind = WearOpKind.DeclineCall,
                line = WearCommLine.WhatsApp,
                targetKey = "WhatsApp:alice",
                callId = "cid-old",
            ),
        )
        assertFalse(stale.success)
        assertTrue(stale.terminal)

        // When Incoming matches, DeclineCall rejects the active call.
        var rejected = 0
        InAppCallRegistry.bind(
            CommunicateLine.WhatsApp,
            object : InAppCallController {
                override fun answer() = Unit
                override fun reject() {
                    rejected++
                }
                override fun hangup() = Unit
                override fun setMuted(muted: Boolean) = Unit
                override fun setSpeaker(on: Boolean) = Unit
            },
        )
        InAppCallRegistry.onCallStarting(
            line = CommunicateLine.WhatsApp,
            peerId = "alice",
            peerName = "Alice",
            isVideo = false,
            incoming = true,
        )
        assertEquals(InAppCallPhase.Incoming, InAppCallRegistry.state.value.phase)
        val ok = sync.executeOpForTest(
            WearCommOp(
                opId = "decline-active-1",
                kind = WearOpKind.DeclineCall,
                line = WearCommLine.WhatsApp,
                targetKey = "WhatsApp:alice",
            ),
        )
        assertTrue(ok.success)
        assertEquals(1, rejected)
    }
}
