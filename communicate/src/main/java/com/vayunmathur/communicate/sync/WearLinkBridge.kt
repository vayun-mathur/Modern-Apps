package com.vayunmathur.communicate.sync

import android.content.Context
import com.vayunmathur.communicate.data.WearCommunicateStore
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.communicate.WearCommOp
import com.vayunmathur.library.wearlink.communicate.WearCommWatchState
import com.vayunmathur.library.wearlink.communicate.WearCommunicateProtocol
import com.vayunmathur.library.wearlink.communicate.WearCommunicateSnapshot
import com.vayunmathur.library.wearlink.communicate.WearIncomingCall
import com.vayunmathur.library.wearlink.communicate.WearNewMessageAlert
import com.vayunmathur.library.wearlink.communicate.WearOpResult
import com.vayunmathur.library.wearlink.communicate.WearThreadPage
import com.vayunmathur.library.wearlink.communicate.WearThreadRequest
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/**
 * Tracks watch ops currently in flight over the conduit so queueing a new op
 * does not resend earlier ops that are still awaiting their phone verdict;
 * reconnect clears the in-flight set so still-pending ops resend cleanly.
 */
internal class WearInFlightOpTracker {
    private val lock = Any()
    private val inFlight = LinkedHashSet<String>()

    fun claimToSend(ops: List<WearCommOp>, forceResend: Boolean = false): List<WearCommOp> =
        synchronized(lock) {
            if (forceResend) inFlight.clear()
            val toSend = ops.filter { it.opId !in inFlight }
            for (op in toSend) inFlight.add(op.opId)
            toSend
        }

    fun releaseFailed(opId: String) {
        synchronized(lock) { inFlight.remove(opId) }
    }

    fun onResult(opId: String) {
        synchronized(lock) { inFlight.remove(opId) }
    }

    fun onDisconnected() {
        synchronized(lock) { inFlight.clear() }
    }
}

/**
 * Watch side of the Watch conduit client for Communicate: snapshot data
 * items and thread pages land in [WearCommunicateStore], alerts surface
 * as store state, pending ops and page/sync requests are messages.
 * Transport is `WearLinkClientNode` (Messenger to the Watch app's conduit
 * service); this app owns no RFCOMM link. Delivery is bound to this
 * process being alive; pending ops resend on reconnect and leave on
 * a phone success or terminal verdict.
 */
object WearLinkBridge {
    private const val TAG = "WearLinkBridge"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightTracker = WearInFlightOpTracker()

    @Volatile
    private var node: WearLinkClientNode? = null

    fun get(context: Context): WearLinkClientNode {
        val appContext = context.applicationContext
        return node ?: synchronized(this) {
            node ?: create(appContext).also { node = it }
        }
    }

    private fun create(context: Context): WearLinkClientNode {
        val store = WearCommunicateStore.get(context)
        val listener = object : WearLinkListener {
            override fun onData(path: String, body: ByteArray) {
                if (path != WearCommunicateProtocol.SNAPSHOT_PATH) return
                val snapshot = runCatching {
                    WearCommunicateProtocol.json.decodeFromString<WearCommunicateSnapshot>(
                        body.decodeToString(),
                    )
                }.getOrNull()
                if (snapshot == null) {
                    Log.status(TAG, "ignoring malformed snapshot")
                    return
                }
                store.setSnapshot(snapshot)
            }

            override fun onMessage(path: String, body: ByteArray) {
                val text = body.decodeToString()
                when (path) {
                    WearCommunicateProtocol.THREAD_PAGE_PATH -> runCatching {
                        WearCommunicateProtocol.json.decodeFromString<WearThreadPage>(text)
                    }.getOrNull()?.let { store.setThreadPage(it) }
                    WearCommunicateProtocol.NEW_MESSAGE_PATH -> runCatching {
                        WearCommunicateProtocol.json.decodeFromString<WearNewMessageAlert>(text)
                    }.getOrNull()?.let { store.setAlert(it) }
                    WearCommunicateProtocol.INCOMING_CALL_PATH -> runCatching {
                        WearCommunicateProtocol.json.decodeFromString<WearIncomingCall>(text)
                    }.getOrNull()?.let { store.setIncomingCall(it) }
                    WearCommunicateProtocol.OP_RESULT_PATH -> runCatching {
                        WearCommunicateProtocol.json.decodeFromString<WearOpResult>(text)
                    }.getOrNull()?.let { result ->
                        inFlightTracker.onResult(result.opId)
                        store.applyOpResult(result)
                    }
                }
            }
        }
        // Conduit appId = first path segment of the communicate paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        val created = WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearCommunicateProtocol.SNAPSHOT_PATH),
            listener,
        )
        scope.launch {
            var wasConnected = false
            created.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                if (!connected && wasConnected) {
                    inFlightTracker.onDisconnected()
                }
                if (connected && !wasConnected) {
                    flushPending(context, forceResend = true)
                    publishWatchState(context)
                }
                wasConnected = connected
            }
        }
        created.start()
        return created
    }

    /** Sends pending ops not already in flight (or all pending ops when [forceResend] is true on reconnect). */
    fun flushPending(context: Context, forceResend: Boolean = false) {
        val ops = WearCommunicateStore.get(context).pendingOps.value
        if (ops.isEmpty()) return
        val toSend = inFlightTracker.claimToSend(ops, forceResend = forceResend)
        if (toSend.isEmpty()) return
        scope.launch {
            val link = get(context)
            for (op in toSend) {
                val sent = link.sendMessage(
                    WearCommunicateProtocol.OP_PATH,
                    WearCommunicateProtocol.json.encodeToString(op).encodeToByteArray(),
                    requireAck = true,
                )
                if (!sent) inFlightTracker.releaseFailed(op.opId)
            }
        }
    }

    fun publishWatchState(context: Context) {
        val store = WearCommunicateStore.get(context)
        val state = WearCommWatchState(
            appliedGeneratedAtMillis = store.appliedGeneratedAtMillis,
            threadCount = store.snapshot.value.threads.size,
            pendingOps = store.pendingOps.value.size,
        )
        scope.launch {
            get(context).putData(
                WearCommunicateProtocol.WATCH_STATE_PATH,
                WearCommunicateProtocol.json.encodeToString(state).encodeToByteArray(),
            )
        }
    }

    /** Ask the phone for a fresh snapshot; false when no session is live. */
    suspend fun requestSync(context: Context): Boolean =
        get(context).sendMessage(WearCommunicateProtocol.REQUEST_SYNC_PATH, ByteArray(0))

    /** Ask the phone for one thread page (latest when [beforeTimestampMillis] is 0). */
    suspend fun requestThreadPage(
        context: Context,
        threadKey: String,
        beforeTimestampMillis: Long = 0L,
        beforeMessageKey: String = "",
    ): Boolean = get(context).sendMessage(
        WearCommunicateProtocol.REQUEST_THREAD_PATH,
        WearCommunicateProtocol.json.encodeToString(
            WearThreadRequest(threadKey, beforeTimestampMillis, beforeMessageKey),
        ).encodeToByteArray(),
    )
}
