package com.vayunmathur.email.sync

import android.content.Context
import com.vayunmathur.email.data.WearEmailStore
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.email.WearEmailProtocol
import com.vayunmathur.library.wearlink.email.WearEmailSnapshot
import com.vayunmathur.library.wearlink.email.WearEmailWatchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/** Watch side of the conduit client for Email: snapshot into the store, ops/state out. */
object WearLinkBridge {
    private const val TAG = "WearEmailBridge"
    internal const val SNAPSHOT_STALE_MS: Long = 15L * 60 * 1000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var node: WearLinkClientNode? = null

    fun get(context: Context): WearLinkClientNode {
        val appContext = context.applicationContext
        return node ?: synchronized(this) { node ?: create(appContext).also { node = it } }
    }

    internal fun shouldRequestSync(
        messageCount: Int,
        appliedGeneratedAtMillis: Long,
        nowMillis: Long,
    ): Boolean =
        messageCount == 0 ||
            appliedGeneratedAtMillis <= 0L ||
            nowMillis - appliedGeneratedAtMillis >= SNAPSHOT_STALE_MS

    private fun create(context: Context): WearLinkClientNode {
        val listener =
            object : WearLinkListener {
                override fun onData(
                    path: String,
                    body: ByteArray,
                ) {
                    if (path != WearEmailProtocol.SNAPSHOT_PATH) return
                    val snapshot =
                        runCatching {
                            WearEmailProtocol.json.decodeFromString<WearEmailSnapshot>(body.decodeToString())
                        }.getOrNull()
                    if (snapshot == null) {
                        Log.status(TAG, "ignoring malformed snapshot")
                        return
                    }
                    WearEmailStore.get(context).setSnapshot(snapshot)
                }
            }
        val created = WearLinkClientNode(context, ConduitProtocol.routeKey(WearEmailProtocol.SNAPSHOT_PATH), listener)
        scope.launch {
            var wasConnected = false
            created.state.collect { state ->
                val connected = state is WearLinkState.Connected
                if (connected && !wasConnected) {
                    flushPending(context)
                    publishWatchState(context)
                    val store = WearEmailStore.get(context)
                    if (shouldRequestSync(
                            store.messages.value.size,
                            store.appliedGeneratedAtMillis,
                            System.currentTimeMillis(),
                        )
                    ) {
                        created.sendMessage(WearEmailProtocol.REQUEST_SYNC_PATH, ByteArray(0))
                    }
                }
                wasConnected = connected
            }
        }
        created.start()
        return created
    }

    fun flushPending(context: Context) {
        val ops = WearEmailStore.get(context).pendingOps.value
        if (ops.isEmpty()) return
        scope.launch {
            val link = get(context)
            for (op in ops) {
                link.sendMessage(
                    WearEmailProtocol.OP_PATH,
                    WearEmailProtocol.json.encodeToString(op).encodeToByteArray(),
                    requireAck = true,
                )
            }
        }
    }

    fun publishWatchState(context: Context) {
        val store = WearEmailStore.get(context)
        val state =
            WearEmailWatchState(store.appliedGeneratedAtMillis, store.messages.value.size, store.pendingOps.value.size)
        scope.launch {
            get(
                context,
            ).putData(
                WearEmailProtocol.WATCH_STATE_PATH,
                WearEmailProtocol.json.encodeToString(state).encodeToByteArray(),
            )
        }
    }

    suspend fun requestSync(context: Context): Boolean =
        get(context).sendMessage(WearEmailProtocol.REQUEST_SYNC_PATH, ByteArray(0))

    fun requestSyncIfStale(context: Context) {
        val link = get(context)
        if (!link.isConnected) return
        val store = WearEmailStore.get(context)
        if (shouldRequestSync(store.messages.value.size, store.appliedGeneratedAtMillis, System.currentTimeMillis())) {
            scope.launch { link.sendMessage(WearEmailProtocol.REQUEST_SYNC_PATH, ByteArray(0)) }
        }
    }
}
