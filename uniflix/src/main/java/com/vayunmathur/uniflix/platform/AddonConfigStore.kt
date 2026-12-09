package com.vayunmathur.uniflix.platform

import com.vayunmathur.uniflix.data.UniflixRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serialized best-effort persistence for plugin session saves (`__usaveconfig` / resolve `session`).
 * [save] only enqueues (the JS callback is synchronous); the read-merge-write runs under a per-addon mutex
 * against the *current* stored config, and a save for a deleted addon drops instead of resurrecting its row.
 * Ordering/epoch: [mergeNow] enqueues on the same queue as [save] and awaits, so execution order matches
 * enqueue order — queued mid-call saves run before a sign-in's final merge, never after it. [save] captures
 * the sign-out epoch at enqueue and drops if [signOutNow] bumped it before execution; [mergeNow] is not
 * epoch-filtered, so a sign-in merging after a sign-out during its flight still lands (it postdates it). */
internal class AddonConfigSaver(
    private val dbId: Long,
    private val loadConfig: suspend () -> String?,
    private val saveConfig: suspend (String) -> Unit,
    private val scope: CoroutineScope = sharedScope,
) {
    /** Enqueues a merge; never throws into the JS call that reported the save. */
    fun save(updates: Map<String, String>) {
        val filtered = updates.filterKeys { it.isNotBlank() }
        if (filtered.isEmpty()) return
        val epoch = epochFor(dbId).get()
        scope.launch { runCatching { mergeLocked(filtered, epoch) } }
    }

    /** Bumps the epoch, then enqueues removal of [keys] behind queued saves and awaits it; an executing
     * save finishes first, then loses its session keys. Credentials/options kept; gone addon drops. */
    suspend fun signOutNow(keys: Set<String>) {
        epochFor(dbId).incrementAndGet()
        if (keys.isEmpty()) return
        scope.async {
            mutexFor(dbId).withLock {
                val current = loadConfig() ?: return@withLock
                saveConfig(removeConfigKeys(current, keys))
            }
        }.await()
    }

    /** Final merge queued behind prior [save]s (see class doc); drops when the addon is gone. */
    suspend fun mergeNow(updates: Map<String, String>) {
        val filtered = updates.filterKeys { it.isNotBlank() }
        if (filtered.isEmpty()) return
        scope.async { mergeLocked(filtered) }.await()
    }

    /** Write primitive: one read-merge-write under the mutex; epoch-stale queued saves drop. */
    private suspend fun mergeLocked(updates: Map<String, String>, capturedEpoch: Long? = null) {
        mutexFor(dbId).withLock {
            if (capturedEpoch != null && capturedEpoch != epochFor(dbId).get()) return
            val current = loadConfig() ?: return
            saveConfig(mergeConfigJson(current, updates))
        }
    }

    /** Shared constants and helpers for AddonConfigSaver. */
    companion object {
        private val mutexes = java.util.concurrent.ConcurrentHashMap<Long, Mutex>()
        private val epochs = java.util.concurrent.ConcurrentHashMap<Long, java.util.concurrent.atomic.AtomicLong>()
        private val sharedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        private fun mutexFor(dbId: Long): Mutex = mutexes.computeIfAbsent(dbId) { Mutex() }

        private fun epochFor(dbId: Long) = epochs.computeIfAbsent(dbId) { java.util.concurrent.atomic.AtomicLong() }
    }
}

/** Builds the repository-backed [AddonConfigSaver] for one installed addon. */
internal fun addonConfigSaver(repository: UniflixRepository, dbId: Long): AddonConfigSaver =
    AddonConfigSaver(
        dbId = dbId,
        loadConfig = { repository.addonById(dbId)?.configJson },
        saveConfig = { merged -> repository.setAddonConfig(dbId, merged) },
    )

