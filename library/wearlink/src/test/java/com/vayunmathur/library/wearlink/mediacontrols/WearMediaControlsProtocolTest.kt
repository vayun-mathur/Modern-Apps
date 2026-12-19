package com.vayunmathur.library.wearlink.mediacontrols

import com.vayunmathur.library.wearlink.StreamHeader
import com.vayunmathur.library.wearlink.conduit.ConduitDownstream
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitRouter
import com.vayunmathur.library.wearlink.conduit.ConduitUpstream
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearMediaControlsProtocolTest {
    @Test
    fun `state round trips and selects active`() {
        val state =
            MediaControlsState(
                sessions = listOf(MediaSessionSnapshot(id = "a", title = "Song", canPause = true)),
                activeSessionId = "a",
                listenerGranted = true,
                volume = 3,
                maxVolume = 15,
                generation = 7L,
            )
        val decoded =
            WearMediaControlsProtocol.json.decodeFromString<MediaControlsState>(
                WearMediaControlsProtocol.json.encodeToString(state),
            )
        assertEquals(state, decoded)
        assertEquals("Song", decoded.active?.title)
    }

    @Test
    fun `reduce selects session and clamps volume`() {
        val state =
            MediaControlsState(
                sessions = listOf(MediaSessionSnapshot(id = "a"), MediaSessionSnapshot(id = "b")),
                activeSessionId = "a",
                maxVolume = 10,
                volume = 9,
            )
        assertEquals(
            "b",
            reduceMediaState(state, MediaControlOp(MediaOpKind.SELECT_SESSION, sessionId = "b")).activeSessionId,
        )
        assertEquals(10, reduceMediaState(state, MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = 5)).volume)
        assertTrue(rotaryVolumeDelta(99) == 5)

        // Negative maxVolume or Int-overflowing delta must never crash.
        val negMax = state.copy(maxVolume = -1, volume = 5)
        assertEquals(0, reduceMediaState(negMax, MediaControlOp(MediaOpKind.SET_VOLUME, volume = 3)).volume)
        assertEquals(0, reduceMediaState(negMax, MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = 1)).volume)
        assertEquals(
            10,
            reduceMediaState(state, MediaControlOp(MediaOpKind.ADJUST_VOLUME, volumeDelta = Int.MAX_VALUE)).volume,
        )
    }

    @Test
    fun `appId is the route key of all media controls paths`() {
        // The conduit routes by first path segment, so both Watch
        // halves must register this appId and publish/send on exactly
        // these paths or the host drops the traffic as unowned.
        assertEquals("mediacontrols", WearMediaControlsProtocol.APP_ID)
        assertEquals("/mediacontrols/state", WearMediaControlsProtocol.STATE_PATH)
        assertEquals("/mediacontrols/artwork", WearMediaControlsProtocol.ARTWORK_PATH)
        assertEquals("/mediacontrols/op", WearMediaControlsProtocol.OP_PATH)
        assertEquals(
            WearMediaControlsProtocol.APP_ID,
            ConduitProtocol.routeKey(WearMediaControlsProtocol.STATE_PATH),
        )
        assertEquals(
            WearMediaControlsProtocol.APP_ID,
            ConduitProtocol.routeKey(WearMediaControlsProtocol.ARTWORK_PATH),
        )
        assertEquals(WearMediaControlsProtocol.APP_ID, ConduitProtocol.routeKey(WearMediaControlsProtocol.OP_PATH))
        assertTrue(ConduitProtocol.owns(WearMediaControlsProtocol.APP_ID, WearMediaControlsProtocol.STATE_PATH))
        assertTrue(ConduitProtocol.owns(WearMediaControlsProtocol.APP_ID, WearMediaControlsProtocol.ARTWORK_PATH))
        assertTrue(ConduitProtocol.owns(WearMediaControlsProtocol.APP_ID, WearMediaControlsProtocol.OP_PATH))
    }

    @Test
    fun `legacy snapshot json without artworkHash decodes with empty default`() {
        val legacyJson =
            """{"sessions":[{"id":"s1","title":"Old Song","isPlaying":true}],"activeSessionId":"s1","listenerGranted":true}"""
        val decoded = WearMediaControlsProtocol.json.decodeFromString<MediaControlsState>(legacyJson)
        assertEquals("", decoded.active?.artworkHash)
        assertEquals("Old Song", decoded.active?.title)
    }

    @Test
    fun `artwork payload round trips and rejects empty, malformed, or oversized inputs`() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val hash = computeArtworkHash(jpeg)
        assertEquals(32, hash.length)
        assertEquals(hash, computeArtworkHash(jpeg))
        assertEquals("", computeArtworkHash(ByteArray(0)))

        val payload = MediaArtworkPayload(sessionId = "session-1", artworkHash = hash, jpegBytes = jpeg)
        val encoded = encodeMediaArtwork(payload)
        assertTrue(encoded.isNotEmpty())
        assertEquals(payload, decodeMediaArtwork(encoded))

        // Empty artwork / clear bytes decode to null.
        assertEquals(null, decodeMediaArtwork(ByteArray(0)))
        assertTrue(encodeMediaArtwork(MediaArtworkPayload("", hash, jpeg)).isEmpty())
        assertTrue(encodeMediaArtwork(MediaArtworkPayload("s1", hash, ByteArray(0))).isEmpty())

        // Oversized JPEG is rejected on both encode and decode.
        val oversized = ByteArray(WearMediaControlsProtocol.MAX_ARTWORK_BYTES + 1) { 0x5A }
        assertTrue(encodeMediaArtwork(MediaArtworkPayload("s1", "h", oversized)).isEmpty())

        // Wrong version or truncated frames return null instead of throwing.
        val badVersion = encoded.copyOf().also { it[0] = 2 }
        assertEquals(null, decodeMediaArtwork(badVersion))
        assertEquals(null, decodeMediaArtwork(encoded.copyOf(3)))
        assertEquals(null, decodeMediaArtwork(encoded.copyOf(encoded.size - jpeg.size)))
    }

    private class FakeDownstream : ConduitDownstream {
        val messages = mutableListOf<Pair<String, String>>()
        val data = mutableListOf<Pair<String, String>>()

        override fun deliverMessage(
            path: String,
            body: ByteArray,
        ): Boolean {
            messages.add(path to body.decodeToString())
            return true
        }

        override fun deliverData(
            path: String,
            body: ByteArray,
        ): Boolean {
            data.add(path to body.decodeToString())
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

    private class FakeUpstream : ConduitUpstream {
        val messages = mutableListOf<Pair<String, String>>()
        val data = mutableListOf<Pair<String, String>>()

        override fun sendMessage(
            path: String,
            body: ByteArray,
            requireAck: Boolean,
        ): Boolean {
            messages.add(path to body.decodeToString())
            return true
        }

        override fun putData(
            path: String,
            body: ByteArray,
        ): Boolean {
            data.add(path to body.decodeToString())
            return true
        }

        override fun sendStream(
            path: String,
            header: StreamHeader,
            chunks: List<ByteArray>,
        ): Boolean = true
    }

    @Test
    fun `registered bridges exchange the snapshot and an op end to end`() {
        // Phone host: the phone bridge registers mediacontrols and
        // publishes the snapshot as local data under STATE_PATH.
        val phoneUpstream = FakeUpstream()
        val phoneRouter = ConduitRouter(upstream = phoneUpstream)
        val phoneClient = FakeDownstream()
        val state =
            MediaControlsState(
                sessions = listOf(MediaSessionSnapshot(id = "s1", title = "Song", isPlaying = true)),
                activeSessionId = "s1",
                listenerGranted = true,
                volume = 4,
                maxVolume = 15,
                generation = 3L,
            )
        val stateJson = WearMediaControlsProtocol.json.encodeToString(state)
        // Before registration the host has no mediacontrols client:
        // a peer op queues instead of being delivered (the failure
        // the phone ConduitService start fixes in production).
        assertFalse(phoneRouter.isRegistered(WearMediaControlsProtocol.APP_ID))
        phoneRouter.register(WearMediaControlsProtocol.APP_ID, phoneClient, "com.vayunmathur.watch")
        assertTrue(phoneRouter.isRegistered(WearMediaControlsProtocol.APP_ID))
        assertEquals(
            mapOf(WearMediaControlsProtocol.APP_ID to "com.vayunmathur.watch"),
            phoneRouter.registeredPackages(),
        )
        assertTrue(
            phoneRouter.onLocalData(
                WearMediaControlsProtocol.APP_ID,
                WearMediaControlsProtocol.STATE_PATH,
                stateJson.encodeToByteArray(),
            ),
        )
        assertEquals(listOf(WearMediaControlsProtocol.STATE_PATH to stateJson), phoneUpstream.data)

        // Watch host: the same snapshot arrives from the peer and is
        // delivered only to the registered mediacontrols client.
        val watchUpstream = FakeUpstream()
        val watchRouter = ConduitRouter(upstream = watchUpstream)
        val watchClient = FakeDownstream()
        val otherClient = FakeDownstream()
        watchRouter.register(WearMediaControlsProtocol.APP_ID, watchClient, "com.vayunmathur.watch")
        watchRouter.register("clock", otherClient, "com.vayunmathur.watch")
        watchRouter.onPeerData(WearMediaControlsProtocol.STATE_PATH, stateJson.encodeToByteArray())
        assertEquals(listOf(WearMediaControlsProtocol.STATE_PATH to stateJson), watchClient.data)
        assertTrue(otherClient.data.isEmpty())
        assertEquals(
            state,
            WearMediaControlsProtocol.json.decodeFromString<MediaControlsState>(watchClient.data.single().second),
        )

        // Back the other way: a watch op under OP_PATH reaches the
        // phone client registered for mediacontrols.
        val op = MediaControlOp(MediaOpKind.PLAY_PAUSE, sessionId = "s1")
        val opJson = WearMediaControlsProtocol.json.encodeToString(op)
        assertTrue(
            watchRouter.onLocalMessage(
                WearMediaControlsProtocol.APP_ID,
                WearMediaControlsProtocol.OP_PATH,
                opJson.encodeToByteArray(),
                false,
            ),
        )
        assertEquals(listOf(WearMediaControlsProtocol.OP_PATH to opJson), watchUpstream.messages)
        phoneRouter.onPeerMessage(WearMediaControlsProtocol.OP_PATH, opJson.encodeToByteArray())
        assertEquals(listOf(WearMediaControlsProtocol.OP_PATH to opJson), phoneClient.messages)
        assertEquals(
            op,
            WearMediaControlsProtocol.json.decodeFromString<MediaControlOp>(phoneClient.messages.single().second),
        )
    }

    @Test
    fun `snapshot published while the watch is unregistered replays on registration`() {
        val watchRouter = ConduitRouter(upstream = FakeUpstream())
        val stateJson =
            WearMediaControlsProtocol.json.encodeToString(
                MediaControlsState(listenerGranted = true, generation = 9L),
            )
        watchRouter.onPeerData(WearMediaControlsProtocol.STATE_PATH, stateJson.encodeToByteArray())
        val lateClient = FakeDownstream()
        watchRouter.register(WearMediaControlsProtocol.APP_ID, lateClient, "com.vayunmathur.watch")
        assertEquals(listOf(WearMediaControlsProtocol.STATE_PATH to stateJson), lateClient.data)
    }

    @Test
    fun `pending op queue drains in order and is bounded`() {
        val queue = MediaOpQueue(maxPending = 2)
        queue.offer(MediaControlOp(MediaOpKind.PLAY))
        queue.offer(MediaControlOp(MediaOpKind.PAUSE))
        queue.offer(MediaControlOp(MediaOpKind.SKIP_NEXT))
        assertEquals(2, queue.size())
        assertEquals(
            listOf(MediaOpKind.PAUSE, MediaOpKind.SKIP_NEXT),
            queue.drain().map { it.kind },
        )
        assertEquals(0, queue.size())
        assertTrue(queue.drain().isEmpty())
        assertEquals(16, MediaOpQueue.MAX_PENDING_OPS)
    }
}
