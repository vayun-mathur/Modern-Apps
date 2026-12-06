package com.vayunmathur.email.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.email.WearEmailMessage
import com.vayunmathur.library.wearlink.email.WearEmailOp
import com.vayunmathur.library.wearlink.email.WearEmailProtocol
import com.vayunmathur.library.wearlink.email.WearEmailSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import java.io.File

/** Watch local truth: last phone snapshot merged with pending mark-read ops, persisted as JSON. */
class WearEmailStore private constructor(
    private val context: Context,
) {
    companion object {
        private const val TAG = "WearEmailStore"

        @Volatile private var instance: WearEmailStore? = null

        fun get(context: Context): WearEmailStore =
            instance ?: synchronized(this) {
                instance ?: WearEmailStore(context.applicationContext).also { instance = it }
            }
    }

    private val snapshotFile = File(context.filesDir, "wear-email-snapshot.json")
    private val pendingFile = File(context.filesDir, "wear-email-pending.json")
    private var lastSnapshot: WearEmailSnapshot = loadSnapshot()
    private val _pendingOps = MutableStateFlow(loadPending())
    val pendingOps: StateFlow<List<WearEmailOp>> = _pendingOps.asStateFlow()
    private val _messages = MutableStateFlow(merge(lastSnapshot, _pendingOps.value))
    val messages: StateFlow<List<WearEmailMessage>> = _messages.asStateFlow()
    val appliedGeneratedAtMillis: Long get() = lastSnapshot.generatedAtMillis

    fun setSnapshot(snapshot: WearEmailSnapshot) {
        lastSnapshot = snapshot
        val reflected =
            _pendingOps.value.filter { op ->
                snapshot.messages.firstOrNull { it.id == op.messageId }?.isRead == op.read
            }
        if (reflected.isNotEmpty()) {
            _pendingOps.value = _pendingOps.value - reflected.toSet()
            persistPending()
        }
        _messages.value = merge(snapshot, _pendingOps.value)
        persistSnapshot()
        com.vayunmathur.email.sync.WearLinkBridge
            .publishWatchState(context)
    }

    fun markRead(
        message: WearEmailMessage,
        read: Boolean,
    ) {
        val op =
            WearEmailOp(
                com.vayunmathur.library.wearlink.email.WearEmailOpKind.MARK_READ,
                message.id,
                message.accountEmail,
                message.folderName,
                message.uid,
                read,
            )
        _pendingOps.value = _pendingOps.value.filter { it.messageId != message.id } + op
        persistPending()
        _messages.value = merge(lastSnapshot, _pendingOps.value)
        com.vayunmathur.email.sync.WearLinkBridge
            .flushPending(context)
    }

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

    private fun persistSnapshot() {
        runCatching {
            snapshotFile.writeText(WearEmailProtocol.json.encodeToString(lastSnapshot))
        }.onFailure { Log.status(TAG, "persist failed: ${it.message}") }
    }

    private fun persistPending() {
        runCatching {
            pendingFile.writeText(WearEmailProtocol.json.encodeToString(_pendingOps.value))
        }.onFailure { Log.status(TAG, "persist pending failed: ${it.message}") }
    }
}
