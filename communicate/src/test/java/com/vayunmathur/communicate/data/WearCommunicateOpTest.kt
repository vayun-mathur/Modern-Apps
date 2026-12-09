package com.vayunmathur.communicate.data

import com.vayunmathur.library.wearlink.communicate.WearCommLine
import com.vayunmathur.library.wearlink.communicate.WearCommOp
import com.vayunmathur.library.wearlink.communicate.WearOpKind
import com.vayunmathur.library.wearlink.communicate.WearOpResult
import com.vayunmathur.library.wearlink.communicate.WearThread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearCommunicateOpTest {

    private class FakeHandler(
        var replyOutcome: WearOpOutcome = WearOpOutcome.Success,
        var readOutcome: WearOpOutcome = WearOpOutcome.Success,
        var declineOutcome: WearOpOutcome = WearOpOutcome.Success,
    ) : WearOpHandler {
        val calls = mutableListOf<String>()

        override suspend fun quickReply(op: WearCommOp, body: String): WearOpOutcome {
            calls += "reply:${op.threadKey}:$body"
            return replyOutcome
        }

        override suspend fun markRead(op: WearCommOp): WearOpOutcome {
            calls += "read:${op.threadKey}"
            return readOutcome
        }

        override suspend fun markVoicemailRead(op: WearCommOp): WearOpOutcome {
            calls += "voicemail:${op.targetKey}"
            return WearOpOutcome.Success
        }

        override suspend fun declineCall(op: WearCommOp): WearOpOutcome {
            calls += "decline:${op.targetKey}"
            return declineOutcome
        }

        override suspend fun deleteThread(op: WearCommOp): WearOpOutcome {
            calls += "delete:${op.threadKey}"
            return WearOpOutcome.Success
        }
    }

    @Test
    fun quickReplyReachesHandlerTrimmed() = runBlocking {
        val handler = FakeHandler()
        val op = WearCommOp(
            opId = "1",
            kind = WearOpKind.QuickReply,
            threadKey = "Sim:3",
            line = WearCommLine.Sim,
            body = "  OK  ",
        )
        val result = executeWearCommOp(op, handler)
        assertTrue(result.success)
        assertFalse(result.terminal)
        assertEquals(listOf("reply:Sim:3:OK"), handler.calls)
    }

    @Test
    fun blankReplyAndMissingTargetsAreTerminalAndNeverReachHandler() = runBlocking {
        val handler = FakeHandler()
        val invalidOps = listOf(
            WearCommOp(opId = "1", kind = WearOpKind.QuickReply, threadKey = "Sim:3", body = " "),
            WearCommOp(opId = "2", kind = WearOpKind.MarkRead),
            WearCommOp(opId = "3", kind = WearOpKind.DeclineCall),
            WearCommOp(opId = "4", kind = WearOpKind.MarkVoicemailRead),
            WearCommOp(opId = "5", kind = WearOpKind.DeleteThread),
        )
        for (op in invalidOps) {
            val result = executeWearCommOp(op, handler)
            assertFalse(result.success)
            assertTrue(result.terminal, "invalid op ${op.kind} must be terminal")
        }
        assertEquals(emptyList(), handler.calls)
    }

    @Test
    fun markReadVoicemailAndDeclineDispatch() = runBlocking {
        val handler = FakeHandler()
        assertTrue(
            executeWearCommOp(
                WearCommOp(opId = "1", kind = WearOpKind.MarkRead, threadKey = "Signal:c1"),
                handler,
            ).success,
        )
        assertTrue(
            executeWearCommOp(
                WearCommOp(opId = "2", kind = WearOpKind.MarkVoicemailRead, targetKey = "Sim:9"),
                handler,
            ).success,
        )
        assertTrue(
            executeWearCommOp(
                WearCommOp(opId = "3", kind = WearOpKind.DeclineCall, targetKey = "WhatsApp:peer"),
                handler,
            ).success,
        )
        assertEquals(
            listOf("read:Signal:c1", "voicemail:Sim:9", "decline:WhatsApp:peer"),
            handler.calls,
        )
    }

    @Test
    fun deleteThreadDispatchesAndNeedsThread() = runBlocking {
        val handler = FakeHandler()
        assertTrue(
            executeWearCommOp(
                WearCommOp(opId = "1", kind = WearOpKind.DeleteThread, threadKey = "Sim:3"),
                handler,
            ).success,
        )
        val missing = executeWearCommOp(WearCommOp(opId = "2", kind = WearOpKind.DeleteThread), handler)
        assertFalse(missing.success)
        assertTrue(missing.terminal)
        assertEquals(listOf("delete:Sim:3"), handler.calls)
    }

    @Test
    fun terminalAndRetryableFailuresPropagateDistinction() = runBlocking {
        val retryable = FakeHandler(replyOutcome = WearOpOutcome.RetryableFailure)
        val r1 = executeWearCommOp(
            WearCommOp(opId = "1", kind = WearOpKind.QuickReply, threadKey = "Sim:3", body = "OK"),
            retryable,
        )
        assertFalse(r1.success)
        assertFalse(r1.terminal)

        val terminal = FakeHandler(replyOutcome = WearOpOutcome.TerminalFailure)
        val r2 = executeWearCommOp(
            WearCommOp(opId = "2", kind = WearOpKind.QuickReply, threadKey = "GoogleVoice:gv1", body = "OK"),
            terminal,
        )
        assertFalse(r2.success)
        assertTrue(r2.terminal)
    }

    @Test
    fun deduplicatorPreventsDuplicateExecutionForCompletedInFlightAndTerminalOps() = runBlocking {
        val dedup = WearOpDeduplicator(maxEntries = 3)
        var executions = 0
        val op = WearCommOp(opId = "op-1", kind = WearOpKind.QuickReply, threadKey = "Sim:1", body = "Hi")

        // First execution runs and caches success.
        val first = dedup.run(op) {
            executions++
            WearOpResult(op.opId, op.kind, success = true)
        }
        val second = dedup.run(op) {
            executions++
            WearOpResult(op.opId, op.kind, success = true)
        }
        assertEquals(1, executions)
        assertEquals(first, second)

        // Concurrent duplicate while in-flight executes strictly once and shares result.
        val gate = CompletableDeferred<Unit>()
        var concurrentRuns = 0
        val op2 = op.copy(opId = "op-2")
        val a = async {
            dedup.run(op2) {
                concurrentRuns++
                gate.await()
                WearOpResult(op2.opId, op2.kind, success = true)
            }
        }
        val b = async {
            dedup.run(op2) {
                concurrentRuns++
                WearOpResult(op2.opId, op2.kind, success = true)
            }
        }
        gate.complete(Unit)
        assertEquals(a.await(), b.await())
        assertEquals(1, concurrentRuns)

        // Transient failure is NOT cached so a retry executes again.
        var retryAttempts = 0
        val op3 = op.copy(opId = "op-3")
        val failRes = dedup.run(op3) {
            retryAttempts++
            WearOpResult(op3.opId, op3.kind, success = false, terminal = false)
        }
        assertFalse(failRes.success)
        val okRes = dedup.run(op3) {
            retryAttempts++
            WearOpResult(op3.opId, op3.kind, success = true)
        }
        assertTrue(okRes.success)
        assertEquals(2, retryAttempts)

        // Terminal failure IS cached so retransmissions echo without re-executing.
        var terminalAttempts = 0
        val op4 = op.copy(opId = "op-4")
        val term1 = dedup.run(op4) {
            terminalAttempts++
            WearOpResult(op4.opId, op4.kind, success = false, terminal = true)
        }
        val term2 = dedup.run(op4) {
            terminalAttempts++
            WearOpResult(op4.opId, op4.kind, success = false, terminal = true)
        }
        assertEquals(1, terminalAttempts)
        assertEquals(term1, term2)
        assertTrue(term2.terminal)
    }

    @Test
    fun matchesIncomingCallRejectsStaleCallIdFromSameCaller() {
        val op = WearCommOp(
            opId = "d1",
            kind = WearOpKind.DeclineCall,
            targetKey = "WhatsApp:alice",
            callId = "call-1",
        )
        assertTrue(matchesIncomingCall(op, activeCallKey = "WhatsApp:alice", activeCallId = "call-1"))
        // Later call from the same caller has a different callId -> must NOT reject.
        assertFalse(matchesIncomingCall(op, activeCallKey = "WhatsApp:alice", activeCallId = "call-2"))
        // Different caller -> must NOT reject.
        assertFalse(matchesIncomingCall(op, activeCallKey = "WhatsApp:bob", activeCallId = "call-1"))
        // No active call -> must NOT reject.
        assertFalse(matchesIncomingCall(op, activeCallKey = null, activeCallId = null))
        // Legacy op without callId still matches by callKey.
        assertTrue(matchesIncomingCall(op.copy(callId = ""), activeCallKey = "WhatsApp:alice", activeCallId = "call-2"))
    }

    @Test
    fun resolveFullParticipantsRestoresElevenPlusGroupMembers() {
        val fullMembers = (1..12).map { "+155500000${it.toString().padStart(2, '0')}" }
        val phoneThread = SmsThread(
            threadId = 42L,
            address = fullMembers.first(),
            displayName = "Big Group",
            snippet = "hi",
            timestampMillis = 1_000L,
            unreadCount = 0,
            line = CommunicateLine.Sim,
            isGroup = true,
            participants = fullMembers,
        )
        val truncatedOp = WearCommOp(
            opId = "r1",
            kind = WearOpKind.QuickReply,
            threadKey = "Sim:42",
            line = WearCommLine.Sim,
            threadId = 42L,
            address = fullMembers.first(),
            participants = fullMembers.take(10),
            body = "Count me in",
        )
        assertEquals(fullMembers, resolveFullParticipants(truncatedOp, listOf(phoneThread)))
        // Fallback to op.participants when phone thread list does not contain the thread.
        assertEquals(fullMembers.take(10), resolveFullParticipants(truncatedOp, emptyList()))
    }

    @Test
    fun threadsWithNewMessagesAlertsOnBrandNewAndUpdatedUnreadThreadsOnly() {
        val oldAlice = WearThread(key = "Sim:1", displayName = "Alice", timestampMillis = 100L, unreadCount = 0)
        val newAlice = oldAlice.copy(timestampMillis = 200L, unreadCount = 1)
        val brandNewBob = WearThread(key = "Sim:2", displayName = "Bob", timestampMillis = 150L, unreadCount = 1)
        val brandNewReadCharlie = WearThread(
            key = "Sim:3",
            displayName = "Charlie",
            timestampMillis = 160L,
            unreadCount = 0,
        )

        // Baseline snapshot (empty previous) emits no alerts.
        assertEquals(emptyList(), threadsWithNewMessages(emptyMap(), listOf(newAlice, brandNewBob)))

        // Subsequent snapshot alerts on both updated existing thread AND brand-new unread conversation.
        val alerts = threadsWithNewMessages(
            previousByKey = mapOf(oldAlice.key to oldAlice),
            current = listOf(newAlice, brandNewBob, brandNewReadCharlie),
        )
        assertEquals(listOf("Sim:1", "Sim:2"), alerts.map { it.key })
    }
}
