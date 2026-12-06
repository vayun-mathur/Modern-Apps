package com.vayunmathur.securemail.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.securemail.WearSecureMailOp
import com.vayunmathur.library.wearlink.securemail.WearSecureMailOpKind
import com.vayunmathur.library.wearlink.securemail.WearSecureMailProtocol
import com.vayunmathur.library.wearlink.securemail.WearSecureMailSnapshot
import com.vayunmathur.library.wearlink.securemail.WearSecureMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import java.io.File

/** Watch local truth: metadata-only snapshot merged with pending mark-read ops. */
class WearSecureMailStore private constructor(
    private val context: Context,
) {
    companion object {
        private const val TAG = "WearSecureMailStore"

        @Volatile private var instance: WearSecureMailStore? = null

        fun get(context: Context): WearSecureMailStore =
            instance ?: synchronized(this) {
                instance ?: WearSecureMailStore(context.applicationContext).also { instance = it }
            }
    }

    private val snapshotFile = File(context.filesDir, "wear-securemail-snapshot.json")
    private val pendingFile = File(context.filesDir, "wear-securemail-pending.json")
    private var lastSnapshot: WearSecureMailSnapshot = loadSnapshot()
    private val _pendingOps = MutableStateFlow(loadPending())
    val pendingOps: StateFlow<List<WearSecureMailOp>> = _pendingOps.asStateFlow()
    private val _messages = MutableStateFlow(merge(lastSnapshot, _pendingOps.value))
    val messages: StateFlow<List<WearSecureMessage>> = _messages.asStateFlow()
    val appliedGeneratedAtMillis: Long get() = lastSnapshot.generatedAtMillis

    fun setSnapshot(snapshot: WearSecureMailSnapshot) {
        lastSnapshot = snapshot
        val reflected =
            _pendingOps.value.filter { op ->
                snapshot.messages.firstOrNull { it.id == op.messageId }?.isRead ==
                    op.read
            }
        if (reflected.isNotEmpty()) {
            _pendingOps.value = _pendingOps.value - reflected.toSet()
            persistPending()
        }
        _messages.value = merge(snapshot, _pendingOps.value)
        persistSnapshot()
        com.vayunmathur.securemail.sync.WearLinkBridge
            .publishWatchState(context)
    }

    fun markRead(
        message: WearSecureMessage,
        read: Boolean,
    ) {
        val op = WearSecureMailOp(WearSecureMailOpKind.MARK_READ, message.id, read)
        _pendingOps.value = _pendingOps.value.filter { it.messageId != message.id } + op
        persistPending()
        _messages.value = merge(lastSnapshot, _pendingOps.value)
        com.vayunmathur.securemail.sync.WearLinkBridge
            .flushPending(context)
    }

    private fun merge(
        snapshot: WearSecureMailSnapshot,
        ops: List<WearSecureMailOp>,
    ): List<WearSecureMessage> {
        val byId = ops.associateBy { it.messageId }
        return snapshot.messages.map { m -> byId[m.id]?.let { m.copy(isRead = it.read) } ?: m }
    }

    private fun loadSnapshot(): WearSecureMailSnapshot =
        runCatching {
            WearSecureMailProtocol.json.decodeFromString<WearSecureMailSnapshot>(snapshotFile.readText())
        }.getOrDefault(WearSecureMailSnapshot())

    private fun loadPending(): List<WearSecureMailOp> =
        runCatching {
            WearSecureMailProtocol.json.decodeFromString<List<WearSecureMailOp>>(pendingFile.readText())
        }.getOrDefault(emptyList())

    private fun persistSnapshot() {
        runCatching {
            snapshotFile.writeText(WearSecureMailProtocol.json.encodeToString(lastSnapshot))
        }.onFailure { Log.status(TAG, "persist failed: ${it.message}") }
    }

    private fun persistPending() {
        runCatching {
            pendingFile.writeText(WearSecureMailProtocol.json.encodeToString(_pendingOps.value))
        }.onFailure { Log.status(TAG, "persist pending failed: ${it.message}") }
    }
}
