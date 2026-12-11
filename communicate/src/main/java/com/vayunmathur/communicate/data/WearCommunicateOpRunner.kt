package com.vayunmathur.communicate.data

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.communicate.WearCommOp
import com.vayunmathur.library.wearlink.communicate.WearOpKind
import com.vayunmathur.library.wearlink.communicate.WearOpResult
import com.vayunmathur.library.wearlink.communicate.WearThread
import com.vayunmathur.library.wearlink.communicate.validWearReply
import com.vayunmathur.library.wearlink.communicate.wearThreadKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/** Outcome of executing one validated watch op on the phone. */
internal enum class WearOpOutcome {
    /** Executed (or already satisfied idempotently). */
    Success,

    /** Transient failure; watch may retry on reconnect. */
    RetryableFailure,

    /** Permanent failure (e.g. stale call, unsupported line, missing permission); watch must drop. */
    TerminalFailure,
}

/** Executes one validated watch op on the phone. Seam for unit tests. */
internal interface WearOpHandler {
    suspend fun quickReply(op: WearCommOp, body: String): WearOpOutcome
    suspend fun markRead(op: WearCommOp): WearOpOutcome
    suspend fun markVoicemailRead(op: WearCommOp): WearOpOutcome
    suspend fun declineCall(op: WearCommOp): WearOpOutcome
    suspend fun deleteThread(op: WearCommOp): WearOpOutcome
}

/**
 * Applies one watch op after protocol validation and maps its outcome onto a
 * [WearOpResult]. Invalid ops (blank reply or missing target) are terminal so
 * they never wedge the watch's pending queue.
 */
internal suspend fun executeWearCommOp(op: WearCommOp, handler: WearOpHandler): WearOpResult {
    val outcome = when (op.kind) {
        WearOpKind.QuickReply ->
            validWearReply(op)?.let { handler.quickReply(op, it) } ?: WearOpOutcome.TerminalFailure
        WearOpKind.MarkRead ->
            if (op.threadKey.isNotBlank()) handler.markRead(op) else WearOpOutcome.TerminalFailure
        WearOpKind.MarkVoicemailRead ->
            if (op.targetKey.isNotBlank()) handler.markVoicemailRead(op) else WearOpOutcome.TerminalFailure
        WearOpKind.DeclineCall ->
            if (op.targetKey.isNotBlank()) handler.declineCall(op) else WearOpOutcome.TerminalFailure
        WearOpKind.DeleteThread ->
            if (op.threadKey.isNotBlank()) handler.deleteThread(op) else WearOpOutcome.TerminalFailure
    }
    return WearOpResult(
        opId = op.opId,
        kind = op.kind,
        success = outcome == WearOpOutcome.Success,
        terminal = outcome == WearOpOutcome.TerminalFailure,
    )
}

/**
 * Deduplicates watch ops by [WearCommOp.opId] on the phone:
 * - While an op is in flight, duplicate deliveries await the same execution and
 *   echo its [WearOpResult] without re-running the side effect.
 * - After a [WearOpResult.success] or [WearOpResult.terminal] verdict, the result
 *   is kept in a bounded LRU so reconnect retransmissions echo the cached verdict
 *   instead of sending duplicate messages.
 * - Transient failures (`!success && !terminal`) are not cached once finished so
 *   a later retry can actually execute.
 */
internal class WearOpDeduplicator(private val maxEntries: Int = DEFAULT_MAX_ENTRIES) {
    private val lock = Any()
    private val completed = LinkedHashMap<String, WearOpResult>(maxEntries, 0.75f, true)
    private val inFlight = HashMap<String, CompletableDeferred<WearOpResult>>()

    suspend fun run(op: WearCommOp, execute: suspend () -> WearOpResult): WearOpResult {
        val opId = op.opId
        if (opId.isBlank()) return execute()

        val existingDeferred: CompletableDeferred<WearOpResult>?
        val ownedDeferred: CompletableDeferred<WearOpResult>?
        synchronized(lock) {
            completed[opId]?.let { return it }
            val current = inFlight[opId]
            if (current != null) {
                existingDeferred = current
                ownedDeferred = null
            } else {
                val created = CompletableDeferred<WearOpResult>()
                inFlight[opId] = created
                existingDeferred = null
                ownedDeferred = created
            }
        }

        if (existingDeferred != null) {
            return existingDeferred.await()
        }

        val deferred = checkNotNull(ownedDeferred)
        val result = try {
            execute()
        } catch (ce: CancellationException) {
            synchronized(lock) { inFlight.remove(opId) }
            deferred.cancel(ce)
            throw ce
        } catch (error: Throwable) {
            Log.status("WearOpDeduplicator", "Wear op ${op.kind} failed", error)
            WearOpResult(opId = opId, kind = op.kind, success = false, terminal = false)
        }

        synchronized(lock) {
            inFlight.remove(opId)
            if (result.success || result.terminal) {
                completed[opId] = result
                while (completed.size > maxEntries) {
                    val eldest = completed.keys.firstOrNull() ?: break
                    completed.remove(eldest)
                }
            }
        }
        deferred.complete(result)
        return result
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 256
    }
}

/**
 * Resolves the full participant list from the phone's repository for a watch
 * quick reply before falling back to the watch-capped [WearCommOp.participants]
 * (which is truncated to 10 in snapshots). Prevents 11+ member group replies
 * from splitting into a new group thread.
 */
internal fun resolveFullParticipants(op: WearCommOp, threads: List<SmsThread>): List<String> {
    val byKey = threads.firstOrNull {
        wearThreadKey(it.line.toWearLine(), it.remoteId, it.threadId) == op.threadKey
    }
    val matched = byKey ?: threads.firstOrNull { thread ->
        thread.line.toWearLine() == op.line && (
            (!op.remoteId.isNullOrBlank() && thread.remoteId == op.remoteId) ||
                (op.threadId != 0L && thread.threadId == op.threadId)
            )
    }
    return matched?.participants?.takeIf { it.isNotEmpty() } ?: op.participants
}

/**
 * Threads in [current] that should trigger a small new-message alert: both
 * existing threads whose timestamp advanced and brand-new conversations
 * (`previous == null`) when unread, skipped on the initial baseline snapshot.
 */
internal fun threadsWithNewMessages(
    previousByKey: Map<String, WearThread>,
    current: List<WearThread>,
): List<WearThread> {
    if (previousByKey.isEmpty()) return emptyList()
    return current.filter { thread ->
        if (thread.unreadCount <= 0) return@filter false
        val previous = previousByKey[thread.key]
        previous == null || thread.timestampMillis > previous.timestampMillis
    }
}

/**
 * True only when [op] targets the exact currently ringing call. When both carry
 * a per-call [WearCommOp.callId], they must match so a stale decline from an
 * earlier ring never rejects a later call from the same caller.
 */
internal fun matchesIncomingCall(
    op: WearCommOp,
    activeCallKey: String?,
    activeCallId: String?,
): Boolean {
    if (activeCallKey == null || activeCallKey != op.targetKey) return false
    if (op.callId.isNotBlank() && !activeCallId.isNullOrBlank() && op.callId != activeCallId) {
        return false
    }
    return true
}
