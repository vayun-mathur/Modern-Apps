package com.vayunmathur.communicate

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telecom.Call
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.CommunicateContact
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.call.CallCapabilities
import com.vayunmathur.communicate.data.call.InAppCallController
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.communicate.data.googlevoice.GoogleVoiceWebSender
import com.vayunmathur.communicate.data.googlevoice.GvSipRegisterInfo
import com.vayunmathur.communicate.data.googlevoice.call.SipClient
import com.vayunmathur.communicate.data.googlevoice.looksLikeMediaUrl
import com.vayunmathur.communicate.data.rcs.RcsCachedMessage
import com.vayunmathur.communicate.data.rcs.RcsDatabase
import com.vayunmathur.communicate.data.rcs.RcsFileTransferHttp
import com.vayunmathur.communicate.data.rcs.buildEditBody
import com.vayunmathur.communicate.data.rcs.buildRevokeBody
import com.vayunmathur.communicate.intents.DeepLink
import com.vayunmathur.communicate.intents.DeepLinks
import com.vayunmathur.communicate.telephony.Envelope
import com.vayunmathur.communicate.telephony.InAppCallForegroundService
import com.vayunmathur.communicate.telephony.MmsDeliverReceiver
import com.vayunmathur.communicate.telephony.MmsPduReader
import com.vayunmathur.communicate.telephony.RcsSyncService
import com.vayunmathur.communicate.telephony.SimCallBridge
import com.vayunmathur.communicate.telephony.bufferLargeChunk
import com.vayunmathur.communicate.telephony.parseInbound
import com.vayunmathur.communicate.ui.filterPickerContacts
import com.vayunmathur.communicate.ui.phoneQueryDigits
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Focused regression tests for bugs fixed in the `:communicate` audit. */
@RunWith(RobolectricTestRunner::class)
class CommunicateBugFixRegressionTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() {
        RcsDatabase.overrideForTest = null
        InAppCallRegistry.onEnded("reset")
        InAppCallRegistry.clearEnded()
    }

    @Test
    fun mmsPduReaderParsesCarrierToCcAndRetrieveStatusBeforeBody() {
        val out = mutableListOf<Byte>()
        fun b(v: Int) = out.add(v.toByte())
        fun textString(s: String) {
            out.addAll(s.toByteArray(Charsets.UTF_8).toList())
            b(0x00)
        }
        b(0x8C); b(0x84) // M-Retrieve.conf
        // From: +15550001/TYPE=PLMN
        val fromText = "+15550001/TYPE=PLMN".toByteArray(Charsets.UTF_8).toList() + listOf(0.toByte())
        val fromInner = listOf(0xEA.toByte()) + fromText
        val fromBody = listOf(fromInner.size.toByte()) + fromInner
        b(0x89); b(fromBody.size + 1); b(0x80); out.addAll(fromBody)
        // Standard carrier headers that previously aborted header parsing before Content-Type:
        b(0x97); textString("+15550002/TYPE=PLMN") // To
        b(0x82); textString("+15550003/TYPE=PLMN") // Cc
        b(0x99); b(0x80) // Retrieve-Status = Ok
        b(0xBA); b(0x80) // Content-Class
        b(0x84); b(0xA3) // Content-Type = multipart.mixed (0x23 | 0x80)
        val payload = "carrier body".toByteArray(Charsets.UTF_8)
        val partHeader = byteArrayOf(0x83.toByte()) // text/plain
        b(0x01); b(partHeader.size); b(payload.size)
        out.addAll(partHeader.toList())
        out.addAll(payload.toList())

        val msg = MmsPduReader.parseRetrieved(out.toByteArray())
        assertEquals("+15550001", msg.from)
        assertEquals(listOf("+15550002"), msg.to)
        assertEquals(listOf("+15550003"), msg.cc)
        assertEquals("carrier body", msg.text)
        assertEquals(1, msg.parts.size)
    }

    @Test
    fun mmsPduReaderHandlesTruncatedAndMaliciousMultipartGracefully() {
        // Truncated right after every header field type must never throw ArrayIndexOutOfBoundsException.
        for (tag in listOf(0x8C, 0x89, 0x96, 0x85, 0x88, 0x84, 0x97)) {
            val notif = MmsPduReader.parseNotification(byteArrayOf(tag.toByte()))
            assertNull(notif.contentLocation)
            val ret = MmsPduReader.parseRetrieved(byteArrayOf(tag.toByte()))
            assertTrue(ret.parts.isEmpty())
        }
        // Huge nEntries (0x7F, 0x7F, 0x7F, 0x7F -> millions) with 0-byte headers/data must terminate immediately.
        val crafted = byteArrayOf(
            0x84.toByte(), 0xA1.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x7F.toByte(),
            0x00, 0x00,
        )
        val parsed = MmsPduReader.parseRetrieved(crafted)
        assertTrue(parsed.parts.size <= 1)
    }

    @Test
    fun mmsDeliverReceiverRejectsFileOutsideCacheDir() {
        val outside = File(context.filesDir, "must_not_delete.txt").apply { writeText("keep") }
        try {
            MmsDeliverReceiver().onReceive(
                context,
                Intent("com.vayunmathur.communicate.MMS_DOWNLOADED").apply {
                    putExtra("file", outside.absolutePath)
                },
            )
            assertTrue(outside.exists(), "file outside cacheDir must never be deleted")
        } finally {
            outside.delete()
        }
    }

    @Test
    fun deepLinksRejectsFileAndOwnFileProviderSharedUris() {
        val privateFile = Uri.parse("file:///data/data/com.vayunmathur.communicate/databases/wa.db")
        val ownProvider = Uri.parse("content://com.vayunmathur.communicate.mmsfileprovider/mms_out/a.pdu")
        val externalContent = Uri.parse("content://media/external/images/media/42")

        assertFalse(DeepLinks.isSafeSharedUri(privateFile))
        assertFalse(DeepLinks.isSafeSharedUri(ownProvider))
        assertTrue(DeepLinks.isSafeSharedUri(externalContent))

        val multi = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            putParcelableArrayListExtra(
                Intent.EXTRA_STREAM,
                arrayListOf(privateFile, ownProvider, externalContent),
            )
        }
        val parsed = DeepLinks.parse(multi) as DeepLink.SharePicker
        assertEquals(listOf(externalContent.toString()), parsed.sharedAttachmentUris)

        val smsWithBody = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:+15551234567")).apply {
            putExtra("sms_body", "hello via sms_body")
        }
        val smsLink = DeepLinks.parse(smsWithBody) as DeepLink.Conversation
        assertEquals("hello via sms_body", smsLink.body)
    }

    @Test
    fun googleVoiceMediaUrlValidatesActualHost() {
        assertTrue(looksLikeMediaUrl("https://lh3.googleusercontent.com/abc=s0"))
        assertTrue(looksLikeMediaUrl("https://voice.google.com/media/123.jpg"))
        assertFalse(looksLikeMediaUrl("https://evil.com/googleusercontent.com/image.jpg"))
        assertFalse(looksLikeMediaUrl("https://evilgoogleusercontent.com/image.jpg"))
        assertFalse(looksLikeMediaUrl("https://voice.google.com/other/image.jpg"))
    }

    @Test
    fun googleVoiceWebSenderEscapesCrlfAndControlChars() {
        val literal = GoogleVoiceWebSender.jsStringLiteral("hi\r\nthere\"\\</script>\u2028\u2029")
        assertTrue(literal.startsWith("\"") && literal.endsWith("\""))
        assertFalse(literal.contains("\r"))
        assertFalse(literal.contains("\n"))
        assertFalse(literal.contains("\u2028"))
        assertFalse(literal.contains("\u2029"))
        assertFalse(literal.contains("</script>"))
    }

    @Test
    fun rcsInboundRejectsCrossConversationAndOutgoingRevokeOrEdit() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, RcsDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .allowMainThreadQueries()
            .build()
        RcsDatabase.overrideForTest = db
        try {
            db.cachedMessageDao().upsert(
                RcsCachedMessage("in-own", "+15550001", "peer msg", 1L, outgoing = false, senderId = "+15550001"),
            )
            db.cachedMessageDao().upsert(
                RcsCachedMessage("out-mine", "+15550001", "my msg", 2L, outgoing = true),
            )
            db.cachedMessageDao().upsert(
                RcsCachedMessage("in-other", "+15550002", "other msg", 3L, outgoing = false, senderId = "+15550002"),
            )
            val service = Robolectric.setupService(RcsSyncService::class.java)
            try {
                // Spoofed revoke/edit from +15550001 targeting our own outgoing message and another thread.
                service.parseInbound(Envelope("+15550001", "text/plain", buildRevokeBody("out-mine"), "c1", "b1"))
                service.parseInbound(Envelope("+15550001", "text/plain", buildEditBody("in-other", "hacked"), "c2", "b2"))
                // Legitimate edit from +15550001 targeting its own inbound message.
                service.parseInbound(Envelope("+15550001", "text/plain", buildEditBody("in-own", "edited"), "c3", "b3"))

                // Poll briefly until the legitimate edit lands on the service IO scope.
                var attempts = 0
                while (db.cachedMessageDao().get("in-own")?.body != "edited" && attempts++ < 200) {
                    Thread.sleep(15)
                }
                assertEquals("edited", db.cachedMessageDao().get("in-own")?.body)
                assertEquals("my msg", db.cachedMessageDao().get("out-mine")?.body)
                assertEquals("other msg", db.cachedMessageDao().get("in-other")?.body)
            } finally {
                service.onDestroy()
            }
        } finally {
            RcsDatabase.overrideForTest = null
            db.close()
        }
    }

    @Test
    fun rcsLargeChunkBoundsTotalAndMultipartSanitizesFilename() {
        assertNull(bufferLargeChunk("+1555", "huge", 1, 10_000, "hdr\r\n\r\npart"))
        val multipart = RcsFileTransferHttp.buildMultipart(
            boundary = "b1",
            tid = "t1",
            fileName = "bad\"\r\nX-Injected: yes",
            mime = "image/png\r\nX-Bad: 1",
            bytes = byteArrayOf(1, 2, 3),
        ).toString(Charsets.UTF_8)
        assertFalse(multipart.contains("\r\nX-Injected:"))
        assertFalse(multipart.contains("\r\nX-Bad:"))
    }

    @Test
    fun inAppCallForegroundServiceDoesNotCrashWithBlankPeerName() {
        val noop = object : InAppCallController {
            override fun answer() = Unit
            override fun reject() = Unit
            override fun hangup() = Unit
            override fun setMuted(muted: Boolean) = Unit
            override fun setSpeaker(on: Boolean) = Unit
        }
        InAppCallRegistry.bind(CommunicateLine.Signal, noop, CallCapabilities.AudioOnly)
        InAppCallRegistry.onCallStarting(CommunicateLine.Signal, "peer", "", false, incoming = false)
        InAppCallRegistry.onPhase(InAppCallPhase.Active)
        val service = Robolectric.setupService(InAppCallForegroundService::class.java)
        try {
            val startResult = service.onStartCommand(null, 0, 1)
            assertNotNull(startResult)
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun simCallBridgeMapsSimulatedRingingToIncoming() {
        assertEquals(InAppCallPhase.Incoming, SimCallBridge.mapPhase(Call.STATE_SIMULATED_RINGING))
    }

    @Test
    fun sipClientResetsAuthLatchAfterOkSoRefreshChallengeSucceeds() {
        val events = mutableListOf<String>()
        val listener = object : SipClient.Listener {
            override fun onRegistered() { events += "registered" }
            override fun onProvisional(code: Int) = Unit
            override fun onAnswered(remoteSdp: String) = Unit
            override fun onEarlyMedia(remoteSdp: String) = Unit
            override fun onEnded() { events += "ended" }
            override fun onFailed(reason: String) { events += "failed:$reason" }
            override fun onIncomingInvite(remoteSdp: String, from: String) = Unit
        }
        val info = GvSipRegisterInfo("+15550001", listOf("user", "pass"))
        val client = SipClient(info, "+15550001", CoroutineScope(Dispatchers.Unconfined), listener)
        val challenge1 = "SIP/2.0 401 Unauthorized\r\nCSeq: 2 REGISTER\r\nWWW-Authenticate: Digest realm=\"r\", nonce=\"n1\"\r\n\r\n"
        val ok1 = "SIP/2.0 200 OK\r\nCSeq: 3 REGISTER\r\n\r\n"
        val challenge2 = "SIP/2.0 401 Unauthorized\r\nCSeq: 4 REGISTER\r\nWWW-Authenticate: Digest realm=\"r\", nonce=\"n2\"\r\n\r\n"
        client.handleIncomingForTest(challenge1)
        client.handleIncomingForTest(ok1)
        // A second 401 during periodic re-registration must challenge-retry, not fail the call/registration.
        client.handleIncomingForTest(challenge2)
        assertEquals(listOf("registered"), events)
    }

    @Test
    fun newMessagePickerSearchDoesNotMatchAlphanumericDigitsAgainstPhoneNumbers() {
        val alice = CommunicateContact(1L, "E2ECommAlice", "5550171111", "Mobile")
        val bob = CommunicateContact(2L, "E2ECommBob", "5550172222", "Mobile")
        val contacts = listOf(alice, bob)

        assertEquals("", phoneQueryDigits("E2ECommAlice"))
        assertEquals(listOf(alice), filterPickerContacts(contacts, "E2ECommAlice"))

        assertEquals("5550172222", phoneQueryDigits("(555) 017-2222"))
        assertEquals(listOf(bob), filterPickerContacts(contacts, "017-2222"))
    }
}
