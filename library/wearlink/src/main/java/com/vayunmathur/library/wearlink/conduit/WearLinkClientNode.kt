package com.vayunmathur.library.wearlink.conduit

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SharedMemory
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.StreamHeader
import com.vayunmathur.library.wearlink.StreamSink
import com.vayunmathur.library.wearlink.StreamSource
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkProtocol
import com.vayunmathur.library.wearlink.WearLinkState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/**
 * Drop-in replacement for
 * [com.vayunmathur.library.wearlink.WearLinkNode] with the same used API
 * (constructor, [start]/[stop], [state], [sendMessage], [putData],
 * [sendStream] and the [WearLinkListener] callbacks), implemented over a
 * Messenger binding to the Watch app's conduit service instead of owning
 * an RFCOMM link. Only the Watch apps hold Bluetooth permissions; client
 * apps hold none for this channel.
 *
 * If the Watch app is absent the node reports [WearLinkState.NotInstalled];
 * if it is present but the service cannot be bound it reports
 * [WearLinkState.Unavailable]. Neither case crashes or blocks: sends
 * simply return false, exactly as an unconnected node does today.
 *
 * [request] is unsupported: it returns null. It is unused repo-wide (all
 * thirteen pairs use putData snapshots + sendMessage ops), so the conduit
 * protocol carries no request/response correlation; adding one later is
 * additive (a new message code), not a redesign.
 *
 * Ack semantics: with `requireAck = true`, [sendMessage] returns true once
 * the conduit has accepted the message for forwarding, not once the peer
 * app has processed it — the conduit has no per-message peer ack today.
 */
