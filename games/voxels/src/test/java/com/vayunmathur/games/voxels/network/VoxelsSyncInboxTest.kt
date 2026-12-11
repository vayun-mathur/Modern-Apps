package com.vayunmathur.games.voxels.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoxelsSyncInboxTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class EnvelopeProbe(val kind: String = "")

    @Test fun `join request carries req discriminator on the wire`() {
        val req = VoxelsSync.JoinRequest(worldId = "w1", requesterId = "dev9", name = "Bob")
        val wire = json.encodeToString(req)
        assertTrue(wire.contains("\"kind\":\"req\""), "kind discriminator missing from wire: $wire")
        assertEquals("req", json.decodeFromString<EnvelopeProbe>(wire).kind)
    }

    @Test fun `inbox sorts new and legacy join requests as requests, not invites`() {
        val req = VoxelsSync.JoinRequest(worldId = "w1", requesterId = "dev9", name = "Bob")
        val newWire = json.encodeToString(req)
        // Wire sealed by builds that omitted the default-valued kind (the inbox is
        // pulled from 0, so these blobs are re-read on every refresh).
        val legacyWire = """{"worldId":"w1","requesterId":"dev9","name":"Bob"}"""
        assertEquals(
            VoxelsSync.InboxItem.RequestItem(req),
            VoxelsSync.parseInboxItem(newWire),
        )
        assertEquals(
            VoxelsSync.InboxItem.RequestItem(req),
            VoxelsSync.parseInboxItem(legacyWire),
        )
    }

    @Test fun `inbox sorts invites as invites and drops garbage`() {
        val invite = VoxelsSync.Invite("w1", "a2V5", "World", 7, VoxelsRoles.EDITOR, "ownerKey", "dev0")
        assertEquals(
            VoxelsSync.InboxItem.InviteItem(invite),
            VoxelsSync.parseInboxItem(json.encodeToString(invite)),
        )
        assertNull(VoxelsSync.parseInboxItem("not json"))
        assertNull(VoxelsSync.parseInboxItem("""{"worldId":"w1"}"""))
        // Untrusted inbox items with blank ids, non-Base64 keys, or unknown roles are dropped.
        assertNull(VoxelsSync.parseInboxItem("""{"worldId":"","key":"a2V5","name":"W"}"""))
        assertNull(VoxelsSync.parseInboxItem("""{"worldId":"w1","key":"!!!not-b64!!!","name":"W"}"""))
        assertNull(VoxelsSync.parseInboxItem("""{"worldId":"w1","key":"a2V5","name":"W","role":"admin"}"""))
        assertNull(VoxelsSync.parseInboxItem("""{"kind":"req","worldId":"","requesterId":"dev9"}"""))
        assertNull(VoxelsSync.parseInboxItem("""{"kind":"req","worldId":"w1","requesterId":""}"""))
    }
}
