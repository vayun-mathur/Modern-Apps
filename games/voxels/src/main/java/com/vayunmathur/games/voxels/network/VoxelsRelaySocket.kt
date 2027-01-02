package com.vayunmathur.games.voxels.network

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.WebSocketClient
import com.vayunmathur.library.network.webSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Minimal text WebSocket connection abstraction; production wraps `WsSession`, tests inject a mock. */
internal interface VoxelsWsConnection {
    val incoming: Flow<String>

    suspend fun send(text: String)

    suspend fun close()
}

/** WebSocket transport seam: null uses `webSocket`; unit tests install a fake. */
internal fun interface VoxelsWsTransport {
    suspend fun connect(
        url: String,
        block: suspend (VoxelsWsConnection) -> Unit,
    )
}

@Serializable
internal data class VoxelsPullEntry(
    val seq: Int = 0,
    val ciphertext: String = "",
)

@Serializable
internal data class VoxelsRpcResp(
    val op: String = "",
    @SerialName("req_id") val reqId: String = "",
    val ok: Boolean = false,
    val status: Int = 0,
    val bundle: String? = null,
    val seq: Int? = null,
    val entries: List<VoxelsPullEntry>? = null,
)

/**
 * Manages the Voxels relay WebSocket (`wss://api.maproj.org/voxels/ws`) for both
 * long-lived subscriptions (`startLive`) and correlated JSON RPC requests (`callRpc`).
 *
 * When a live subscription socket is connected, RPCs multiplex over that socket so the app
 * keeps one WebSocket open. When no live socket is open, RPCs auto-connect a pooled on-demand
 * WebSocket that closes after [idleTimeoutMs] of inactivity.
 */
