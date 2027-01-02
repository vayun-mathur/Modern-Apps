package com.vayunmathur.games.voxels.network

import com.vayunmathur.e2ee.E2ee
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
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure-JVM tests for [VoxelsSync] JSON RPC-over-WS (`wss://api.maproj.org/voxels/ws`)
 * and live push multiplexing over a mock [VoxelsWsTransport].
 */
class VoxelsSyncWsRpcTest {

    private val json = Json { ignoreUnknownKeys = true }

    @AfterTest
    fun tearDown() {
        VoxelsSync.resetForTest()
        VoxelsSync.wsTransport = null
    }

    @Test
    fun registerGetKeyAppendAndPullOverMockWs() = runBlocking {
        val relay = FakeVoxelsWsRelay()
        VoxelsSync.wsTransport = relay.transport()

        val bundle = byteArrayOf(11, 22, 33, 44)
        assertTrue(VoxelsSync.register("voxel-dev-1", bundle))
        assertContentEquals(bundle, VoxelsSync.getKey("voxel-dev-1"))
        assertNull(VoxelsSync.getKey("missing-voxel-dev"))

        val key = VoxelsSync.newWorldKey()
        val seq1 = VoxelsSync.appendWorldOps("w1", key, listOf("""{"type":"Place","x":1}"""))
        assertEquals(1, seq1)
        val seq2 = VoxelsSync.appendRaw("world:w1", listOf("!!not-base64!!"))
        assertEquals(2, seq2)

        val pulled = VoxelsSync.pullWorldOps("w1", key, 0)
        assertEquals(listOf("""{"type":"Place","x":1}"""), pulled.items)
        assertEquals(2, pulled.seq)

        val pulledSince = VoxelsSync.pullWorldOps("w1", key, 2)
        assertTrue(pulledSince.items.isEmpty())
        assertEquals(2, pulledSince.seq)

        // Verify exact WS URL and wire JSON frames.
        assertEquals(listOf("wss://api.maproj.org/voxels/ws"), relay.connectedUrls.toList())
        val frames = relay.sentFrames.map { json.parseToJsonElement(it).jsonObject }
        val regFrame = frames.first { it["op"]?.jsonPrimitive?.content == "register" }
        assertEquals("voxel-dev-1", regFrame["id"]?.jsonPrimitive?.content)
        assertEquals(Base64.encode(bundle), regFrame["bundle"]?.jsonPrimitive?.content)
        assertNotNull(regFrame["req_id"]?.jsonPrimitive?.content)

        val getKeyFrame = frames.first { it["op"]?.jsonPrimitive?.content == "getkey" }
        assertEquals("voxel-dev-1", getKeyFrame["id"]?.jsonPrimitive?.content)

        val appendFrame = frames.first { it["op"]?.jsonPrimitive?.content == "append" }
        assertEquals("world:w1", appendFrame["channel"]?.jsonPrimitive?.content)
        assertNotNull(appendFrame["ciphertext"]?.jsonPrimitive?.content)
        assertEquals(JsonNull, appendFrame["expected_seq"])

        val pullFrame = frames.first { it["op"]?.jsonPrimitive?.content == "pull" }
        assertEquals("world:w1", pullFrame["channel"]?.jsonPrimitive?.content)
        assertEquals(0, pullFrame["since"]?.jsonPrimitive?.intOrNull)

        relay.closeAll()
    }

