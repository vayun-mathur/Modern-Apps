package com.vayunmathur.contacts.domain

/**
 * Bounded convergence schedule and TTL defaults for SIM/eSIM write reconciliation.
 *
 * Modem and ICC phonebook read caches often lag behind successful writes without firing
 * reliable `ContentObserver` notifications. Re-reads run along [DELAYS_MS] and stop early
 * as soon as every pending mutation in [SimWriteOverlay] is reflected by the provider.
 */
object SimConvergencePolicy {
    /** Delays between bounded convergence re-reads (500 ms -> 2 s -> 5 s). */
    val DELAYS_MS: List<Long> = listOf(500L, 2_000L, 5_000L)

    /** Default lifetime before an unobserved optimistic mutation expires. */
    const val DEFAULT_TTL_MS: Long = 12_000L
}

/** One confirmed SIM write awaiting confirmation from a subsequent provider read. */
sealed interface PendingSimMutation {
    val mutationId: Long
    val createdAtMs: Long
    val expiresAtMs: Long

    /** A newly inserted SIM record. */
    data class Insert(
        override val mutationId: Long,
        val record: SimRecord,
        val expectedCountAfter: Int,
        override val createdAtMs: Long,
        override val expiresAtMs: Long,
    ) : PendingSimMutation

    /** An in-place updated SIM record. */
    data class Update(
        override val mutationId: Long,
        val oldRecord: SimRecord,
        val newRecord: SimRecord,
        val expectedOldCountAfter: Int,
        override val createdAtMs: Long,
        override val expiresAtMs: Long,
    ) : PendingSimMutation

    /** A deleted SIM record. */
    data class Delete(
        override val mutationId: Long,
        val record: SimRecord,
        val expectedCountAfter: Int,
        override val createdAtMs: Long,
        override val expiresAtMs: Long,
    ) : PendingSimMutation
}

/** Outcome of reconciling a provider read against [SimWriteOverlay]. */
data class SimReconcileResult(
    val effectiveRecords: List<SimRecord>,
    val hasPendingMutations: Boolean,
)

/**
 * Authoritative optimistic write overlay for SIM/eSIM phonebook reads.
 *
 * When a SIM insert, update, or delete succeeds, the mutation is applied immediately to
 * the live snapshot so UI callers observe the change with zero latency. Subsequent
 * provider reads pass through [reconcile]: once the provider reflects a mutation it is
 * settled and dropped; while the provider still serves a stale pre-write cache (within
 * [ttlMs]), the overlay re-applies the mutation so the stale read never reverts the UI.
 */
