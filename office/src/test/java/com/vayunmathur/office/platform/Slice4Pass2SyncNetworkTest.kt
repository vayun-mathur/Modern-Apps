package com.vayunmathur.office.platform

import com.vayunmathur.e2ee.E2ee
import com.vayunmathur.office.sync.OfficeSync
import com.vayunmathur.office.sync.OfficeWsConnection
import com.vayunmathur.office.sync.OfficeWsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 4 pass 2: OfficeSync relay behaviour through the fake [OfficeWsTransport]
 * seam over `wss://api.maproj.org/office/ws` — tests never reach the real relay:
 * covers `register`, `getKey`, `append` (success + 409 conflict + CAS retry),
 * `pull` (`entries` decoding), live push notifications, timeouts, and error paths.
 */
@RunWith(RobolectricTestRunner::class)
class Slice4Pass2SyncNetworkTest {

    private val json = Json { ignoreUnknownKeys = true }

    @AfterTest fun tearDown() {
        OfficeSync.resetForTest()
        OfficeSync.wsTransport = null
    }

    @Test fun documentKeysAndIdsAreFresh() {
        val k1 = OfficeSync.newDocumentKey()
        val k2 = OfficeSync.newDocumentKey()
        assertEquals(32, k1.size)
        assertFalse(k1.contentEquals(k2), "content keys are random")
        assertNotEquals(OfficeSync.newDocumentId(), OfficeSync.newDocumentId())
        assertTrue(OfficeSync.newDocumentId().isNotBlank())
    }

    @Test fun transportFailureDegradesGracefully() = runBlocking {
        OfficeSync.wsTransport = offlineOfficeWsTransport()
        val key = OfficeSync.newDocumentKey()
        assertFalse(OfficeSync.register("dev-offline", byteArrayOf(1, 2, 3)))
        assertNull(OfficeSync.getKey("device-x"))
        // Pull failure is null (propagated), NOT an empty result at the old
        // seq — callers must not advance cursors or persist-as-synced on it.
        assertNull(OfficeSync.pullDocActions("doc1", key, 7))
        assertNull(OfficeSync.appendDocActions("doc1", key, listOf("op")))
        assertNull(OfficeSync.append("chan", listOf("blob")))
        assertNull(OfficeSync.pull("chan", 3))
        val inbox = OfficeSync.pullInbox(5)
        assertTrue(inbox.invites.isEmpty() && inbox.requests.isEmpty())
        assertEquals(5, inbox.seq)
        assertTrue(OfficeSync.pullInvites(2).invites.isEmpty())
        assertFalse(OfficeSync.sendInvite("recip", "doc1", key, "Title", false, "editor", "", ""))
        assertFalse(OfficeSync.sendJoinRequest("owner", "doc1", "req", "Name"))
    }

    @Test fun registerGetKeyAppendAndPullOverMockWs() = runBlocking {
        val key = OfficeSync.newDocumentKey()
        val encrypted = Base64.encode(E2ee.aesEncrypt(key, "hello op".encodeToByteArray()))
        val relay = FakeOfficeWsRelay().apply {
            rawChannels["doc1"] = listOf(encrypted, "!!not-base64!!")
            rawChannels["inbox:${OfficeSync.deviceId}"] = listOf("!!not-base64!!")
        }
        OfficeSync.wsTransport = relay.transport()

        // register + getkey round-trip on pooled on-demand WS (no live session open).
        val bundle = byteArrayOf(9, 8, 7, 6)
        assertTrue(OfficeSync.register("device-y", bundle))
        assertContentEquals(bundle, OfficeSync.getKey("device-y"))
        assertNull(OfficeSync.getKey("missing-device"))

        // append + appendDocActions
        val seq1 = OfficeSync.appendDocActions("doc1", key, listOf("op"))
        assertEquals(1, seq1)
        val seq2 = OfficeSync.append("chan", listOf("blob"))
        assertEquals(2, seq2)

        // pullDocActions skips undecryptable entry and preserves cursor from entries.
        val pulled = OfficeSync.pullDocActions("doc1", key, 0)
        assertNotNull(pulled)
        assertEquals(listOf("hello op"), pulled.items)
        assertEquals(2, pulled.seq)

        // Inbox blobs cannot be decrypted without an identity: batch is emptied, seq kept.
        val inbox = OfficeSync.pullInbox(0)
        assertTrue(inbox.invites.isEmpty() && inbox.requests.isEmpty())
        assertEquals(1, inbox.seq)

        // Verify exact WS URL and wire JSON shapes (no HTTP anywhere).
        assertEquals(listOf("wss://api.maproj.org/office/ws"), relay.connectedUrls.toList())
        val frames = relay.sentFrames.map { json.parseToJsonElement(it).jsonObject }
        val regFrame = frames.first { it["op"]?.jsonPrimitive?.content == "register" }
        assertEquals("device-y", regFrame["id"]?.jsonPrimitive?.content)
        assertEquals(Base64.encode(bundle), regFrame["bundle"]?.jsonPrimitive?.content)
        assertNotNull(regFrame["req_id"]?.jsonPrimitive?.content)

        val getKeyFrame = frames.first { it["op"]?.jsonPrimitive?.content == "getkey" }
        assertEquals("device-y", getKeyFrame["id"]?.jsonPrimitive?.content)

        val appendFrame = frames.first { it["op"]?.jsonPrimitive?.content == "append" }
        assertEquals("doc1", appendFrame["channel"]?.jsonPrimitive?.content)
        assertNotNull(appendFrame["ciphertext"]?.jsonPrimitive?.content)
        assertEquals(JsonNull, appendFrame["expected_seq"])

        val pullFrame = frames.first { it["op"]?.jsonPrimitive?.content == "pull" }
        assertEquals("doc1", pullFrame["channel"]?.jsonPrimitive?.content)
        assertEquals(0, pullFrame["since"]?.jsonPrimitive?.intOrNull)

        relay.closeAll()
    }

