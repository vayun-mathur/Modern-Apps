package com.vayunmathur.communicate.domain

import com.vayunmathur.library.wearlink.WearLinkProtocol
import com.vayunmathur.library.wearlink.communicate.WearCallEntry
import com.vayunmathur.library.wearlink.communicate.WearCommLine
import com.vayunmathur.library.wearlink.communicate.WearCommOp
import com.vayunmathur.library.wearlink.communicate.WearCommunicateProtocol
import com.vayunmathur.library.wearlink.communicate.WearCommunicateSnapshot
import com.vayunmathur.library.wearlink.communicate.WearIncomingCall
import com.vayunmathur.library.wearlink.communicate.WearMessage
import com.vayunmathur.library.wearlink.communicate.WearOpKind
import com.vayunmathur.library.wearlink.communicate.WearOpResult
import com.vayunmathur.library.wearlink.communicate.WearThread
import com.vayunmathur.library.wearlink.communicate.WearVoicemail
import com.vayunmathur.library.wearlink.communicate.buildWearCommunicateSnapshot
import com.vayunmathur.library.wearlink.communicate.buildWearNewMessageAlert
import com.vayunmathur.library.wearlink.communicate.buildWearThreadPage
import com.vayunmathur.library.wearlink.communicate.mergeWearThreadPage
import com.vayunmathur.library.wearlink.communicate.pendingAfterResult
import com.vayunmathur.library.wearlink.communicate.sanitizeWearMessage
import com.vayunmathur.library.wearlink.communicate.sanitizeWearThread
import com.vayunmathur.library.wearlink.communicate.validWearReply
import com.vayunmathur.library.wearlink.communicate.wearThreadKey
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearCommunicateProtocolTest {

    private fun thread(
        key: String = "WhatsApp:abc",
        snippet: String = "Hi there",
        timestamp: Long = 900L,
        disappearing: Boolean = false,
        contentExcluded: Boolean = false,
    ) = WearThread(
        key = key,
        threadId = 7L,
        line = WearCommLine.WhatsApp,
        address = "+1555",
        displayName = "Alice",
        snippet = snippet,
        timestampMillis = timestamp,
        unreadCount = 2,
        disappearing = disappearing,
        contentExcluded = contentExcluded,
    )

    private fun message(
        id: String,
        ts: Long,
        body: String = "msg $id",
        disappearing: Boolean = false,
        contentExcluded: Boolean = false,
    ) = WearMessage(
        messageKey = id,
        threadKey = "WhatsApp:abc",
        body = body,
        timestampMillis = ts,
        disappearing = disappearing,
        contentExcluded = contentExcluded,
    )

    @Test
    fun goldenSnapshotJson() {
        val snapshot = WearCommunicateSnapshot(
            generatedAtMillis = 1_000L,
            threads = listOf(thread()),
        )
        assertEquals(
            """{"generatedAtMillis":1000,"threads":[{"key":"WhatsApp:abc","threadId":7,""" +
                """"line":"WhatsApp","address":"+1555","displayName":"Alice","snippet":"Hi there",""" +
                """"timestampMillis":900,"unreadCount":2}]}""",
            WearCommunicateProtocol.json.encodeToString(snapshot),
        )
    }

    @Test
    fun goldenOpJson() {
        val op = WearCommOp(
            opId = "op1",
            kind = WearOpKind.QuickReply,
            threadKey = "WhatsApp:abc",
            line = WearCommLine.WhatsApp,
            body = "OK",
        )
        assertEquals(
            """{"opId":"op1","kind":"QuickReply","threadKey":"WhatsApp:abc","line":"WhatsApp","body":"OK"}""",
            WearCommunicateProtocol.json.encodeToString(op),
        )
    }

    @Test
    fun snapshotRoundTrip() {
        val snapshot = buildWearCommunicateSnapshot(
            threads = listOf(thread()),
            calls = listOf(
                WearCallEntry(key = "Sim:1", phoneNumber = "+1555", type = "Missed", timestampMillis = 5L),
            ),
            voicemails = listOf(
                WearVoicemail(key = "Sim:2", phoneNumber = "+1555", timestampMillis = 4L, isRead = false),
            ),
            generatedAtMillis = 10L,
        )
        assertEquals(
            snapshot,
            WearCommunicateProtocol.json.decodeFromString<WearCommunicateSnapshot>(
                WearCommunicateProtocol.json.encodeToString(snapshot),
            ),
        )
        assertEquals(1, snapshot.voicemailUnreadCount)
    }

    @Test
    fun buildCapsCountsFieldsAndBytes() {
        val threads = (1..(WearCommunicateProtocol.MAX_THREADS + 20)).map {
            thread(key = "Sim:$it", snippet = "s".repeat(500), timestamp = it.toLong())
        }
        val snapshot = buildWearCommunicateSnapshot(threads, emptyList(), emptyList(), 0L)
        assertTrue(snapshot.notesSize() <= WearCommunicateProtocol.MAX_THREADS)
        assertTrue(snapshot.truncated)
        assertTrue(
            snapshot.threads.all {
                it.snippet.length == WearCommunicateProtocol.MAX_SNIPPET_CHARS
            },
        )
        val bytes = WearCommunicateProtocol.json.encodeToString(snapshot).encodeToByteArray().size
        assertTrue(bytes <= WearCommunicateProtocol.MAX_JSON_BYTES, "snapshot $bytes over cap")
        assertEquals("Sim:${WearCommunicateProtocol.MAX_THREADS + 20}", snapshot.threads.first().key)
    }

    private fun WearCommunicateSnapshot.notesSize() = threads.size

    @Test
    fun disappearingThreadExcludesSnippetEverywhere() {
        val snapshot = buildWearCommunicateSnapshot(
            threads = listOf(thread(snippet = "secret text", disappearing = true)),
            calls = emptyList(),
            voicemails = emptyList(),
            generatedAtMillis = 0L,
        )
        assertEquals("", snapshot.threads.single().snippet)
        assertTrue(snapshot.threads.single().contentExcluded)
        val alert = buildWearNewMessageAlert(snapshot.threads.single(), 1_000L)
        assertEquals("", alert.snippet)
        assertTrue(alert.contentExcluded)
        val encoded = WearCommunicateProtocol.json.encodeToString(snapshot)
        assertFalse(encoded.contains("secret text"), "disappearing snippet leaked: $encoded")
    }

    @Test
    fun contentExcludedFlagAloneClearsBodySnippetAndAlert() {
        val excludedThread = thread(snippet = "private snippet", disappearing = false, contentExcluded = true)
        val sanitizedThread = sanitizeWearThread(excludedThread)
        assertEquals("", sanitizedThread.snippet)
        assertTrue(sanitizedThread.contentExcluded)

        val alert = buildWearNewMessageAlert(excludedThread, 2_000L)
        assertEquals("", alert.snippet)
        assertTrue(alert.contentExcluded)

        val excludedMsg = message("m1", 100L, body = "private body", disappearing = false, contentExcluded = true)
            .copy(mediaLabel = "Photo")
        val sanitizedMsg = sanitizeWearMessage(excludedMsg)
        assertEquals("", sanitizedMsg.body)
        assertEquals(null, sanitizedMsg.mediaLabel)
        assertTrue(sanitizedMsg.contentExcluded)
        assertFalse(sanitizedMsg.bodyTruncated)

        val merged = mergeWearThreadPage(emptyList(), buildWearThreadPage("WhatsApp:abc", listOf(excludedMsg)))
        assertEquals("", merged.single().body)
        assertEquals(null, merged.single().mediaLabel)
    }

    @Test
    fun disappearingMessageExcludesBodyAndMedia() {
        val page = buildWearThreadPage(
            threadKey = "WhatsApp:abc",
            messages = listOf(
                message("m1", 100L, body = "secret body", disappearing = true)
                    .copy(mediaLabel = "Photo"),
            ),
        )
        val only = page.messages.single()
        assertEquals("", only.body)
        assertEquals(null, only.mediaLabel)
        assertTrue(only.contentExcluded)
        assertFalse(WearCommunicateProtocol.json.encodeToString(page).contains("secret body"))
    }

    @Test
    fun pagingLatestThenOlderWithCursor() {
        val messages = (1..45).map { message("m$it", it * 10L) }
        val latest = buildWearThreadPage("WhatsApp:abc", messages)
        assertEquals(WearCommunicateProtocol.MAX_PAGE_MESSAGES, latest.messages.size)
        assertEquals("m26", latest.messages.first().messageKey)
        assertEquals("m45", latest.messages.last().messageKey)
        assertEquals("m26", latest.oldestMessageKey)
        assertTrue(latest.hasMore)
        val older = buildWearThreadPage(
            "WhatsApp:abc",
            messages,
            beforeTimestampMillis = latest.oldestTimestampMillis,
            beforeMessageKey = latest.oldestMessageKey,
        )
        assertEquals("m6", older.messages.first().messageKey)
        assertEquals("m25", older.messages.last().messageKey)
        assertTrue(older.hasMore)
        val oldest = buildWearThreadPage(
            "WhatsApp:abc",
            messages,
            beforeTimestampMillis = older.oldestTimestampMillis,
            beforeMessageKey = older.oldestMessageKey,
        )
        assertEquals(5, oldest.messages.size)
        assertFalse(oldest.hasMore)
    }

    @Test
    fun compositeCursorPagesSameSecondMmsMessagesWithoutSkipping() {
        val sameSecond = (1..5).map { idx -> message("m$idx", 5_000L, body = "mms $idx") }
        val p1 = buildWearThreadPage("Sim:9", sameSecond, pageSize = 2)
        assertEquals(listOf("m4", "m5"), p1.messages.map { it.messageKey })
        assertTrue(p1.hasMore)
        assertEquals(5_000L, p1.oldestTimestampMillis)
        assertEquals("m4", p1.oldestMessageKey)

        val p2 = buildWearThreadPage(
            "Sim:9",
            sameSecond,
            beforeTimestampMillis = p1.oldestTimestampMillis,
            beforeMessageKey = p1.oldestMessageKey,
            pageSize = 2,
        )
        assertEquals(listOf("m2", "m3"), p2.messages.map { it.messageKey })
        assertTrue(p2.hasMore)
        assertEquals("m2", p2.oldestMessageKey)

        val p3 = buildWearThreadPage(
            "Sim:9",
            sameSecond,
            beforeTimestampMillis = p2.oldestTimestampMillis,
            beforeMessageKey = p2.oldestMessageKey,
            pageSize = 2,
        )
        assertEquals(listOf("m1"), p3.messages.map { it.messageKey })
        assertFalse(p3.hasMore)
    }

    @Test
    fun threadPageEnforcesByteCapUnderFrameLimit() {
        // 20 messages each with 1000 3-byte UTF-8 chars (~60 KB+ in JSON) exceed 56 KB cap.
        val heavyBody = "\u4E2D".repeat(WearCommunicateProtocol.MAX_BODY_CHARS)
        val heavyMessages = (1..20).map { i ->
            message("m${i.toString().padStart(2, '0')}", i * 100L, body = heavyBody)
        }
        val page = buildWearThreadPage("WhatsApp:abc", heavyMessages)
        val encodedBytes = WearCommunicateProtocol.json.encodeToString(page).encodeToByteArray().size
        assertTrue(
            encodedBytes <= WearCommunicateProtocol.MAX_PAGE_JSON_BYTES,
            "page $encodedBytes bytes exceeded MAX_PAGE_JSON_BYTES",
        )
        assertTrue(
            encodedBytes < WearLinkProtocol.MAX_FRAME_PAYLOAD,
            "page $encodedBytes bytes exceeded MAX_FRAME_PAYLOAD",
        )
        assertTrue(page.messages.size < 20, "expected oldest messages trimmed to fit byte cap")
        assertTrue(page.hasMore, "trimmed page must advertise hasMore = true")
        assertEquals(page.messages.first().timestampMillis, page.oldestTimestampMillis)
        assertEquals(page.messages.first().messageKey, page.oldestMessageKey)
        assertEquals("m20", page.messages.last().messageKey)
    }

    @Test
    fun mergeDedupesAndCaps() {
        val first = buildWearThreadPage(
            "WhatsApp:abc",
            (1..20).map { message("m$it", it.toLong()) },
        )
        val merged = mergeWearThreadPage(first.messages, first)
        assertEquals(20, merged.size)
        val big = mergeWearThreadPage(
            merged,
            buildWearThreadPage("WhatsApp:abc", (21..200).map { message("m$it", it.toLong()) }),
        )
        assertTrue(big.size <= WearCommunicateProtocol.MAX_CACHED_MESSAGES_PER_THREAD)
        assertEquals("m200", big.last().messageKey)
    }

    @Test
    fun replyValidationAndResultHandling() {
        val good = WearCommOp(
            opId = "a",
            kind = WearOpKind.QuickReply,
            threadKey = "Sim:1",
            body = "  On my way  ",
        )
        assertEquals("On my way", validWearReply(good))
        assertEquals(null, validWearReply(good.copy(body = "   ")))
        assertEquals(null, validWearReply(good.copy(kind = WearOpKind.MarkRead)))
        val pending = listOf(good, good.copy(opId = "b"))
        assertEquals(
            listOf(pending[1]),
            pendingAfterResult(pending, WearOpResult("a", WearOpKind.QuickReply, success = true)),
        )
        // Transient QuickReply failure stays pending for retry.
        assertEquals(
            pending,
            pendingAfterResult(pending, WearOpResult("a", WearOpKind.QuickReply, success = false, terminal = false)),
        )
        // Terminal failure (e.g. Google Voice or missing SEND_SMS) drops op so it never wedges.
        assertEquals(
            listOf(pending[1]),
            pendingAfterResult(pending, WearOpResult("a", WearOpKind.QuickReply, success = false, terminal = true)),
        )
        // Failed DeclineCall always drops even without terminal=true (wire-compat with older phone).
        val decline = WearCommOp(opId = "d1", kind = WearOpKind.DeclineCall, targetKey = "WhatsApp:alice")
        assertEquals(
            emptyList(),
            pendingAfterResult(listOf(decline), WearOpResult("d1", WearOpKind.DeclineCall, success = false)),
        )
    }

    @Test
    fun incomingCallWireDefaultsRemainBackwardCompatible() {
        val legacy = WearCommunicateProtocol.json.decodeFromString<WearIncomingCall>(
            """{"callKey":"WhatsApp:alice","displayName":"Alice"}""",
        )
        assertTrue(legacy.active)
        assertEquals("", legacy.callId)

        val clear = WearIncomingCall(callKey = "WhatsApp:alice", active = false, callId = "cid-1")
        val decodedClear = WearCommunicateProtocol.json.decodeFromString<WearIncomingCall>(
            WearCommunicateProtocol.json.encodeToString(clear),
        )
        assertFalse(decodedClear.active)
        assertEquals("cid-1", decodedClear.callId)
    }

    @Test
    fun threadKeyPrefersRemoteId() {
        assertEquals("Signal:conv1", wearThreadKey(WearCommLine.Signal, "conv1", 42L))
        assertEquals("Sim:42", wearThreadKey(WearCommLine.Sim, null, 42L))
        assertEquals("Sim:42", wearThreadKey(WearCommLine.Sim, "", 42L))
    }
}