class SimWriteOverlay(
    private val ttlMs: Long = SimConvergencePolicy.DEFAULT_TTL_MS,
) {
    private val lock = Any()
    private val pending = mutableListOf<PendingSimMutation>()
    private var nextId = 1L

    /** Records a confirmed insert and returns the immediately updated SIM snapshot. */
    fun recordInsert(
        currentRecords: List<SimRecord>,
        inserted: SimRecord,
        nowMs: Long,
    ): List<SimRecord> =
        synchronized(lock) {
            pruneExpiredLocked(nowMs)
            val priorCount = currentRecords.count { sameContent(it, inserted) }
            val mutation =
                PendingSimMutation.Insert(
                    mutationId = nextId++,
                    record = inserted,
                    expectedCountAfter = priorCount + 1,
                    createdAtMs = nowMs,
                    expiresAtMs = nowMs + ttlMs,
                )
            pending += mutation
            applySingle(currentRecords, mutation)
        }

    /** Records a confirmed in-place update and returns the immediately updated SIM snapshot. */
    fun recordUpdate(
        currentRecords: List<SimRecord>,
        old: SimRecord,
        updated: SimRecord,
        nowMs: Long,
    ): List<SimRecord> =
        synchronized(lock) {
            pruneExpiredLocked(nowMs)
            val priorOldCount = currentRecords.count { sameContent(it, old) }
            val mutation =
                PendingSimMutation.Update(
                    mutationId = nextId++,
                    oldRecord = old,
                    newRecord = updated,
                    expectedOldCountAfter = (priorOldCount - 1).coerceAtLeast(0),
                    createdAtMs = nowMs,
                    expiresAtMs = nowMs + ttlMs,
                )
            pending += mutation
            applySingle(currentRecords, mutation)
        }

    /** Records a confirmed delete and returns the immediately updated SIM snapshot. */
    fun recordDelete(
        currentRecords: List<SimRecord>,
        deleted: SimRecord,
        nowMs: Long,
    ): List<SimRecord> =
        synchronized(lock) {
            pruneExpiredLocked(nowMs)
            val priorCount = currentRecords.count { sameContent(it, deleted) }
            val mutation =
                PendingSimMutation.Delete(
                    mutationId = nextId++,
                    record = deleted,
                    expectedCountAfter = (priorCount - 1).coerceAtLeast(0),
                    createdAtMs = nowMs,
                    expiresAtMs = nowMs + ttlMs,
                )
            pending += mutation
            applySingle(currentRecords, mutation)
        }

    /**
     * Reconciles [providerRecords] against pending mutations at [nowMs].
     *
     * Mutations already reflected by [providerRecords] are settled and removed; unsettled
     * mutations still within their TTL are applied on top of [providerRecords] in write order.
     */
    fun reconcile(
        providerRecords: List<SimRecord>,
        nowMs: Long,
    ): SimReconcileResult =
        synchronized(lock) {
            pruneExpiredLocked(nowMs)
            val remaining = mutableListOf<PendingSimMutation>()
            for (mutation in pending) {
                if (!isReflectedIn(providerRecords, mutation)) {
                    remaining += mutation
                }
            }
            pending.clear()
            pending.addAll(remaining)
            var effective = providerRecords
            for (mutation in pending) {
                effective = applySingle(effective, mutation)
            }
            SimReconcileResult(
                effectiveRecords = effective,
                hasPendingMutations = pending.isNotEmpty(),
            )
        }

    /** True when at least one non-expired optimistic mutation is still awaiting convergence. */
    fun hasPending(nowMs: Long): Boolean =
        synchronized(lock) {
            pruneExpiredLocked(nowMs)
            pending.isNotEmpty()
        }

    /** Clears all pending optimistic mutations (e.g. on SIM swap). */
    fun clear() =
        synchronized(lock) {
            pending.clear()
        }

    /**
     * Drops pending mutations belonging to subscriptions no longer present in [activeSubIds],
     * leaving mutations on unaffected subscriptions (and legacy null-subId entries) intact.
     */
    fun retainSubscriptions(activeSubIds: Set<Int>) =
        synchronized(lock) {
            pending.removeAll { mutation ->
                val subId =
                    when (mutation) {
                        is PendingSimMutation.Insert -> mutation.record.subscriptionId
                        is PendingSimMutation.Update ->
                            mutation.newRecord.subscriptionId ?: mutation.oldRecord.subscriptionId
                        is PendingSimMutation.Delete -> mutation.record.subscriptionId
                    }
                subId != null && subId !in activeSubIds
            }
        }

    private fun pruneExpiredLocked(nowMs: Long) {
        pending.removeAll { nowMs >= it.expiresAtMs }
    }

    private fun isReflectedIn(
        providerRecords: List<SimRecord>,
        mutation: PendingSimMutation,
    ): Boolean =
        when (mutation) {
            is PendingSimMutation.Insert -> isInsertReflected(providerRecords, mutation)
            is PendingSimMutation.Update -> isUpdateReflected(providerRecords, mutation)
            is PendingSimMutation.Delete -> isDeleteReflected(providerRecords, mutation)
        }

    private fun isInsertReflected(
        records: List<SimRecord>,
        mutation: PendingSimMutation.Insert,
    ): Boolean {
        val target = mutation.record
        if (target.hasSlotAddress) {
            return records.any { sameSlot(it, target) && sameContent(it, target) }
        }
        return records.count { sameContent(it, target) } >= mutation.expectedCountAfter
    }

    private fun isUpdateReflected(
        records: List<SimRecord>,
        mutation: PendingSimMutation.Update,
    ): Boolean {
        val old = mutation.oldRecord
        val updated = mutation.newRecord
        if (updated.hasSlotAddress) {
            if (records.any { sameSlot(it, updated) && sameContent(it, updated) }) return true
            // Android 16's inserting-on-miss ICC bridge can relocate a USIM email edit to a new
            // slot and delete the old slot: settle once the old slot no longer carries the old
            // content and the updated content is present on the same subscription.
            val oldSlotCleared = records.none { sameSlot(it, old) && sameContent(it, old) }
            if (oldSlotCleared && records.any { sameContent(it, updated) }) return true
            return false
        }
        val oldCount = records.count { sameContent(it, old) }
        val newPresent = records.any { sameContent(it, updated) }
        return oldCount <= mutation.expectedOldCountAfter && newPresent
    }

    private fun isDeleteReflected(
        records: List<SimRecord>,
        mutation: PendingSimMutation.Delete,
    ): Boolean {
        val target = mutation.record
        if (target.hasSlotAddress) {
            return records.none { sameSlot(it, target) && sameContent(it, target) }
        }
        return records.count { sameContent(it, target) } <= mutation.expectedCountAfter
    }

    private fun applySingle(
        records: List<SimRecord>,
        mutation: PendingSimMutation,
    ): List<SimRecord> =
        when (mutation) {
            is PendingSimMutation.Insert -> applyInsert(records, mutation.record)
            is PendingSimMutation.Update -> applyUpdate(records, mutation.oldRecord, mutation.newRecord)
            is PendingSimMutation.Delete -> applyDelete(records, mutation.record)
        }

    private fun applyInsert(
        records: List<SimRecord>,
        inserted: SimRecord,
    ): List<SimRecord> {
        if (inserted.hasSlotAddress && records.any { sameSlot(it, inserted) }) {
            return records.map { if (sameSlot(it, inserted)) inserted else it }
        }
        return records + inserted
    }

    private fun applyUpdate(
        records: List<SimRecord>,
        old: SimRecord,
        updated: SimRecord,
    ): List<SimRecord> {
        val idx = locateRecord(records, old)
        if (idx < 0) return records + updated
        val copy = records.toMutableList()
        copy[idx] = updated
        return copy
    }

    private fun applyDelete(
        records: List<SimRecord>,
        deleted: SimRecord,
    ): List<SimRecord> {
        val idx = locateRecord(records, deleted)
        if (idx < 0) return records
        val copy = records.toMutableList()
        copy.removeAt(idx)
        return copy
    }

    private fun locateRecord(
        records: List<SimRecord>,
        target: SimRecord,
    ): Int {
        if (target.hasSlotAddress) {
            val bySlot = records.indexOfFirst { sameSlot(it, target) }
            if (bySlot >= 0) return bySlot
        }
        if (target.rawId >= 0L) {
            val byRawId =
                records.indexOfFirst {
                    it.subscriptionId == target.subscriptionId && it.rawId == target.rawId && sameContent(it, target)
                }
            if (byRawId >= 0) return byRawId
        }
        return records.indexOfFirst { sameContent(it, target) }
    }

    private fun sameSlot(
        a: SimRecord,
        b: SimRecord,
    ): Boolean =
        a.hasSlotAddress &&
            b.hasSlotAddress &&
            a.subscriptionId == b.subscriptionId &&
            a.recordNumber == b.recordNumber

    private fun sameContent(
        a: SimRecord,
        b: SimRecord,
    ): Boolean =
        sameSubscription(a.subscriptionId, b.subscriptionId) &&
            a.name.trim() == b.name.trim() &&
            SimIdentity.sanitizeSimPhoneNumber(a.number) == SimIdentity.sanitizeSimPhoneNumber(b.number) &&
            SimIdentity.normalizeDelimited(a.emails, ',') == SimIdentity.normalizeDelimited(b.emails, ',')

    private fun sameSubscription(
        a: Int?,
        b: Int?,
    ): Boolean = a == b || a == null || b == null
}
