package com.vayunmathur.library.wearlink.conduit

import com.vayunmathur.library.wearlink.StreamHeader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConduitRouterTest {
    private class FakeDownstream : ConduitDownstream {
        val messages = mutableListOf<Pair<String, ByteArray>>()
        val data = mutableListOf<Pair<String, ByteArray>>()
        val statuses = mutableListOf<String>()
        val streamOpens = mutableListOf<Long>()
        var acceptStreams = true

        override fun deliverMessage(
            path: String,
            body: ByteArray,
        ): Boolean {
            messages.add(path to body)
            return true
        }

        override fun deliverData(
            path: String,
            body: ByteArray,
        ): Boolean {
            data.add(path to body)
            return true
        }

        override fun deliverStatus(
            state: String,
            peerLabel: String?,
            reason: String?,
        ): Boolean {
            statuses.add(state)
            return true
        }

        override fun deliverStreamOpen(
            streamId: Long,
            path: String,
            header: StreamHeader,
        ): Boolean {
            if (acceptStreams) streamOpens.add(streamId)
            return acceptStreams
        }

        override fun deliverStreamChunk(
            streamId: Long,
            body: ByteArray,
        ): Boolean = true

        override fun deliverStreamClose(
            streamId: Long,
            verified: Boolean,
        ): Boolean = true
    }

    private class FakeUpstream : ConduitUpstream {
        val messages = mutableListOf<Pair<String, ByteArray>>()
        val data = mutableListOf<Pair<String, ByteArray>>()
        var streams = 0

        override fun sendMessage(
            path: String,
            body: ByteArray,
            requireAck: Boolean,
        ): Boolean {
            messages.add(path to body)
            return true
        }

        override fun putData(
            path: String,
            body: ByteArray,
        ): Boolean {
            data.add(path to body)
            return true
        }

        override fun sendStream(
            path: String,
            header: StreamHeader,
            chunks: List<ByteArray>,
        ): Boolean {
            streams++
            return true
        }
    }

    private fun bytes(text: String) = text.encodeToByteArray()

    @Test
    fun `route key is first path segment`() {
        assertEquals("clock", ConduitProtocol.routeKey("/clock/snapshot"))
        assertEquals("clock", ConduitProtocol.routeKey("clock/x"))
        assertEquals("", ConduitProtocol.routeKey("/"))
        assertTrue(ConduitProtocol.owns("clock", "/clock/a"))
        assertFalse(ConduitProtocol.owns("clock", "/notes/a"))
    }

    @Test
    fun `register replays cached data and queued messages then status`() {
        val upstream = FakeUpstream()
        val router = ConduitRouter(upstream = upstream)
        router.onPeerData("/clock/snapshot", bytes("snap"))
        router.onPeerData("/clock/snapshot", bytes("snap2"))
        router.onPeerData("/notes/snapshot", bytes("other"))
        router.onPeerMessage("/clock/op", bytes("op1"))
        router.setLinkStatus(ConduitProtocol.STATUS_CONNECTED, "watch", null)
        val fake = FakeDownstream()
        router.register("clock", fake)
        assertEquals(listOf("/clock/snapshot"), fake.data.map { it.first })
        assertEquals(
            "snap2",
            fake.data
                .single()
                .second
                .decodeToString(),
        )
        assertEquals(listOf("/clock/op"), fake.messages.map { it.first })
        assertEquals(ConduitProtocol.STATUS_CONNECTED, fake.statuses.last())
    }

    @Test
    fun `queued messages are bounded with oldest dropped`() {
        val router = ConduitRouter(maxQueuedPerApp = 2, upstream = FakeUpstream())
        router.onPeerMessage("/todo/a", bytes("1"))
        router.onPeerMessage("/todo/a", bytes("2"))
        router.onPeerMessage("/todo/a", bytes("3"))
        val fake = FakeDownstream()
        router.register("todo", fake)
        assertEquals(listOf("2", "3"), fake.messages.map { it.second.decodeToString() })
        assertEquals(1, router.countersSnapshot()["todo"]?.queuedDropped)
    }

    @Test
    fun `local traffic must be namespaced under the sender appId`() {
        val upstream = FakeUpstream()
        val router = ConduitRouter(upstream = upstream)
        val fake = FakeDownstream()
        router.register("clock", fake)
        assertTrue(router.onLocalMessage("clock", "/clock/op", bytes("x"), false))
        assertFalse(router.onLocalMessage("clock", "/notes/op", bytes("x"), false))
        assertFalse(router.onLocalData("clock", "/notes/snap", bytes("x")))
        assertEquals(1, upstream.messages.size)
        assertEquals(0, upstream.data.size)
    }

    @Test
    fun `peer data updates cache and status fans out to all clients`() {
        val router = ConduitRouter(upstream = FakeUpstream())
        val clock = FakeDownstream()
        val notes = FakeDownstream()
        router.register("clock", clock)
        router.register("notes", notes)
        router.onPeerData("/clock/snapshot", bytes("s"))
        assertEquals(1, clock.data.size)
        assertEquals(0, notes.data.size)
        router.setLinkStatus(ConduitProtocol.STATUS_FAILED, null, "gone")
        assertEquals(ConduitProtocol.STATUS_FAILED, clock.statuses.last())
        assertEquals(ConduitProtocol.STATUS_FAILED, notes.statuses.last())
        router.unregister("clock")
        assertFalse(router.isRegistered("clock"))
        assertEquals(setOf("notes"), router.registeredApps())
    }

    @Test
    fun `registration records the caller package and restored data replays`() {
        val router = ConduitRouter(upstream = FakeUpstream())
        router.restoreCachedData(mapOf(("clock" to "/clock/snapshot") to bytes("persisted")))
        val fake = FakeDownstream()
        router.register("clock", fake, "com.vayunmathur.clock")
        assertEquals(mapOf("clock" to "com.vayunmathur.clock"), router.registeredPackages())
        assertEquals("persisted", fake.data.single().second.decodeToString())
        assertEquals(1, router.cachedDataSnapshot().size)
    }

    @Test
    fun `stream open is refused for unregistered app and routed when registered`() {
        val router = ConduitRouter(upstream = FakeUpstream())
        val header = StreamHeader(3, "abc")
        assertFalse(router.onPeerStreamOpen(7, "/camera/stream", header))
        val fake = FakeDownstream()
        router.register("camera", fake)
        assertTrue(router.onPeerStreamOpen(7, "/camera/stream", header))
        assertEquals(listOf(7L), fake.streamOpens)
        fake.acceptStreams = false
        assertFalse(router.onPeerStreamOpen(8, "/camera/stream", header))
    }
}