@Suppress("TooManyFunctions")
internal class VoxelsRelaySocket(
    private val url: String,
    private val tag: String,
    private val json: Json,
) {
    private data class PendingRpc(
        val conn: VoxelsWsConnection,
        val deferred: CompletableDeferred<VoxelsRpcResp?>,
    )

    private sealed interface SendOutcome {
        data class Answered(val resp: VoxelsRpcResp) : SendOutcome

        data object SendFailed : SendOutcome

        data object NoResponse : SendOutcome
    }

    var transport: VoxelsWsTransport? = null
        set(value) {
            field = value
            closePooled()
        }

    var rpcTimeoutMs: Long = DEFAULT_RPC_TIMEOUT_MS
    var idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS

    @Volatile private var liveConn: VoxelsWsConnection? = null
    private var liveJob: Job? = null
    private var liveChannel: String? = null

    @Volatile private var pooledConn: VoxelsWsConnection? = null
    private var pooledJob: Job? = null
    private var idleCloseJob: Job? = null
    private val pooledMutex = Mutex()
    private val rpcScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightPooled = AtomicInteger(0)
    private val reqCounter = AtomicLong(0L)
    private val pending = ConcurrentHashMap<String, PendingRpc>()

    val isLive: Boolean get() = liveConn != null

    fun nextReqId(): String = "r${reqCounter.incrementAndGet()}"

    @Synchronized
    fun startLive(
        scope: CoroutineScope,
        channel: String,
        subFrame: String,
        onConnected: suspend () -> Unit,
        onMessage: (String) -> Unit,
    ) {
        if (liveChannel == channel && liveJob?.isActive == true) return
        stopLive()
        liveChannel = channel
        liveJob = scope.launch(Dispatchers.IO) {
            runLiveLoop(channel, subFrame, onConnected, onMessage)
        }
    }

    @Synchronized
    fun stopLive() {
        liveJob?.cancel()
        liveJob = null
        val prev = liveConn
        liveConn = null
        liveChannel = null
        prev?.let { failPendingFor(it) }
        closePooled()
    }

    fun closePooled() {
        idleCloseJob?.cancel()
        idleCloseJob = null
        val job = pooledJob
        pooledJob = null
        val prev = pooledConn
        pooledConn = null
        job?.cancel()
        prev?.let { failPendingFor(it) }
    }

    // Broad catch is deliberate: any transport failure on a live send returns false to the caller.
    @Suppress("TooGenericExceptionCaught")
    suspend fun sendLive(text: String): Boolean {
        val conn = liveConn ?: return false
        return try {
            conn.send(text)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(tag, "live send failed", e)
            false
        }
    }

    @Suppress("ReturnCount")
    suspend fun callRpc(reqId: String, payload: String): VoxelsRpcResp? {
        liveConn?.let { conn ->
            return (sendAndAwait(conn, reqId, payload, pooled = false) as? SendOutcome.Answered)?.resp
        }
        val existing = pooledConn
        val conn = existing ?: ensurePooledConnection() ?: return null
        val first = sendAndAwait(conn, reqId, payload, pooled = true)
        if (first is SendOutcome.Answered) return first.resp
        if (first !is SendOutcome.SendFailed || existing == null) return null
        // Stale pooled socket failed on write before sending; reconnect once and retry.
        if (pooledConn === existing) closePooled()
        val fresh = ensurePooledConnection() ?: return null
        return (sendAndAwait(fresh, reqId, payload, pooled = true) as? SendOutcome.Answered)?.resp
    }

    // Broad catch is deliberate: any disconnect/handshake error triggers reconnect backoff.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun runLiveLoop(
        channel: String,
        subFrame: String,
        onConnected: suspend () -> Unit,
        onMessage: (String) -> Unit,
    ) {
        var backoff = RECONNECT_INITIAL_MS
        while (currentCoroutineContext().isActive) {
            var opened: VoxelsWsConnection? = null
            try {
                openConnection { conn ->
                    opened = conn
                    liveConn = conn
                    closePooledIfIdle()
                    conn.send(subFrame)
                    backoff = RECONNECT_INITIAL_MS
                    driveLiveSession(conn, channel, onConnected, onMessage)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(tag, "Live socket disconnected for $channel; retrying in ${backoff}ms", e)
            } finally {
                if (opened != null && liveConn === opened) liveConn = null
                opened?.let { failPendingFor(it) }
            }
            if (!currentCoroutineContext().isActive) break
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(RECONNECT_MAX_MS)
        }
    }

    // Broad catch is deliberate: callback exceptions must not tear down the live receive loop.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun driveLiveSession(
        conn: VoxelsWsConnection,
        channel: String,
        onConnected: suspend () -> Unit,
        onMessage: (String) -> Unit,
    ) = coroutineScope {
        val hookJob = launch {
            try {
                onConnected()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(tag, "onConnected callback failed for $channel", e)
            }
        }
        try {
            conn.incoming.collect { text ->
                handleFrame(text, onMessage)
            }
        } finally {
            hookJob.cancel()
        }
    }

    private suspend fun ensurePooledConnection(): VoxelsWsConnection? {
        val current = liveConn ?: pooledConn
        if (current != null) return current
        return pooledMutex.withLock {
            liveConn ?: pooledConn ?: openPooledLocked()
        }
    }

    // Broad catch is deliberate: any connect/read failure resolves the waiter with null.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun openPooledLocked(): VoxelsWsConnection? {
        val ready = CompletableDeferred<VoxelsWsConnection?>()
        val job = rpcScope.launch {
            var opened: VoxelsWsConnection? = null
            try {
                openConnection { conn ->
                    opened = conn
                    pooledConn = conn
                    ready.complete(conn)
                    conn.incoming.collect { text ->
                        handleFrame(text, onPush = null)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(tag, "rpc websocket failed", e)
            } finally {
                if (opened != null && pooledConn === opened) pooledConn = null
                if (!ready.isCompleted) ready.complete(null)
                opened?.let { failPendingFor(it) }
            }
        }
        pooledJob = job
        val conn = withContext(Dispatchers.IO) {
            withTimeoutOrNull(rpcTimeoutMs) { ready.await() }
        }
        if (conn == null) {
            job.cancel()
            if (pooledJob === job) pooledJob = null
        }
        return conn
    }

    // Broad catch is deliberate: write errors signal SendFailed so callers degrade/retry cleanly.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun sendAndAwait(
        conn: VoxelsWsConnection,
        reqId: String,
        payload: String,
        pooled: Boolean,
    ): SendOutcome {
        if (pooled) {
            inFlightPooled.incrementAndGet()
            idleCloseJob?.cancel()
        }
        val deferred = CompletableDeferred<VoxelsRpcResp?>()
        pending[reqId] = PendingRpc(conn, deferred)
        try {
            val wrote = try {
                conn.send(payload)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(tag, "rpc send failed", e)
                if (pooled && pooledConn === conn) closePooled()
                false
            }
            if (!wrote) return SendOutcome.SendFailed
            val resp = withContext(Dispatchers.IO) {
                withTimeoutOrNull(rpcTimeoutMs) { deferred.await() }
            }
            return if (resp != null) SendOutcome.Answered(resp) else SendOutcome.NoResponse
        } finally {
            pending.remove(reqId)
            if (pooled && inFlightPooled.decrementAndGet() == 0) {
                scheduleIdleClose()
            }
        }
    }

    private fun scheduleIdleClose() {
        idleCloseJob?.cancel()
        idleCloseJob = rpcScope.launch {
            delay(idleTimeoutMs)
            closePooledIfIdle()
        }
    }

    private fun closePooledIfIdle() {
        if (inFlightPooled.get() == 0 && pooledConn != null) {
            closePooled()
        }
    }

    private fun handleFrame(text: String, onPush: ((String) -> Unit)?) {
        if (text.contains("\"op\"")) {
            val resp = runCatching { json.decodeFromString<VoxelsRpcResp>(text) }.getOrNull()
            if (resp != null && resp.op == "resp" && resp.reqId.isNotEmpty()) {
                pending.remove(resp.reqId)?.deferred?.complete(resp)
                return
            }
        }
        onPush?.invoke(text)
    }

    private fun failPendingFor(conn: VoxelsWsConnection) {
        val it = pending.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.value.conn === conn) {
                it.remove()
                entry.value.deferred.complete(null)
            }
        }
    }

    private suspend fun openConnection(block: suspend (VoxelsWsConnection) -> Unit) {
        val custom = transport
        if (custom != null) {
            custom.connect(url) { conn ->
                try {
                    block(conn)
                } finally {
                    withContext(NonCancellable) {
                        runCatching { conn.close() }
                    }
                }
            }
        } else {
            webSocket(url) {
                val session = this
                val conn = object : VoxelsWsConnection {
                    override val incoming: Flow<String> = session.incoming.mapNotNull { frame ->
                        (frame as? WebSocketClient.WsFrame.Text)?.text
                    }

                    override suspend fun send(text: String) = session.send(text)

                    override suspend fun close() = session.close()
                }
                block(conn)
            }
        }
    }

    companion object {
        private const val RECONNECT_INITIAL_MS = 1000L
        private const val RECONNECT_MAX_MS = 15_000L
        internal const val DEFAULT_RPC_TIMEOUT_MS = 15_000L
        internal const val DEFAULT_IDLE_TIMEOUT_MS = 30_000L
    }
}
