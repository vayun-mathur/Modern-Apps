package com.vayunmathur.communicate.data

import com.vayunmathur.library.wearlink.communicate.WearCommLine
import com.vayunmathur.library.wearlink.communicate.WearCommunicateProtocol
import com.vayunmathur.library.wearlink.communicate.WearCommunicateSnapshot
import com.vayunmathur.library.wearlink.communicate.WearIncomingCall
import com.vayunmathur.library.wearlink.communicate.WearMessage
import com.vayunmathur.library.wearlink.communicate.WearNewMessageAlert
import com.vayunmathur.library.wearlink.communicate.WearOpKind
import com.vayunmathur.library.wearlink.communicate.WearOpResult
import com.vayunmathur.library.wearlink.communicate.WearThread
import com.vayunmathur.library.wearlink.communicate.WearThreadPage
import com.vayunmathur.library.wearlink.communicate.buildWearThreadPage
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WearCommunicateStoreTest {

    private fun newStore(dir: File): WearCommunicateStore = WearCommunicateStore(
        filesDir = dir,
        onPublishWatchState = {},
        onFlushPending = {},
        persistDispatcher = Dispatchers.Unconfined,
    )

    private fun msg(id: String, ts: Long, body: String = "body $id") = WearMessage(
        messageKey = id,
        threadKey = "Sim:1",
        body = body,
        timestampMillis = ts,
    )

    @Test
    fun monotonicSnapshotRejectsOlderGeneratedAtMillis() {
        val dir = Files.createTempDirectory("wear-store-mono").toFile()
        try {
            val store = newStore(dir)
            val newer = WearCommunicateSnapshot(
                generatedAtMillis = 2_000L,
                threads = listOf(WearThread(key = "Sim:1", displayName = "New")),
            )
            val older = WearCommunicateSnapshot(
                generatedAtMillis = 1_000L,
                threads = listOf(WearThread(key = "Sim:1", displayName = "Old")),
            )
            store.setSnapshot(newer)
            store.setSnapshot(older)
            assertEquals(2_000L, store.snapshot.value.generatedAtMillis)
            assertEquals("New", store.snapshot.value.threads.single().displayName)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun snapshotAndDeleteEvictRemovedAndDisappearingThreadPages() {
        val dir = Files.createTempDirectory("wear-store-evict").toFile()
        try {
            val store = newStore(dir)
            val tKeep = WearThread(key = "Sim:1", displayName = "Keep", line = WearCommLine.Sim)
            val tDelete = WearThread(key = "Sim:2", displayName = "Delete", line = WearCommLine.Sim)
            val tDisappear = WearThread(key = "WhatsApp:3", displayName = "Ephemeral", line = WearCommLine.WhatsApp)

            store.setSnapshot(
                WearCommunicateSnapshot(
                    generatedAtMillis = 100L,
                    threads = listOf(tKeep, tDelete, tDisappear),
                ),
            )
            store.setThreadPage(WearThreadPage(threadKey = tKeep.key, messages = listOf(msg("k1", 10L))))
            store.setThreadPage(WearThreadPage(threadKey = tDelete.key, messages = listOf(msg("d1", 10L))))
            store.setThreadPage(WearThreadPage(threadKey = tDisappear.key, messages = listOf(msg("e1", 10L, "secret"))))
            store.setAlert(WearNewMessageAlert(threadKey = tDelete.key, displayName = "Delete", snippet = "bye"))

            // Queueing delete immediately evicts cached page and alert.
            store.queueDeleteThread(tDelete)
            assertFalse(tDelete.key in store.pages.value)
            assertNull(store.lastAlert.value)

            // Snapshot where tDisappear becomes contentExcluded / disappearing evicts its plaintext cache.
            store.setSnapshot(
                WearCommunicateSnapshot(
                    generatedAtMillis = 200L,
                    threads = listOf(tKeep, tDisappear.copy(disappearing = true, contentExcluded = true)),
                ),
            )
            assertEquals(setOf(tKeep.key), store.pages.value.keys)
            val pagesJson = File(dir, "wear-communicate-pages.json").readText()
            assertFalse(pagesJson.contains("secret"), "disappearing plaintext remained on disk: $pagesJson")
            // No leftover .tmp file after atomic write.
            assertFalse(File(dir, "wear-communicate-pages.json.tmp").exists())

            // A late arriving thread page for a disappearing thread is not cached either.
            store.setThreadPage(WearThreadPage(threadKey = tDisappear.key, messages = listOf(msg("e2", 20L, "late"))))
            assertFalse(tDisappear.key in store.pages.value)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pageRefreshPreservesOlderCursorAndCapsAtMaxCachedMessages() {
        val all = (1..120).map { i -> msg("m${i.toString().padStart(3, '0')}", i * 10L) }
        val page0 = buildWearThreadPage("Sim:1", all) // m101..m120
        val cache0 = mergeWearThreadCache(WearThreadCache(), page0)
        assertEquals(20, cache0.messages.size)
        assertEquals(1_010L, cache0.oldestTimestampMillis)
        assertEquals("m101", cache0.oldestMessageKey)
        assertTrue(cache0.hasMore)

        val page1 = buildWearThreadPage(
            "Sim:1",
            all,
            beforeTimestampMillis = cache0.oldestTimestampMillis,
            beforeMessageKey = cache0.oldestMessageKey,
        ) // m081..m100
        val cache1 = mergeWearThreadCache(cache0, page1)
        assertEquals(40, cache1.messages.size)
        assertEquals(810L, cache1.oldestTimestampMillis)
        assertEquals("m081", cache1.oldestMessageKey)

        // Re-opening thread refreshes page 0: must NOT clobber oldestTimestampMillis back to 1_010L!
        val refreshed = mergeWearThreadCache(cache1, page0)
        assertEquals(40, refreshed.messages.size)
        assertEquals(810L, refreshed.oldestTimestampMillis)
        assertEquals("m081", refreshed.oldestMessageKey)
        assertTrue(refreshed.hasMore)

        // Continue paging until 100-message cap is reached: hasMore must flip false honestly!
        var cur = refreshed
        repeat(4) {
            val next = buildWearThreadPage(
                "Sim:1",
                all,
                beforeTimestampMillis = cur.oldestTimestampMillis,
                beforeMessageKey = cur.oldestMessageKey,
            )
            cur = mergeWearThreadCache(cur, next)
        }
        assertEquals(WearCommunicateProtocol.MAX_CACHED_MESSAGES_PER_THREAD, cur.messages.size)
        assertFalse(cur.hasMore, "hasMore must cap honestly at MAX_CACHED_MESSAGES_PER_THREAD")
        assertTrue(cur.truncated)
    }

    @Test
    fun pageRefreshPreservesHasMoreFalseOnceThreadStartReached() {
        val all = (1..30).map { i -> msg("m${i.toString().padStart(2, '0')}", i * 10L) }
        val page0 = buildWearThreadPage("Sim:1", all) // m11..m30, hasMore=true
        val c0 = mergeWearThreadCache(WearThreadCache(), page0)
        val page1 = buildWearThreadPage("Sim:1", all, c0.oldestTimestampMillis, beforeMessageKey = c0.oldestMessageKey)
        val c1 = mergeWearThreadCache(c0, page1) // m01..m30, hasMore=false
        assertFalse(c1.hasMore)

        // Re-opening refreshes page0 (which itself has hasMore=true), but cache already has start of thread.
        val afterRefresh = mergeWearThreadCache(c1, page0)
        assertFalse(afterRefresh.hasMore)
        assertEquals(10L, afterRefresh.oldestTimestampMillis)
        assertEquals("m01", afterRefresh.oldestMessageKey)
    }

    @Test
    fun declineCallQueuesCallIdAndClearsOnPhoneClearOrTerminalResult() {
        val dir = Files.createTempDirectory("wear-store-call").toFile()
        try {
            val store = newStore(dir)
            val call = WearIncomingCall(
                callKey = "WhatsApp:alice",
                displayName = "Alice",
                line = WearCommLine.WhatsApp,
                active = true,
                callId = "call-uuid-1",
            )
            store.setIncomingCall(call)
            assertEquals(call, store.incomingCall.value)

            val op = store.queueDeclineCall(call)
            assertEquals("call-uuid-1", op.callId)
            assertEquals(1, store.pendingOps.value.size)

            // Phone sends terminal failure (call already ended) -> drops pending op and clears overlay.
            store.applyOpResult(WearOpResult(op.opId, WearOpKind.DeclineCall, success = false, terminal = true))
            assertTrue(store.pendingOps.value.isEmpty())
            assertNull(store.incomingCall.value)

            // Phone active=false clear also dismisses overlay.
            store.setIncomingCall(call)
            store.setIncomingCall(WearIncomingCall(callKey = "WhatsApp:alice", active = false, callId = "call-uuid-1"))
            assertNull(store.incomingCall.value)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun concurrentPendingOpMutationsPreserveEveryOp() {
        val dir = Files.createTempDirectory("wear-store-race").toFile()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val store = newStore(dir)
            val thread = WearThread(key = "Sim:1", line = WearCommLine.Sim, threadId = 1L, address = "+1555")
            val total = 40
            val latch = CountDownLatch(total)
            repeat(total) { i ->
                pool.submit {
                    try {
                        store.queueReply(thread, "msg-$i")
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS))
            assertEquals(total, store.pendingOps.value.size)
            // Reload from disk verifies atomic persistence wrote valid JSON.
            val reloaded = newStore(dir)
            assertEquals(total, reloaded.pendingOps.value.size)
        } finally {
            pool.shutdownNow()
            dir.deleteRecursively()
        }
    }
}