    @Test fun append409ConflictAndCasRetry() = runBlocking {
        val relay = FakeOfficeWsRelay()
        var attempts = 0
        val seenExpected = mutableListOf<Int?>()
        relay.customHandler = { obj ->
            val reqId = obj["req_id"]?.jsonPrimitive?.content.orEmpty()
            if (obj["op"]?.jsonPrimitive?.content == "append") {
                val expected = obj["expected_seq"]?.let { el ->
                    if (el == JsonNull) null else el.jsonPrimitive.intOrNull
                }
                seenExpected += expected
                attempts++
                if (obj["channel"]?.jsonPrimitive?.content == "cas-retry" && attempts == 1) {
                    buildJsonObject {
                        put("op", "resp")
                        put("req_id", reqId)
                        put("ok", false)
                        put("status", 409)
                        put("seq", 5)
                    }.toString()
                } else if (obj["channel"]?.jsonPrimitive?.content == "cas-retry" && expected == 5) {
                    buildJsonObject {
                        put("op", "resp")
                        put("req_id", reqId)
                        put("ok", true)
                        put("status", 200)
                        put("seq", 6)
                    }.toString()
                } else {
                    buildJsonObject {
                        put("op", "resp")
                        put("req_id", reqId)
                        put("ok", false)
                        put("status", 409)
                        put("seq", 9)
                    }.toString()
                }
            } else {
                null
            }
        }
        OfficeSync.wsTransport = relay.transport()

        // Explicit expected_seq conflict reports Conflict(9) / null without overriding caller's expected_seq.
        assertEquals(
            OfficeSync.AppendResult.Conflict(9),
            OfficeSync.appendEntry("doc-cas", "Y2lwaGVy", expectedSeq = 3),
        )
        assertNull(OfficeSync.append("doc-cas", listOf("Y2lwaGVy"), expectedSeq = 3))

        // Unconditional append retries on 409 using server's current_seq (5 -> 6).
        attempts = 0
        seenExpected.clear()
        assertEquals(6, OfficeSync.append("cas-retry", listOf("Y2lwaGVy")))
        assertEquals(listOf<Int?>(null, 5), seenExpected)

        // Persistent 409 exhausts retries and returns null.
        assertNull(OfficeSync.append("always-conflict", listOf("Y2lwaGVy")))

        relay.closeAll()
    }

    @Test fun rpcErrorStatusAndMalformedBundleAreFailure() = runBlocking {
        val relay = FakeOfficeWsRelay()
        relay.customHandler = { obj ->
            val reqId = obj["req_id"]?.jsonPrimitive?.content.orEmpty()
            when (obj["op"]?.jsonPrimitive?.content) {
                "getkey" -> if (obj["id"]?.jsonPrimitive?.content == "bad-b64") {
                    """{"op":"resp","req_id":"$reqId","ok":true,"status":200,"bundle":"!!!not-base64!!!"}"""
                } else {
                    """{"op":"resp","req_id":"$reqId","ok":false,"status":500}"""
                }
                else -> """{"op":"resp","req_id":"$reqId","ok":false,"status":500}"""
            }
        }
        OfficeSync.wsTransport = relay.transport()
        val key = OfficeSync.newDocumentKey()
        assertFalse(OfficeSync.register("dev", byteArrayOf(1)))
        assertNull(OfficeSync.getKey("device-x"))
        assertNull(OfficeSync.getKey("bad-b64"))
        assertNull(OfficeSync.append("chan", listOf("blob")))
        assertNull(OfficeSync.pull("chan", 0))
        // getKey fails first, so invite/join never reach PQC sealing.
        assertFalse(OfficeSync.sendInvite("recip", "doc1", key, "T", false, "editor", "", ""))
        assertFalse(OfficeSync.sendJoinRequest("owner", "doc1", "req", "N"))
        relay.closeAll()
    }

