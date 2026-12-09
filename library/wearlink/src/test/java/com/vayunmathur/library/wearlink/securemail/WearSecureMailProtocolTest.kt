package com.vayunmathur.library.wearlink.securemail

import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearSecureMailProtocolTest {
    @Test
    fun `snapshot redacts sender for encrypted messages and keeps sender only for unencrypted`() {
        val candidates =
            listOf(
                WearSecureMessage(
                    id = "enc-1",
                    sender = "secret-pgp-sender@example.org",
                    dateMillis = 2_000L,
                    isRead = false,
                    folder = "INBOX",
                    hasDecryptedBody = true,
                    unencrypted = false,
                ),
                WearSecureMessage(
                    id = "plain-1",
                    sender = "plain-sender@example.org",
                    dateMillis = 1_000L,
                    isRead = true,
                    folder = "INBOX",
                    hasDecryptedBody = false,
                    unencrypted = true,
                ),
            )
        val snap = buildWearSecureMailSnapshot(candidates, generatedAtMillis = 1_700_000_000_000L)
        assertEquals(2, snap.messages.size)
        assertEquals("", snap.messages[0].sender)
        assertFalse(snap.messages[0].unencrypted)
        assertEquals("plain-sender@example.org", snap.messages[1].sender)
        assertTrue(snap.messages[1].unencrypted)

        val encoded = WearSecureMailProtocol.json.encodeToString(snap)
        assertFalse(encoded.contains("secret-pgp-sender@example.org"))
        assertTrue(encoded.contains("plain-sender@example.org"))
    }

    @Test
    fun `op round-trips createdAtMillis and decodes legacy json without it`() {
        val op =
            WearSecureMailOp(
                kind = WearSecureMailOpKind.MARK_READ,
                messageId = "msg-7",
                read = true,
                createdAtMillis = 1_700_000_000_500L,
            )
        val encoded = WearSecureMailProtocol.json.encodeToString(op)
        assertEquals(op, WearSecureMailProtocol.json.decodeFromString<WearSecureMailOp>(encoded))

        val legacyJson = """{"kind":"MARK_READ","messageId":"msg-7","read":true}"""
        val decodedLegacy = WearSecureMailProtocol.json.decodeFromString<WearSecureMailOp>(legacyJson)
        assertEquals(0L, decodedLegacy.createdAtMillis)
        assertEquals("msg-7", decodedLegacy.messageId)
        assertTrue(decodedLegacy.read)
    }
}
