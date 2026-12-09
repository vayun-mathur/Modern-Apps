package com.vayunmathur.email.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.email.WearEmailMessage
import com.vayunmathur.library.wearlink.email.WearEmailOp
import com.vayunmathur.library.wearlink.email.WearEmailOpKind
import com.vayunmathur.library.wearlink.email.WearEmailProtocol
import com.vayunmathur.library.wearlink.email.WearEmailSnapshot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.File

/** Watch local truth: last phone snapshot merged with pending mark-read ops, persisted atomically off-main. */
@OptIn(ExperimentalCoroutinesApi::class)
class WearEmailStore internal constructor(
    private val snapshotFile: File,
    private val pendingFile: File,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onSnapshotApplied: () -> Unit = {},
    private val onPendingChanged: () -> Unit = {},
) {
    companion object {
        private const val TAG = "WearEmailStore"

        /** Pending ops older than this are pruned even if the phone never confirms them. */
        internal const val PENDING_OP_TTL_MS: Long = 24L * 60 * 60 * 1000

        @Volatile private var instance: WearEmailStore? = null

        fun get(context: Context): WearEmailStore {
            val appContext = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: WearEmailStore(
                    snapshotFile = File(appContext.filesDir, "wear-email-snapshot.json"),
                    pendingFile = File(appContext.filesDir, "wear-email-pending.json"),
                    onSnapshotApplied = {
                        com.vayunmathur.email.sync.WearLinkBridge
                            .publishWatchState(appContext)
                    },
                    onPendingChanged = {
                        com.vayunmathur.email.sync.WearLinkBridge
                            .flushPending(appContext)
                    },
                ).also { instance = it }
            }
        }
    }

    private val lock = Any()
    private val persistDispatcher = ioDispatcher.limitedParallelism(1)
    private val persistScope = CoroutineScope(SupervisorJob() + persistDispatcher)

    private var lastSnapshot: WearEmailSnapshot = loadSnapshot()
    private val _pendingOps = MutableStateFlow(loadPending())
    val pendingOps: StateFlow<List<WearEmailOp>> = _pendingOps.asStateFlow()
    private val _messages = MutableStateFlow(merge(lastSnapshot, _pendingOps.value))
    val messages: StateFlow<List<WearEmailMessage>> = _messages.asStateFlow()
    val appliedGeneratedAtMillis: Long
        get() = synchronized(lock) { lastSnapshot.generatedAtMillis }

    /**
     * Apply a phone snapshot if it is at least as new as the currently applied snapshot.
     * Prunes pending ops that are reflected in [snapshot], absent from a newer snapshot,
     * or expired, and persists asynchronously via [AtomicJsonFile.writeTextAtomic].
     */
    fun setSnapshot(snapshot: WearEmailSnapshot): Boolean {
        val snapshotJson: String
        val pendingJson: String?
        synchronized(lock) {
            if (snapshot.generatedAtMillis < lastSnapshot.generatedAtMillis) return false
            lastSnapshot = snapshot
            val now = nowMillis()
            val currentOps = _pendingOps.value
            val remainingOps = prunePendingOps(currentOps, snapshot, now)
            pendingJson =
                if (remainingOps != currentOps) {
                    _pendingOps.value = remainingOps
                    WearEmailProtocol.json.encodeToString(remainingOps)
                } else {
                    null
                }
            _messages.value = merge(snapshot, remainingOps)
            snapshotJson = WearEmailProtocol.json.encodeToString(snapshot)
        }
        if (pendingJson != null) enqueuePersist(pendingFile, pendingJson, "pending")
        enqueuePersist(snapshotFile, snapshotJson, "snapshot")
        onSnapshotApplied()
        return true
    }

    fun markRead(
        message: WearEmailMessage,
        read: Boolean,
    ) {
        val pendingJson: String
        synchronized(lock) {
            val now = nowMillis()
            val op =
                WearEmailOp(
                    kind = WearEmailOpKind.MARK_READ,
                    messageId = message.id,
                    accountEmail = message.accountEmail,
                    folderName = message.folderName,
                    uid = message.uid,
                    read = read,
                    createdAtMillis = now,
                )
            val updated =
                _pendingOps.value
                    .filter { it.messageId != message.id && !isExpired(it, now) } + op
            _pendingOps.value = updated
            _messages.value = merge(lastSnapshot, updated)
            pendingJson = WearEmailProtocol.json.encodeToString(updated)
        }
        enqueuePersist(pendingFile, pendingJson, "pending")
        onPendingChanged()
    }

    /** Wait for all queued atomic disk writes to finish (for deterministic unit tests). */
    internal suspend fun awaitPersisted() {
        withContext(persistDispatcher) {}
    }

    private fun prunePendingOps(
        ops: List<WearEmailOp>,
        snapshot: WearEmailSnapshot,
        now: Long,
    ): List<WearEmailOp> {
        val byId = snapshot.messages.associateBy { it.id }
        return ops.filterNot { op ->
            val msg = byId[op.messageId]
            val reflected = msg != null && msg.isRead == op.read
            val absentFromNewer = msg == null && snapshot.generatedAtMillis > op.createdAtMillis
            val expired = isExpired(op, now)
            reflected || absentFromNewer || expired
        }
    }

    private fun isExpired(
        op: WearEmailOp,
        now: Long,
    ): Boolean = op.createdAtMillis > 0L && now - op.createdAtMillis >= PENDING_OP_TTL_MS

    private fun merge(
        snapshot: WearEmailSnapshot,
        ops: List<WearEmailOp>,
    ): List<WearEmailMessage> {
        val byId = ops.associateBy { it.messageId }
        return snapshot.messages.map { m -> byId[m.id]?.let { m.copy(isRead = it.read) } ?: m }
    }

    private fun loadSnapshot(): WearEmailSnapshot =
        runCatching {
            WearEmailProtocol.json.decodeFromString<WearEmailSnapshot>(snapshotFile.readText())
        }.getOrDefault(WearEmailSnapshot())

    private fun loadPending(): List<WearEmailOp> =
        runCatching {
            WearEmailProtocol.json.decodeFromString<List<WearEmailOp>>(pendingFile.readText())
        }.getOrDefault(emptyList())

    private fun enqueuePersist(
        file: File,
        encoded: String,
        label: String,
    ) {
        persistScope.launch {
            if (!AtomicJsonFile.writeTextAtomic(file, encoded)) {
                Log.status(TAG, "atomic persist $label failed")
            }
        }
    }
}
