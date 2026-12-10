package com.vayunmathur.library.wearlink.conduit

import com.vayunmathur.library.wearlink.StreamHeader
import java.io.File
import java.nio.file.Files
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
    fun `open-on-phone is delivered to a registered app but never queued stale`() {
        val router = ConduitRouter(upstream = FakeUpstream())
        // No registration: the host wakes the app by broadcast instead, so
        // a later registration must not replay this as a stale launch.
        router.onPeerMessage("/notes/open-on-phone", bytes("note-1"))
        val late = FakeDownstream()
        router.register("notes", late)
        assertEquals(emptyList(), late.messages.map { it.first })
        // Registered: delivered at once through the normal message path.
        router.onPeerMessage("/notes/open-on-phone", bytes("note-2"))
        assertEquals(listOf("/notes/open-on-phone"), late.messages.map { it.first })
        assertEquals(
            "note-2",
            late.messages
                .single()
                .second
                .decodeToString(),
        )
        // Non-open messages for unregistered apps still queue as before.
        router.onPeerMessage("/todo/op", bytes("op"))
        val todo = FakeDownstream()
        router.register("todo", todo)
        assertEquals(listOf("/todo/op"), todo.messages.map { it.first })
    }

    @Test
    fun `camera open op is never queued stale`() {
        val router = ConduitRouter(upstream = FakeUpstream())
        val openOp =
            com.vayunmathur.library.wearlink.camera
                .encodeWearCameraOp(
                    com.vayunmathur.library.wearlink.camera
                        .WearCameraOp(com.vayunmathur.library.wearlink.camera.WearOpKind.OPEN_ON_PHONE),
                )
        router.onPeerMessage(com.vayunmathur.library.wearlink.camera.WearCameraProtocol.OP_PATH, openOp)
        val late = FakeDownstream()
        router.register("camera", late)
        assertEquals(emptyList(), late.messages.map { it.first })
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
        assertEquals(
            "persisted",
            fake.data
                .single()
                .second
                .decodeToString(),
        )
        assertEquals(1, router.cachedDataSnapshot().size)
    }

    /**
     * A downstream that drops another registration while delivering, the
     * unit-level mirror of ConduitHost.ClientDownstream.send() unregistering
     * a dead client from inside deliverStatus (RemoteException path).
     */
    private class UnregisteringDownstream(
        private val router: ConduitRouter,
        private val otherAppId: String,
    ) : ConduitDownstream {
        val statuses = mutableListOf<String>()

        /** Set after registration (register() itself replays a status). */
        var armed = false

        override fun deliverMessage(
            path: String,
            body: ByteArray,
        ): Boolean = true

        override fun deliverData(
            path: String,
            body: ByteArray,
        ): Boolean = true

        override fun deliverStatus(
            state: String,
            peerLabel: String?,
            reason: String?,
        ): Boolean {
            statuses.add(state)
            if (armed) router.unregister(otherAppId)
            return true
        }

        override fun deliverStreamOpen(
            streamId: Long,
            path: String,
            header: StreamHeader,
        ): Boolean = true

        override fun deliverStreamChunk(
            streamId: Long,
            body: ByteArray,
        ): Boolean = true

        override fun deliverStreamClose(
            streamId: Long,
            verified: Boolean,
        ): Boolean = true
    }

    @Test
    fun `status fan-out survives clients unregistering each other during delivery`() {
        val router = ConduitRouter(upstream = FakeUpstream())
        val clock = UnregisteringDownstream(router, "notes")
        val notes = UnregisteringDownstream(router, "clock")
        router.register("clock", clock)
        router.register("notes", notes)
        clock.armed = true
        notes.armed = true
        clock.statuses.clear()
        notes.statuses.clear()
        // Each delivery removes the other registration mid-iteration (the
        // dead-Messenger path in the conduit host). Pre-fix this throws
        // ConcurrentModificationException from the clients iteration.
        router.setLinkStatus(ConduitProtocol.STATUS_CONNECTED, "watch", null)
        assertEquals(listOf(ConduitProtocol.STATUS_CONNECTED), clock.statuses)
        assertEquals(listOf(ConduitProtocol.STATUS_CONNECTED), notes.statuses)
        assertEquals(emptySet(), router.registeredApps())
    }

    @Test
    fun `register replay survives data cache mutation during replay`() {
        val router = ConduitRouter(upstream = FakeUpstream())
        router.onPeerData("/clock/a", bytes("a"))
        router.onPeerData("/clock/b", bytes("b"))
        // Downstream that publishes new data for its own app while the
        // router is replaying the cache into it (dataCache grows under the
        // replay iteration). Pre-fix this throws CME.
        val delivered = mutableListOf<String>()
        val downstream =
            object : ConduitDownstream {
                override fun deliverMessage(
                    path: String,
                    body: ByteArray,
                ): Boolean = true

                override fun deliverData(
                    path: String,
                    body: ByteArray,
                ): Boolean {
                    delivered.add(path)
                    if (delivered.size == 1) {
                        router.onLocalData("clock", "/clock/extra", bytes("x"))
                    }
                    return true
                }

                override fun deliverStatus(
                    state: String,
                    peerLabel: String?,
                    reason: String?,
                ): Boolean = true

                override fun deliverStreamOpen(
                    streamId: Long,
                    path: String,
                    header: StreamHeader,
                ): Boolean = true

                override fun deliverStreamChunk(
                    streamId: Long,
                    body: ByteArray,
                ): Boolean = true

                override fun deliverStreamClose(
                    streamId: Long,
                    verified: Boolean,
                ): Boolean = true
            }
        router.register("clock", downstream)
        assertEquals(listOf("/clock/a", "/clock/b"), delivered.sorted())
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

    @Test
    fun `peer message delivery failure queues non-open message and returns false`() {
        val router = ConduitRouter(upstream = FakeUpstream())
        var shouldFail = true
        val flaky =
            object : ConduitDownstream {
                val delivered = mutableListOf<String>()

                override fun deliverMessage(
                    path: String,
                    body: ByteArray,
                ): Boolean {
                    if (shouldFail) return false
                    delivered.add(path)
                    return true
                }

                override fun deliverData(
                    path: String,
                    body: ByteArray,
                ): Boolean = true

                override fun deliverStatus(
                    state: String,
                    peerLabel: String?,
                    reason: String?,
                ): Boolean = true

                override fun deliverStreamOpen(
                    streamId: Long,
                    path: String,
                    header: StreamHeader,
                ): Boolean = true

                override fun deliverStreamChunk(
                    streamId: Long,
                    body: ByteArray,
                ): Boolean = true

                override fun deliverStreamClose(
                    streamId: Long,
                    verified: Boolean,
                ): Boolean = true
            }
        router.register("todo", flaky)
        assertFalse(router.onPeerMessage("/todo/op", bytes("op-1")))
        assertFalse(router.onPeerMessage("/todo/open-on-phone", bytes("id-1")))

        // Re-registering with a healthy client replays the non-open message
        // that failed delivery, while the open-on-phone request was never queued.
        shouldFail = false
        val recovered = FakeDownstream()
        router.register("todo", recovered)
        assertEquals(listOf("/todo/op"), recovered.messages.map { it.first })
        assertTrue(router.onPeerMessage("/todo/open-on-phone", bytes("id-2")))
    }

    @Test
    fun `register preserves queued messages when data or message replay fails`() {
        val router = ConduitRouter(upstream = FakeUpstream())
        router.onPeerData("/notes/snapshot", bytes("snap"))
        router.onPeerMessage("/notes/op", bytes("m1"))
        router.onPeerMessage("/notes/op", bytes("m2"))
        router.onPeerMessage("/notes/op", bytes("m3"))

        // Data delivery fails: all 3 queued messages must remain intact.
        val failData =
            object : ConduitDownstream {
                override fun deliverMessage(
                    path: String,
                    body: ByteArray,
                ): Boolean = true

                override fun deliverData(
                    path: String,
                    body: ByteArray,
                ): Boolean = false

                override fun deliverStatus(
                    state: String,
                    peerLabel: String?,
                    reason: String?,
                ): Boolean = true

                override fun deliverStreamOpen(
                    streamId: Long,
                    path: String,
                    header: StreamHeader,
                ): Boolean = true

                override fun deliverStreamChunk(
                    streamId: Long,
                    body: ByteArray,
                ): Boolean = true

                override fun deliverStreamClose(
                    streamId: Long,
                    verified: Boolean,
                ): Boolean = true
            }
        router.register("notes", failData)

        // Second client accepts data and message 1, then fails on message 2.
        var deliveredCount = 0
        val failSecondMsg =
            object : ConduitDownstream {
                override fun deliverMessage(
                    path: String,
                    body: ByteArray,
                ): Boolean {
                    deliveredCount++
                    return deliveredCount == 1
                }

                override fun deliverData(
                    path: String,
                    body: ByteArray,
                ): Boolean = true

                override fun deliverStatus(
                    state: String,
                    peerLabel: String?,
                    reason: String?,
                ): Boolean = true

                override fun deliverStreamOpen(
                    streamId: Long,
                    path: String,
                    header: StreamHeader,
                ): Boolean = true

                override fun deliverStreamChunk(
                    streamId: Long,
                    body: ByteArray,
                ): Boolean = true

                override fun deliverStreamClose(
                    streamId: Long,
                    verified: Boolean,
                ): Boolean = true
            }
        router.register("notes", failSecondMsg)

        // Third healthy client must still receive messages 2 and 3.
        val healthy = FakeDownstream()
        router.register("notes", healthy)
        assertEquals(listOf("m2", "m3"), healthy.messages.map { it.second.decodeToString() })
    }

    @Test
    fun `identity-checked unregister does not drop a newer registration`() {
        val router = ConduitRouter(upstream = FakeUpstream())
        val first = FakeDownstream()
        val second = FakeDownstream()
        router.register("clock", first)
        router.register("clock", second)
        assertFalse(router.unregister("clock", expectedDownstream = first))
        assertTrue(router.isRegistered("clock"))
        assertTrue(router.onPeerMessage("/clock/op", bytes("still-alive")))
        assertEquals(1, second.messages.size)
        assertTrue(router.unregister("clock", expectedDownstream = second))
        assertFalse(router.isRegistered("clock"))
    }

    @Test
    fun `outbound streams isolate clients with colliding streamIds, spool to disk, and clean up on unregister`() {
        val spoolDir = Files.createTempDirectory("conduit-spool").toFile()
        val receivedFiles = mutableListOf<Pair<String, ByteArray>>()
        val upstream =
            object : ConduitUpstream {
                override fun sendMessage(
                    path: String,
                    body: ByteArray,
                    requireAck: Boolean,
                ): Boolean = true

                override fun putData(
                    path: String,
                    body: ByteArray,
                ): Boolean = true

                override fun sendStream(
                    path: String,
                    header: StreamHeader,
                    chunks: List<ByteArray>,
                ): Boolean = true

                override fun sendStreamFile(
                    path: String,
                    header: StreamHeader,
                    file: File,
                ): Boolean {
                    receivedFiles.add(path to file.readBytes())
                    file.delete()
                    return true
                }
            }
        val router = ConduitRouter(upstream = upstream, streamSpoolDir = spoolDir)
        router.register("appstore", FakeDownstream())
        router.register("camera", FakeDownstream())

        // Both apps open streamId = 1 simultaneously.
        assertTrue(router.onLocalStreamOpen("appstore", 1L, "/appstore/apk", StreamHeader(6, "sha-a")))
        assertTrue(router.onLocalStreamOpen("camera", 1L, "/camera/blob", StreamHeader(4, "sha-c")))
        assertEquals(2, router.activeOutboundStreamCount())

        // Cross-app hijack using another appId fails.
        assertFalse(router.onLocalStreamChunk("notes", 1L, bytes("bad")))
        assertFalse(router.onLocalStreamClose("notes", 1L))

        // Appending chunks to each stream stays isolated.
        assertTrue(router.onLocalStreamChunk("appstore", 1L, bytes("abc")))
        assertTrue(router.onLocalStreamChunk("camera", 1L, bytes("1234")))
        assertTrue(router.onLocalStreamChunk("appstore", 1L, bytes("def")))

        // Unregistering camera aborts its in-flight stream and deletes its spool file.
        router.unregister("camera")
        assertEquals(1, router.activeOutboundStreamCount())
        assertFalse(router.onLocalStreamClose("camera", 1L))

        // Closing appstore delivers its intact disk-spooled bytes.
        assertTrue(router.onLocalStreamClose("appstore", 1L))
        assertEquals(0, router.activeOutboundStreamCount())
        assertEquals(1, receivedFiles.size)
        assertEquals("/appstore/apk", receivedFiles.single().first)
        assertEquals(
            "abcdef",
            receivedFiles
                .single()
                .second
                .decodeToString(),
        )
        assertEquals(
            emptyList<File>(),
            spoolDir
                .listFiles()
                ?.toList()
                .orEmpty(),
        )

        // onLocalStreamFile rejects cross-app path and deletes the file.
        val foreign = File(spoolDir, "foreign.bin").apply { writeBytes(bytes("x")) }
        assertFalse(router.onLocalStreamFile("appstore", "/camera/x", StreamHeader(1, "s"), foreign))
        assertFalse(foreign.exists())
        spoolDir.deleteRecursively()
    }

    @Test
    fun `router dataCache enforces item and byte caps matching ConduitDataStore`() {
        val router = ConduitRouter(upstream = FakeUpstream(), maxDataItems = 2, maxDataBytes = 10)
        router.onPeerData("/a/1", ByteArray(4))
        router.onPeerData("/b/1", ByteArray(4))
        router.onPeerData("/c/1", ByteArray(4))
        assertEquals(setOf("b" to "/b/1", "c" to "/c/1"), router.cachedDataSnapshot().keys)

        // Byte cap evicts oldest when inserting a larger item.
        router.onPeerData("/d/1", ByteArray(7))
        assertEquals(setOf("d" to "/d/1"), router.cachedDataSnapshot().keys)
    }

    @Test
    fun `restoreCachedData does not clobber fresher live data`() {
        val router = ConduitRouter(upstream = FakeUpstream())
        router.onPeerData("/notes/snap", bytes("live-v2"))
        router.restoreCachedData(
            mapOf(
                ("notes" to "/notes/snap") to bytes("stale-v1"),
                ("clock" to "/clock/snap") to bytes("restored-clock"),
            ),
        )
        val snap = router.cachedDataSnapshot()
        assertEquals("live-v2", snap["notes" to "/notes/snap"]?.decodeToString())
        assertEquals("restored-clock", snap["clock" to "/clock/snap"]?.decodeToString())
    }

    @Test
    fun `outbound stream rejects oversized chunks, truncated close, and excessive concurrent streams`() {
        val spoolDir = Files.createTempDirectory("conduit-spool-bounds").toFile()
        val router = ConduitRouter(upstream = FakeUpstream(), streamSpoolDir = spoolDir)
        router.register("appstore", FakeDownstream())

        // Chunk exceeding declared header.totalSize aborts stream and deletes spool file.
        assertTrue(router.onLocalStreamOpen("appstore", 1L, "/appstore/a", StreamHeader(4, "sha")))
        assertFalse(router.onLocalStreamChunk("appstore", 1L, bytes("12345")))
        assertEquals(0, router.activeOutboundStreamCount())
        assertEquals(emptyList<File>(), spoolDir.listFiles()?.toList().orEmpty())

        // Truncated close (bytesWritten < totalSize) aborts stream and deletes spool file.
        assertTrue(router.onLocalStreamOpen("appstore", 2L, "/appstore/b", StreamHeader(6, "sha")))
        assertTrue(router.onLocalStreamChunk("appstore", 2L, bytes("123")))
        assertFalse(router.onLocalStreamClose("appstore", 2L))
        assertEquals(0, router.activeOutboundStreamCount())
        assertEquals(emptyList<File>(), spoolDir.listFiles()?.toList().orEmpty())

        // Cap concurrent outbound streams per app.
        for (i in 1L..ConduitRouter.MAX_OUTBOUND_STREAMS_PER_APP) {
            assertTrue(router.onLocalStreamOpen("appstore", i, "/appstore/s$i", StreamHeader(1, "sha")))
        }
        assertFalse(
            router.onLocalStreamOpen(
                "appstore",
                ConduitRouter.MAX_OUTBOUND_STREAMS_PER_APP + 1L,
                "/appstore/extra",
                StreamHeader(1, "sha"),
            ),
        )
        // Re-registering with a new downstream aborts old outbound streams and cleans up spool files.
        router.register("appstore", FakeDownstream())
        assertEquals(0, router.activeOutboundStreamCount())
        assertEquals(emptyList<File>(), spoolDir.listFiles()?.toList().orEmpty())
        spoolDir.deleteRecursively()
    }

    @Test
    fun `onPeerStreamChunk failure aborts stream and notifies client with verified false`() {
        val router = ConduitRouter(upstream = FakeUpstream())
        val closeVerdicts = mutableListOf<Boolean>()
        val failingChunkClient =
            object : ConduitDownstream {
                override fun deliverMessage(path: String, body: ByteArray): Boolean = true

                override fun deliverData(path: String, body: ByteArray): Boolean = true

                override fun deliverStatus(state: String, peerLabel: String?, reason: String?): Boolean = true

                override fun deliverStreamOpen(streamId: Long, path: String, header: StreamHeader): Boolean = true

                override fun deliverStreamChunk(streamId: Long, body: ByteArray): Boolean = false

                override fun deliverStreamClose(streamId: Long, verified: Boolean): Boolean {
                    closeVerdicts.add(verified)
                    return true
                }
            }
        router.register("appstore", failingChunkClient)
        assertTrue(router.onPeerStreamOpen(9L, "/appstore/apk", StreamHeader(4, "sha")))
        assertFalse(router.onPeerStreamChunk(9L, bytes("abcd")))
        assertEquals(listOf(false), closeVerdicts)
        // Subsequent close is ignored because stream was already aborted.
        router.onPeerStreamClose(9L, true)
        assertEquals(listOf(false), closeVerdicts)
    }
}