    @Test
    fun append409ConflictAndCasRetry() = runBlocking {
        val relay = FakeVoxelsWsRelay()
        var retryCalls = 0
        val seenExpected = mutableListOf<Int?>()
        relay.customHandler = { obj ->
            val reqId = obj["req_id"]?.jsonPrimitive?.content.orEmpty()
            if (obj["op"]?.jsonPrimitive?.content == "append") {
                val ch = obj["channel"]?.jsonPrimitive?.content.orEmpty()
                val expected = obj["expected_seq"]?.let { el ->
                    if (el == JsonNull) null else el.jsonPrimitive.intOrNull
                }
                seenExpected += expected
                when {
                    ch == "world:cas-retry" && retryCalls++ == 0 ->
                        buildJsonObject {
                            put("op", "resp")
                            put("req_id", reqId)
                            put("ok", false)
                            put("status", 409)
                            put("seq", 4)
                        }.toString()
                    ch == "world:cas-retry" && expected == 4 ->
                        buildJsonObject {
                            put("op", "resp")
                            put("req_id", reqId)
                            put("ok", true)
                            put("status", 200)
                            put("seq", 5)
                        }.toString()
                    else ->
                        buildJsonObject {
                            put("op", "resp")
                            put("req_id", reqId)
                            put("ok", false)
                            put("status", 409)
                            put("seq", 8)
                        }.toString()
                }
            } else {
                null
            }
        }
        VoxelsSync.wsTransport = relay.transport()

        // Explicit expected_seq 409 conflict returns Conflict(8) / null.
        assertEquals(
            VoxelsSync.AppendResult.Conflict(8),
            VoxelsSync.appendEntry("world:strict", "Y2lwaGVy", expectedSeq = 2),
        )
        assertNull(VoxelsSync.append("world:strict", listOf("Y2lwaGVy"), expectedSeq = 2))

        // Unconditional append retries on 409 with server's current_seq (4 -> 5).
        seenExpected.clear()
        assertEquals(5, VoxelsSync.append("world:cas-retry", listOf("Y2lwaGVy")))
        assertEquals(listOf<Int?>(null, 4), seenExpected)

        // Persistent 409 exhausts retries and returns null.
        assertNull(VoxelsSync.append("world:always-409", listOf("Y2lwaGVy")))

        relay.closeAll()
    }

    @Test
    fun offlineErrorAndTimeoutDegradeCleanly() = runBlocking {
        VoxelsSync.wsTransport = offlineVoxelsWsTransport()
        val key = VoxelsSync.newWorldKey()
        assertFalse(VoxelsSync.register("dev-off", byteArrayOf(1)))
        assertNull(VoxelsSync.getKey("dev-off"))
        assertNull(VoxelsSync.appendWorldOps("w1", key, listOf("op")))
        assertEquals(3, VoxelsSync.pullWorldOps("w1", key, 3).seq)
        assertTrue(VoxelsSync.pullRaw("world:w1", 0).isEmpty())

        // Timeout degrades cleanly to null.
        VoxelsSync.rpcTimeoutMs = 80L
        VoxelsSync.wsTransport = VoxelsWsTransport { _, block ->
            val ch = Channel<String>(Channel.UNLIMITED)
            block(
                object : VoxelsWsConnection {
                    override val incoming: Flow<String> = ch.receiveAsFlow()
                    override suspend fun send(text: String) = Unit
                    override suspend fun close() {
                        ch.close()
                    }
                },
            )
        }
        assertNull(VoxelsSync.getKey("silent-peer"))
    }

    @Test
    fun liveSessionReceivesPushNotificationsAndMultiplexesRpcs() = runBlocking {
        val relay = FakeVoxelsWsRelay().apply {
            keys["host-1"] = Base64.encode(byteArrayOf(7, 8, 9))
        }
        VoxelsSync.wsTransport = relay.transport()

        val connected = CompletableDeferred<Unit>()
        val pushed = CompletableDeferred<String>()
        val liveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            VoxelsSync.startLive(
                scope = liveScope,
                channel = "world:live1",
                onConnected = { connected.complete(Unit) },
                onMessage = { raw -> if (!pushed.isCompleted) pushed.complete(raw) },
            )
            withTimeout(5_000) { connected.await() }
            assertTrue(VoxelsSync.isLive)

            // RPC multiplexes over the active live socket without opening a second WS.
            assertContentEquals(byteArrayOf(7, 8, 9), VoxelsSync.getKey("host-1"))
            val key = VoxelsSync.newWorldKey()
            val enc = Base64.encode(E2ee.aesEncrypt(key, """{"from":"peer"}""".encodeToByteArray()))
            val presencePush = """{"t":"presence","channel":"world:live1","data":"$enc"}"""
            relay.pushToActive(presencePush)
            assertEquals(presencePush, withTimeout(5_000) { pushed.await() })

            assertTrue(VoxelsSync.liveAppend("world:live1", key, listOf("op")))
            VoxelsSync.sendPresence("world:live1", key, """{"from":"me"}""")
            assertEquals(listOf("wss://api.maproj.org/voxels/ws"), relay.connectedUrls.toList())
            assertTrue(relay.sentFrames.any { it.contains(""""t":"sub"""") && it.contains(""""world:live1"""") })
            assertTrue(relay.sentFrames.any { it.contains(""""t":"presence"""") })
            assertTrue(relay.sentFrames.any { it.contains(""""t":"append"""") })
        } finally {
            VoxelsSync.stopLive()
            assertFalse(VoxelsSync.isLive)
            liveScope.cancel()
            relay.closeAll()
        }
    }
}