class WearLinkClientNode(
    context: Context,
    private val appId: String,
    private val listener: WearLinkListener,
) {
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow<WearLinkState>(WearLinkState.Stopped)
    val state: StateFlow<WearLinkState> = _state.asStateFlow()
    val isConnected: Boolean get() = _state.value is WearLinkState.Connected

    private val lifecycleLock = Any()
    private val streamIds = AtomicLong(1)
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var incoming: Messenger? = null
    private var desiredStarted = false
    private var lifecycleGeneration = 0L
    private var rebindAttempt = 0
    private var pendingRebind: Runnable? = null
    private var boundDeferred = CompletableDeferred<Boolean>()

    @Volatile private var conduit: Messenger? = null

    @Volatile private var bound = false
    private val inboundSinks = mutableMapOf<Long, Pair<StreamSink, Long>>()

    internal val connection: ServiceConnection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                service: IBinder?,
            ) {
                val target = service?.let { Messenger(it) } ?: return
                val reply: Messenger
                val generation: Long
                synchronized(lifecycleLock) {
                    if (!bound || !desiredStarted) return
                    reply = incoming ?: return
                    generation = lifecycleGeneration
                }
                // Submit MSG_REGISTER on the binder strictly BEFORE publishing
                // `conduit` or completing `boundDeferred`: otherwise an
                // `awaitBound()` caller on another thread can send MSG_PUT_DATA
                // or MSG_SEND_MESSAGE ahead of MSG_REGISTER, and ConduitHost
                // silently drops messages from unregistered binders.
                val registered =
                    sendMessageWith(target, reply, ConduitProtocol.MSG_REGISTER) {
                        putString(ConduitProtocol.KEY_APP_ID, appId)
                        putString(ConduitProtocol.KEY_CALLER_PACKAGE, appContext.packageName)
                    }
                if (!registered) {
                    handleDeadBinding("register IPC failed")
                    return
                }
                synchronized(lifecycleLock) {
                    if (!bound || !desiredStarted || lifecycleGeneration != generation) return
                    conduit = target
                    rebindAttempt = 0
                    pendingRebind?.let { handler?.removeCallbacks(it) }
                    pendingRebind = null
                    boundDeferred.complete(true)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                synchronized(lifecycleLock) {
                    conduit = null
                    resetBoundDeferredLocked()
                    if (bound) _state.value = WearLinkState.Unavailable
                }
                closeInboundSinks()
            }

            override fun onBindingDied(name: ComponentName?) {
                handleDeadBinding("binding died")
            }

            override fun onNullBinding(name: ComponentName?) {
                handleDeadBinding("null binding")
            }
        }

    fun start() {
        synchronized(lifecycleLock) {
            if (desiredStarted) return
            if (!isWatchInstalled()) {
                _state.value = WearLinkState.NotInstalled
                Log.status(TAG, "Watch app not installed; conduit unavailable for $appId")
                return
            }
            desiredStarted = true
            rebindAttempt = 0
            lifecycleGeneration++
            resetBoundDeferredLocked()
            val worker = HandlerThread("WearLinkClient-$appId").also { it.start() }
            val workerHandler = Handler(worker.looper) { msg -> handleConduitMessage(msg) }
            thread = worker
            handler = workerHandler
            incoming = Messenger(workerHandler)
            val ok = attemptBindLocked()
            if (!ok) {
                // Initial bind refused: release ServiceConnection and worker
                // cleanly so no HandlerThread or Messenger leaks.
                runCatching { appContext.unbindService(connection) }
                desiredStarted = false
                bound = false
                conduit = null
                incoming = null
                handler = null
                thread = null
                worker.quitSafely()
                boundDeferred.complete(false)
                _state.value = WearLinkState.Unavailable
            }
        }
    }

    fun stop() {
        val unregisterTarget: Messenger?
        val unregisterReply: Messenger?
        val shouldUnbind: Boolean
        val workerToQuit: HandlerThread?
        synchronized(lifecycleLock) {
            desiredStarted = false
            lifecycleGeneration++
            pendingRebind = null
            handler?.removeCallbacksAndMessages(null)
            handler = null
            shouldUnbind = bound
            unregisterTarget = if (bound) conduit else null
            unregisterReply = if (bound) incoming else null
            bound = false
            conduit = null
            incoming = null
            workerToQuit = thread
            thread = null
            boundDeferred.complete(false)
            boundDeferred = CompletableDeferred()
            _state.value = WearLinkState.Stopped
        }
        if (unregisterTarget != null && unregisterReply != null) {
            sendMessageWith(unregisterTarget, unregisterReply, ConduitProtocol.MSG_UNREGISTER) {
                putString(ConduitProtocol.KEY_APP_ID, appId)
            }
        }
        if (shouldUnbind) {
            runCatching { appContext.unbindService(connection) }
        }
        workerToQuit?.quitSafely()
        closeInboundSinks()
    }

    /**
     * Suspend until the conduit service binding is connected (and registration
     * dispatched) or [timeoutMs] elapses. Returns false immediately when the
     * node is not started or [stop] is called while waiting.
     */
    suspend fun awaitBound(timeoutMs: Long = DEFAULT_AWAIT_BOUND_MS): Boolean {
        val deferred =
            synchronized(lifecycleLock) {
                if (bound && conduit != null) return true
                if (!desiredStarted || timeoutMs <= 0L) return false
                boundDeferred
            }
        return withTimeoutOrNull(timeoutMs) { deferred.await() } == true
    }

    suspend fun sendMessage(
        path: String,
        body: ByteArray,
        requireAck: Boolean = false,
    ): Boolean {
        if (body.size > WearLinkProtocol.MAX_MESSAGE_BYTES) return false
        return sendToConduit(ConduitProtocol.MSG_SEND_MESSAGE, largeBody = body) {
            putString(ConduitProtocol.KEY_APP_ID, appId)
            putString(ConduitProtocol.KEY_PATH, path)
            putBoolean(ConduitProtocol.KEY_REQUIRE_ACK, requireAck)
        }
    }

    /** Unsupported over the conduit (unused repo-wide); always returns null. See class KDoc. */
    @Suppress("FunctionOnlyReturningConstant")
    suspend fun request(
        path: String,
        body: ByteArray,
        timeoutMillis: Long = 10_000,
    ): ByteArray? {
        Log.status(TAG, "request $path (${body.size} bytes, ${timeoutMillis}ms) unsupported over conduit")
        return null
    }

    suspend fun putData(
        path: String,
        body: ByteArray,
    ): Boolean {
        if (body.size > WearLinkProtocol.MAX_DATA_ITEM_BYTES) return false
        return sendToConduit(ConduitProtocol.MSG_PUT_DATA, largeBody = body) {
            putString(ConduitProtocol.KEY_APP_ID, appId)
            putString(ConduitProtocol.KEY_PATH, path)
        }
    }

    suspend fun sendStream(
        path: String,
        source: StreamSource,
    ): Boolean {
        if (source.size < 0L || source.size > WearLinkProtocol.MAX_STREAM_BYTES) return false
        val target: Messenger
        val reply: Messenger
        synchronized(lifecycleLock) {
            target = conduit ?: return false
            reply = incoming ?: return false
        }
        val streamId = streamIds.getAndIncrement()
        val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
        if (pipe != null) {
            return sendStreamOverPipe(target, reply, streamId, path, source, pipe)
        }
        return sendStreamChunked(streamId, path, source)
    }

    private suspend fun sendStreamOverPipe(
        target: Messenger,
        reply: Messenger,
        streamId: Long,
        path: String,
        source: StreamSource,
        pipe: Array<ParcelFileDescriptor>,
    ): Boolean {
        val readEnd = pipe[0]
        val writeEnd = pipe[1]
        val local = ConduitIpc.isLocalBinder(target)
        var sent = false
        try {
            val message = Message.obtain(null, ConduitProtocol.MSG_STREAM_OPEN)
            message.replyTo = reply
            message.data =
                Bundle().apply {
                    putString(ConduitProtocol.KEY_APP_ID, appId)
                    putLong(ConduitProtocol.KEY_STREAM_ID, streamId)
                    putString(ConduitProtocol.KEY_PATH, path)
                    putLong(ConduitProtocol.KEY_TOTAL_SIZE, source.size)
                    putString(ConduitProtocol.KEY_SHA256, source.sha256)
                    putParcelable(ConduitProtocol.KEY_BODY_FD, readEnd)
                }
            target.send(message)
            sent = true
        } catch (expected: RemoteException) {
            Log.debug(TAG, "stream pipe open IPC failed for $path", expected)
            sent = false
        } finally {
            if (!sent || !local) {
                runCatching { readEnd.close() }
            }
            if (!sent) {
                runCatching { writeEnd.close() }
            }
        }
        if (!sent) {
            return false
        }
        return withContext(Dispatchers.IO) {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { out ->
                    var offset = 0L
                    while (offset < source.size) {
                        ensureActive()
                        val length =
                            minOf(
                                ConduitIpc.STREAM_PIPE_CHUNK_BYTES.toLong(),
                                source.size - offset,
                            ).toInt()
                        val chunk = source.readAt(offset, length)
                        if (chunk.isEmpty()) throw IOException("short read at offset $offset")
                        out.write(chunk)
                        offset += chunk.size
                    }
                    out.flush()
                }
                true
            } catch (ce: CancellationException) {
                runCatching { writeEnd.close() }
                throw ce
            } catch (e: Exception) {
                runCatching { writeEnd.close() }
                Log.status(TAG, "stream pipe write failed for $path: ${e.message}")
                false
            }
        }
    }

    private suspend fun sendStreamChunked(
        streamId: Long,
        path: String,
        source: StreamSource,
    ): Boolean =
        withContext(Dispatchers.IO) {
            try {
                if (!sendToConduit(ConduitProtocol.MSG_STREAM_OPEN) {
                        putString(ConduitProtocol.KEY_APP_ID, appId)
                        putLong(ConduitProtocol.KEY_STREAM_ID, streamId)
                        putString(ConduitProtocol.KEY_PATH, path)
                        putLong(ConduitProtocol.KEY_TOTAL_SIZE, source.size)
                        putString(ConduitProtocol.KEY_SHA256, source.sha256)
                    }
                ) {
                    return@withContext false
                }
                var offset = 0L
                while (offset < source.size) {
                    ensureActive()
                    val length =
                        minOf(
                            WearLinkProtocol.STREAM_CHUNK_BYTES.toLong(),
                            source.size - offset,
                        ).toInt()
                    val chunk = source.readAt(offset, length)
                    if (chunk.isEmpty()) return@withContext false
                    if (!sendToConduit(ConduitProtocol.MSG_STREAM_CHUNK) {
                            putString(ConduitProtocol.KEY_APP_ID, appId)
                            putLong(ConduitProtocol.KEY_STREAM_ID, streamId)
                            putByteArray(ConduitProtocol.KEY_BODY, chunk)
                        }
                    ) {
                        return@withContext false
                    }
                    offset += chunk.size
                }
                sendToConduit(ConduitProtocol.MSG_STREAM_CLOSE) {
                    putString(ConduitProtocol.KEY_APP_ID, appId)
                    putLong(ConduitProtocol.KEY_STREAM_ID, streamId)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.status(TAG, "stream chunked write failed for $path: ${e.message}")
                false
            }
        }

    private fun handleDeadBinding(reason: String) {
        val shouldUnbind: Boolean
        synchronized(lifecycleLock) {
            shouldUnbind = bound
            bound = false
            conduit = null
            resetBoundDeferredLocked()
            if (desiredStarted) {
                _state.value = WearLinkState.Unavailable
                scheduleRebindLocked()
            }
        }
        Log.status(TAG, "conduit $reason for $appId; scheduling rebind")
        if (shouldUnbind) {
            runCatching { appContext.unbindService(connection) }
        }
        closeInboundSinks()
    }

    private fun attemptBindLocked(): Boolean {
        // Implicit bind by action + package, not an explicit component:
        // the phone and wear Watch apps declare different ConduitService
        // classes (com.vayunmathur.watch.service vs
        // com.vayunmathur.watch.wear.service) for the same CONDUIT action,
        // so an explicit phone class cannot resolve on a watch. The
        // <queries><package> entry in this library's manifest makes the
        // Watch package visible for the resolution, and the service's
        // signature permission still gates the bind.
        val intent =
            Intent(ConduitProtocol.ACTION).apply {
                setPackage(ConduitProtocol.WATCH_PACKAGE)
            }
        val ok =
            runCatching { appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE) }
                .getOrDefault(false)
        bound = ok
        return ok
    }

    private fun scheduleRebindLocked() {
        val workerHandler = handler ?: return
        pendingRebind?.let { workerHandler.removeCallbacks(it) }
        val gen = lifecycleGeneration
        val delayMs = computeRebindDelayMs(rebindAttempt++)
        val task =
            Runnable {
                synchronized(lifecycleLock) {
                    pendingRebind = null
                    if (!desiredStarted || bound || lifecycleGeneration != gen) return@Runnable
                    if (!isWatchInstalled()) {
                        _state.value = WearLinkState.NotInstalled
                        return@Runnable
                    }
                    if (!attemptBindLocked()) {
                        runCatching { appContext.unbindService(connection) }
                        _state.value = WearLinkState.Unavailable
                        scheduleRebindLocked()
                    }
                }
            }
        pendingRebind = task
        workerHandler.postDelayed(task, delayMs)
    }

    private fun resetBoundDeferredLocked() {
        if (boundDeferred.isCompleted) {
            boundDeferred = CompletableDeferred()
        }
    }

    private fun closeInboundSinks() {
        val orphaned =
            synchronized(inboundSinks) {
                inboundSinks.values.map { it.first }.also { inboundSinks.clear() }
            }
        for (sink in orphaned) {
            runCatching { sink.close(false) }
        }
    }

    private fun isWatchInstalled(): Boolean =
        runCatching {
            appContext.packageManager.getPackageInfo(ConduitProtocol.WATCH_PACKAGE, 0)
            true
        }.getOrDefault(false)

    private fun sendToConduit(
        what: Int,
        largeBody: ByteArray? = null,
        fill: Bundle.() -> Unit,
    ): Boolean {
        val target: Messenger
        val reply: Messenger
        synchronized(lifecycleLock) {
            target = conduit ?: return false
            reply = incoming ?: return false
        }
        return sendMessageWith(target, reply, what, largeBody, fill)
    }

    private fun sendMessageWith(
        target: Messenger,
        reply: Messenger,
        what: Int,
        largeBody: ByteArray? = null,
        fill: Bundle.() -> Unit,
    ): Boolean {
        val crossProcess = !ConduitIpc.isLocalBinder(target)
        var shmem: SharedMemory? = null
        return try {
            val message = Message.obtain(null, what)
            message.replyTo = reply
            val bundle = Bundle().apply(fill)
            if (largeBody != null) {
                shmem = ConduitIpc.writePayload(bundle, largeBody, crossProcess)
            }
            message.data = bundle
            target.send(message)
            true
        } catch (expected: RemoteException) {
            Log.debug(TAG, "conduit IPC send what=$what failed for $appId", expected)
            false
        } finally {
            if (crossProcess) {
                runCatching { shmem?.close() }
            }
        }
    }

    internal fun handleConduitMessage(message: Message): Boolean {
        val data = message.data ?: return true
        when (message.what) {
            ConduitProtocol.MSG_ON_MESSAGE -> onMessageReceived(data)
            ConduitProtocol.MSG_ON_DATA -> onDataReceived(data)
            ConduitProtocol.MSG_ON_STATUS -> onStatusReceived(data)
            ConduitProtocol.MSG_ON_STREAM_OPEN -> onStreamOpen(data)
            ConduitProtocol.MSG_ON_STREAM_CHUNK -> onStreamChunk(data)
            ConduitProtocol.MSG_ON_STREAM_CLOSE -> onStreamClose(data)
        }
        return true
    }

    private fun onMessageReceived(data: Bundle) {
        val path = data.getString(ConduitProtocol.KEY_PATH) ?: return
        val body = ConduitIpc.readPayload(data, WearLinkProtocol.MAX_MESSAGE_BYTES) ?: return
        try {
            listener.onMessage(path, body)
        } catch (ce: CancellationException) {
            throw ce
        } catch (expected: Exception) {
            Log.error(TAG, "listener onMessage failed for $path", expected)
        }
    }

    private fun onDataReceived(data: Bundle) {
        val path = data.getString(ConduitProtocol.KEY_PATH) ?: return
        val body = ConduitIpc.readPayload(data, WearLinkProtocol.MAX_DATA_ITEM_BYTES) ?: return
        try {
            listener.onData(path, body)
        } catch (ce: CancellationException) {
            throw ce
        } catch (expected: Exception) {
            Log.error(TAG, "listener onData failed for $path", expected)
        }
    }

    private fun onStatusReceived(data: Bundle) {
        val mapped =
            mapStatus(
                data.getString(ConduitProtocol.KEY_STATE),
                data.getString(ConduitProtocol.KEY_PEER_LABEL),
                data.getString(ConduitProtocol.KEY_REASON),
            )
        synchronized(lifecycleLock) {
            if (desiredStarted) _state.value = mapped
        }
    }

    private fun onStreamOpen(data: Bundle) {
        val streamId = data.getLong(ConduitProtocol.KEY_STREAM_ID)
        val path = data.getString(ConduitProtocol.KEY_PATH) ?: return
        val totalSize = data.getLong(ConduitProtocol.KEY_TOTAL_SIZE)
        if (totalSize < 0L || totalSize > WearLinkProtocol.MAX_STREAM_BYTES) return
        val header =
            StreamHeader(
                totalSize,
                data.getString(ConduitProtocol.KEY_SHA256) ?: "",
            )
        val sink =
            try {
                listener.onStreamOpen(path, header)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.status(TAG, "listener onStreamOpen failed for $path: ${e.message}")
                null
            } ?: return
        // ConduitHost always receives from the peer starting at offset 0 (no
        // cross-conduit resume), so incoming chunks always begin at byte 0.
        val displaced = synchronized(inboundSinks) { inboundSinks.put(streamId, sink to 0L)?.first }
        if (displaced != null) {
            runCatching { displaced.close(false) }
        }
    }

    private fun onStreamChunk(data: Bundle) {
        val streamId = data.getLong(ConduitProtocol.KEY_STREAM_ID)
        val bytes = ConduitIpc.readPayload(data, WearLinkProtocol.MAX_FRAME_PAYLOAD) ?: return
        val entry = synchronized(inboundSinks) { inboundSinks[streamId] } ?: return
        val (sink, offset) = entry
        try {
            sink.write(bytes, offset)
            synchronized(inboundSinks) {
                if (inboundSinks[streamId]?.first === sink) {
                    inboundSinks[streamId] = sink to offset + bytes.size
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.status(TAG, "inbound stream write failed for id=$streamId: ${e.message}")
            val aborted =
                synchronized(inboundSinks) {
                    if (inboundSinks[streamId]?.first === sink) inboundSinks.remove(streamId)?.first else null
                }
            if (aborted != null) runCatching { aborted.close(false) }
        }
    }

    private fun onStreamClose(data: Bundle) {
        val streamId = data.getLong(ConduitProtocol.KEY_STREAM_ID)
        val verified = data.getBoolean(ConduitProtocol.KEY_VERIFIED)
        val sink = synchronized(inboundSinks) { inboundSinks.remove(streamId)?.first } ?: return
        runCatching { sink.close(verified) }
    }

    companion object {
        private const val TAG = "WearLinkClient"
        private const val DEFAULT_AWAIT_BOUND_MS = 5_000L
        private const val REBIND_BASE_MS = 1_000L
        private const val REBIND_MAX_MS = 30_000L

        internal fun computeRebindDelayMs(attempt: Int): Long {
            val shift = attempt.coerceIn(0, 10)
            return minOf(REBIND_BASE_MS shl shift, REBIND_MAX_MS)
        }

        /** Map a conduit status string onto the shared link-state type. */
        fun mapStatus(
            state: String?,
            peerLabel: String?,
            reason: String?,
        ): WearLinkState =
            when (state) {
                ConduitProtocol.STATUS_CONNECTED -> WearLinkState.Connected(peerLabel ?: "")
                ConduitProtocol.STATUS_CONNECTING -> WearLinkState.Connecting(peerLabel ?: "")
                ConduitProtocol.STATUS_PERMISSION_MISSING -> WearLinkState.PermissionMissing
                ConduitProtocol.STATUS_BLUETOOTH_OFF -> WearLinkState.BluetoothOff
                ConduitProtocol.STATUS_NO_BONDED_PEER -> WearLinkState.NoBondedPeer
                ConduitProtocol.STATUS_NOT_INSTALLED -> WearLinkState.NotInstalled
                ConduitProtocol.STATUS_UNAVAILABLE -> WearLinkState.Unavailable
                ConduitProtocol.STATUS_STOPPED -> WearLinkState.Stopped
                else -> WearLinkState.Failed(reason ?: state ?: "unknown conduit status")
            }
    }
}