    @Test fun rpcTimeoutDegradesToNull() = runBlocking {
        OfficeSync.rpcTimeoutMs = 80L
        OfficeSync.wsTransport = OfficeWsTransport { _, block ->
            val ch = Channel<String>(Channel.UNLIMITED)
            block(
                object : OfficeWsConnection {
                    override val incoming: Flow<String> = ch.receiveAsFlow()
                    override suspend fun send(text: String) = Unit
                    override suspend fun close() {
                        ch.close()
                    }
                },
            )
        }
        assertNull(OfficeSync.getKey("silent-peer"))
    }

    @Test fun liveSessionReceivesPushNotificationsAndMultiplexesRpcs() = runBlocking {
        val relay = FakeOfficeWsRelay().apply {
            keys["peer-live"] = Base64.encode(byteArrayOf(4, 5, 6))
        }
        OfficeSync.wsTransport = relay.transport()

        val connected = CompletableDeferred<Unit>()
        val pushed = CompletableDeferred<String>()
        val liveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            OfficeSync.startLive(
                scope = liveScope,
                channel = "doc-live",
                onConnected = { connected.complete(Unit) },
                onMessage = { raw -> if (!pushed.isCompleted) pushed.complete(raw) },
            )
            withTimeout(5_000) { connected.await() }

            // Push notification arrives through onMessage; RPC response is routed to caller only.
            assertContentEquals(byteArrayOf(4, 5, 6), OfficeSync.getKey("peer-live"))
            val pushFrame = """{"t":"actions","channel":"doc-live","actions":["YQ=="],"seq":3}"""
            relay.pushToActive(pushFrame)
            assertEquals(pushFrame, withTimeout(5_000) { pushed.await() })

            // Only one WebSocket connection was opened (RPC multiplexed over live WS).
            assertEquals(listOf("wss://api.maproj.org/office/ws"), relay.connectedUrls.toList())
            val key = OfficeSync.newDocumentKey()
            assertTrue(OfficeSync.liveAppend("doc-live", key, listOf("op1")))
            OfficeSync.sendPresence("doc-live", key, "typing")
            assertTrue(relay.sentFrames.any { it.contains(""""t":"sub"""") && it.contains(""""doc-live"""") })
            assertTrue(relay.sentFrames.any { it.contains(""""t":"presence"""") })
            assertTrue(relay.sentFrames.any { it.contains(""""t":"append"""") })
        } finally {
            OfficeSync.stopLive()
            liveScope.cancel()
            relay.closeAll()
        }
    }

    @Test fun liveAppendAndPresenceWithoutSession() = runBlocking {
        val key = OfficeSync.newDocumentKey()
        // No WebSocket session: append refuses, presence is a silent no-op.
        assertFalse(OfficeSync.liveAppend("chan", key, listOf("x")))
        OfficeSync.sendPresence("chan", key, "hello")
        OfficeSync.stopLive()
    }

    @Test fun sortInboxTextSortsKindsAndSkipsGarbage() {
        val inviteJson = """{"docId":"d1","key":"a2V5","title":"Report","charMode":true,"role":"viewer","ownerKey":"b3du","charKind":"text"}"""
        val reqJson = """{"kind":"req","docId":"d2","requesterId":"dev1","name":"Carol"}"""
        val kindlessReq = """{"docId":"d3","requesterId":"dev2","name":"Dan"}"""
        val (invites, requests) = OfficeSync.sortInboxText(
            listOf(inviteJson, reqJson, kindlessReq, "not json", "{}", """{"kind":"req","bad":true}"""),
        )
        assertEquals(1, invites.size)
        assertEquals("d1", invites[0].docId)
        assertEquals("Report", invites[0].title)
        assertTrue(invites[0].charMode)
        assertEquals("viewer", invites[0].role)
        assertEquals(listOf("d2", "d3"), requests.map { it.docId })
        assertEquals("Carol", requests[0].name)

        val (noInvites, noRequests) = OfficeSync.sortInboxText(emptyList())
        assertTrue(noInvites.isEmpty() && noRequests.isEmpty())
    }

    @Test fun parseLiveEdgeCases() {
        assertNull(OfficeSync.parseLive("""{"t":"append","seq":"NaN"}"""))
        val msg = OfficeSync.parseLive("""{"channel":"c","actions":[],"extra":42}""")
        assertTrue(msg != null)
        assertEquals("c", msg!!.channel)
        assertEquals("", msg.t)
    }
}
