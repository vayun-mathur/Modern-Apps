package com.vayunmathur.library.wearlink.email

import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WearEmailProtocolTest {
    @Test
    fun `op round-trips createdAtMillis and decodes legacy json without it`() {
        val op =
            WearEmailOp(
                kind = WearEmailOpKind.MARK_READ,
                messageId = "a@x|INBOX|42",
                accountEmail = "a@x",
                folderName = "INBOX",
                uid = 42L,
                read = true,
                createdAtMillis = 1_700_000_000_000L,
            )
        val encoded = WearEmailProtocol.json.encodeToString(op)
        assertEquals(op, WearEmailProtocol.json.decodeFromString<WearEmailOp>(encoded))

        val legacyJson =
            """{"kind":"MARK_READ","messageId":"a@x|INBOX|42","accountEmail":"a@x","folderName":"INBOX","uid":42,"read":true}"""
        val decodedLegacy = WearEmailProtocol.json.decodeFromString<WearEmailOp>(legacyJson)
        assertEquals(0L, decodedLegacy.createdAtMillis)
        assertEquals("a@x|INBOX|42", decodedLegacy.messageId)
        assertTrue(decodedLegacy.read)
    }

    @Test
    fun `snapshot sorts newest first and enforces caps`() {
        val msgs =
            (1..35).map { idx ->
                WearEmailMessage(
                    id = "a@x|INBOX|$idx",
                    accountEmail = "a@x",
                    folderName = "INBOX",
                    uid = idx.toLong(),
                    sender = "S".repeat(120),
                    subject = "Sub".repeat(60),
                    dateMillis = idx.toLong() * 1_000L,
                    isRead = false,
                    body = "x".repeat(5_000),
                )
            }
        val snap = buildWearEmailSnapshot(msgs, generatedAtMillis = 1_700_000_000_000L)
        assertTrue(snap.messages.size in 1..WearEmailProtocol.MAX_MESSAGES)
        assertTrue(snap.truncated)
        assertTrue(WearEmailProtocol.json.encodeToString(snap).encodeToByteArray().size <= WearEmailProtocol.MAX_JSON_BYTES)
        assertEquals(35_000L, snap.messages.first().dateMillis)
        assertTrue(snap.messages.all { it.sender.length <= WearEmailProtocol.MAX_SENDER_CHARS })
        assertTrue(snap.messages.all { it.subject.length <= WearEmailProtocol.MAX_SUBJECT_CHARS })
        assertTrue(snap.messages.all { it.body.length <= WearEmailProtocol.MAX_BODY_CHARS && it.bodyTruncated })
    }
}
