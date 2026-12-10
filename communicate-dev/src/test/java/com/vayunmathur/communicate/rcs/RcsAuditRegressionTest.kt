package com.vayunmathur.communicate.rcs

import android.content.Context
import android.telephony.ims.SipMessage
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.communicate.data.rcs.MsrpSetup
import com.vayunmathur.communicate.data.rcs.RcsImsNetwork
import com.vayunmathur.communicate.data.rcs.RcsMsrp
import com.vayunmathur.communicate.data.rcs.RcsMsrpFraming
import com.vayunmathur.communicate.data.rcs.RcsMsrpListen
import com.vayunmathur.communicate.data.rcs.RcsMsrpTls
import com.vayunmathur.communicate.data.rcs.RcsSession
import com.vayunmathur.communicate.data.rcs.RcsSessionManager
import com.vayunmathur.communicate.data.rcs.RcsSipResponse
import com.vayunmathur.communicate.data.rcs.RcsSipTransport
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression tests for RCS transport/MSRP/TLS/SIP bugs found during audit.
 */
@RunWith(RobolectricTestRunner::class)
class RcsAuditRegressionTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() {
        RcsSipTransport.fakeSenderForTest = null
        RcsSessionManager.sessionsMutable.value = emptyMap()
        RcsSessionManager.transactions.clear()
        RcsSessionManager.pendingOffersMutable.clear()
        RcsSessionManager.answerFingerprintsMutable.clear()
        RcsMsrpListen.stop()
    }

    @Test
    fun splitSendWithNonPositiveChunkSizeReturnsEmptyWithoutLooping() {
        val payload = "hello".toByteArray(Charsets.UTF_8)
        assertTrue(RcsMsrpFraming.splitSend("msrp://a/1;tcp", "msrp://b/2;tcp", payload, chunkSize = 0).isEmpty())
        assertTrue(RcsMsrpFraming.splitSend("msrp://a/1;tcp", "msrp://b/2;tcp", payload, chunkSize = -16).isEmpty())
    }

    @Test
    fun listenSocketBracketsIpv6InMsrpPath() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { srv ->
            val ipv6Listen = RcsImsNetwork.ListenSocket(srv, "2001:db8::1", 2855)
            val path = ipv6Listen.msrpPath("sess-1")
            assertEquals("msrp://[2001:db8::1]:2855/sess-1;tcp", path)
            assertEquals("2001:db8::1" to 2855, RcsMsrp.parseMsrpPath(path))
        }
    }

    @Test
    fun sipResponseHandlesMissingReasonAndCseqMethodCleanly() {
        val msg = SipMessage(
            "SIP/2.0 200",
            "Via: SIP/2.0/TCP proxy.example.net;branch=z9hG4bKtest\r\nCall-ID: cid-1@rcs\r\nCSeq: 7\r\n",
            ByteArray(0),
        )
        val parsed = assertNotNull(RcsSipResponse.parse(msg))
        assertEquals(200, parsed.statusCode)
        assertEquals("", parsed.reason)
        assertEquals(7L, parsed.cseqNumber)
        assertEquals("", parsed.cseqMethod)
    }

    @Test
    fun derUtcTimeUsesAsciiDigitsUnderNonLatinLocale() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.Builder().setLanguage("ar").setRegion("EG").build())
            // 2026-12-10T00:00:00Z
            val der = RcsMsrpTls.Der.utcTime(1_796_860_800_000L)
            // Tag 0x17, length 13, ASCII "261210000000Z"
            val ascii = String(der, 2, der.size - 2, Charsets.US_ASCII)
            assertEquals("261210000000Z", ascii)
        } finally {
            Locale.setDefault(prev)
        }
    }

    @Test
    fun dialogErrorAndByeCleanUpTransactionsAndStashedState() {
        val session = RcsSession(
            dialogId = "call-err-1:localtag",
            callId = "call-err-1",
            localTag = "localtag",
            remoteTag = "remotetag",
            remoteUri = "sip:+15551112222@rcs",
            conversationId = "+15551112222",
        )
        RcsSessionManager.sessionsMutable.value = mapOf(session.conversationId to session)
        RcsSessionManager.transactions["z9hG4bKbranch1"] = session.dialogId
        RcsSessionManager.answerFingerprintsMutable[session.callId] = "AA:BB"

        RcsSessionManager.onDialogError(session.callId, 481)
        assertTrue(RcsSessionManager.transactions.isEmpty())
        assertNull(RcsSessionManager.peerFingerprint(session.callId))
        assertNull(RcsSessionManager.sessionFor(session.conversationId))

        // Inbound BYE also cleans up transactions and fingerprints.
        val session2 = session.copy(dialogId = "call-bye-2:lt2", callId = "call-bye-2")
        RcsSessionManager.sessionsMutable.value = mapOf(session2.conversationId to session2)
        RcsSessionManager.transactions["z9hG4bKbranch2"] = session2.dialogId
        RcsSessionManager.answerFingerprintsMutable[session2.callId] = "CC:DD"

        RcsSessionManager.onSipRequest("BYE", session2.callId, session2.remoteUri, null, "")
        assertTrue(RcsSessionManager.transactions.isEmpty())
        assertNull(RcsSessionManager.peerFingerprint(session2.callId))
    }

    @Test
    fun establishSessionAcceptsSecureMsrpsLocalPathWhenPeerIsActive() = runTest {
        RcsSipTransport.fakeSenderForTest = { _, _, _ -> true }
        val srv = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        try {
            // Seed a listening socket directly via reflection so RcsMsrpListen.isListening() is true.
            val listenField = RcsMsrpListen::class.java.getDeclaredField("listen")
            listenField.isAccessible = true
            listenField.set(RcsMsrpListen, RcsImsNetwork.ListenSocket(srv, "127.0.0.1", srv.localPort))

            val session = RcsSession(
                dialogId = "call-tls-1:lt",
                callId = "call-tls-1",
                localTag = "lt",
                remoteTag = "",
                remoteUri = "sip:+15551234567@rcs",
                conversationId = "+15551234567",
                msrpLocalPath = "msrps://127.0.0.1:${srv.localPort}/sess-tls;tcp",
                msrpSecure = true,
            )
            RcsSessionManager.sessionsMutable.value = mapOf(session.conversationId to session)
            val answerSdp = "v=0\r\nm=message 2855 TCP/TLS/MSRP *\r\n" +
                "a=path:msrps://peer.example:2855/p1;tcp\r\n" +
                "a=setup:active\r\n" +
                "a=fingerprint:SHA-256 AA:BB:CC\r\n"
            RcsSessionManager.onSipResponse(200, session.callId, "rtag", answerSdp)

            val updated = assertNotNull(RcsSessionManager.sessionFor(session.conversationId))
            assertEquals(MsrpSetup.ACTIVE, updated.msrpSetup)
            assertEquals("msrps://peer.example:2855/p1;tcp", updated.msrpRemotePath)
            assertTrue(updated.msrpSecure)
        } finally {
            RcsMsrpListen.stop()
            runCatching { srv.close() }
        }
    }

    @Test
    fun passiveMsrpAcceptPreservesFirstSendBodyBytesInSamePacket() {
        val srv = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val delivered = CountDownLatch(1)
        var receivedBody: String? = null
        var acceptedConn: RcsMsrp.MsrpConnection? = null
        try {
            val localPath = "msrp://127.0.0.1:${srv.localPort}/sess-body;tcp"
            val remotePath = "msrp://127.0.0.1:2855/peer-body;tcp"

            // Register pending path on RcsMsrpListen via its internal map and invoke routeAccepted.
            val pendingField = RcsMsrpListen::class.java.getDeclaredField("pendingPaths")
            pendingField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val pendingMap = pendingField.get(RcsMsrpListen) as MutableMap<String, Any>
            val pendingCls = Class.forName("com.vayunmathur.communicate.data.rcs.RcsMsrpListen\$PendingListen")
            val ctor = pendingCls.getDeclaredConstructor(String::class.java, Boolean::class.javaPrimitiveType, String::class.java)
            ctor.isAccessible = true
            pendingMap[localPath] = ctor.newInstance("+15550001111", false, null)

            val routeMethod = RcsMsrpListen::class.java.getDeclaredMethod(
                "routePlain",
                Socket::class.java,
                java.io.InputStream::class.java,
                Function3::class.java,
            )
            routeMethod.isAccessible = true

            val serverThread = Thread {
                val accepted = srv.accept()
                val raw = accepted.getInputStream()
                routeMethod.invoke(
                    RcsMsrpListen,
                    accepted,
                    raw,
                    { _: String, sock: Socket, head: RcsMsrpListen.AcceptedHead ->
                        acceptedConn = RcsMsrp.wrapAccepted(sock, head, localPath, remotePath) { _, body ->
                            receivedBody = body.toString(Charsets.UTF_8)
                            delivered.countDown()
                        }
                    },
                )
            }
            serverThread.start()

            // Send the ENTIRE MSRP SEND (headers + body + end-marker) in a single TCP write.
            Socket(InetAddress.getLoopbackAddress(), srv.localPort).use { client ->
                val chunk = RcsMsrpFraming.splitSend(
                    toPath = localPath,
                    fromPath = remotePath,
                    payload = "hello-first-packet".toByteArray(Charsets.UTF_8),
                    messageId = "m-first-1",
                ).single()
                client.getOutputStream().write(RcsMsrpFraming.serializeChunk(chunk))
                client.getOutputStream().flush()
                assertTrue(delivered.await(5, TimeUnit.SECONDS), "first SEND body must not be swallowed by BufferedReader")
            }
            assertEquals("hello-first-packet", receivedBody)
        } finally {
            acceptedConn?.close()
            RcsMsrpListen.stop()
            runCatching { srv.close() }
        }
    }
}
