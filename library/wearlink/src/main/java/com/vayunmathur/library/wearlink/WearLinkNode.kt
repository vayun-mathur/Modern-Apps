package com.vayunmathur.library.wearlink

import android.content.Context
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** Callbacks for one WearLink peer session. All run off the main thread. */
interface WearLinkListener {
    /** Fire-and-forget message (or acked message) from the peer. */
    fun onMessage(
        path: String,
        body: ByteArray,
    ) {}

    /** Request message; return a response body, or null for no reply. */
    fun onRequest(
        path: String,
        body: ByteArray,
    ): ByteArray? = null

    /** A complete, hash-verified data item arrived for [path]. */
    fun onData(
        path: String,
        body: ByteArray,
    ) {}

    /**
     * A stream is opening for [path]. Return the sink to write it into, or
     * null to refuse. [StreamSink.resumeOffset]/[StreamSink.prefixStream] let a
     * retained partial resume instead of restarting.
     */
    fun onStreamOpen(
        path: String,
        header: StreamHeader,
    ): StreamSink? = null
}

/**
 * One peer link for one app. The watch role owns the single accept loop and
 * never dials; the phone role owns the single dial loop and never listens,
 * dialling only its SDP-verified paired watch (see [PairedWatchSelector]).
 * The node owns the handshake, framing, data-item reassembly, stream
 * transfers, session liveness and reconnect/backoff: a held session is
 * PINGed on a cadence and reaped when no inbound frame arrives for the
 * stale window, because a peer process killed without closing its socket
 * leaves the RFCOMM stream half-open (no EOF), and an unreaped zombie
 * session would reject every later handshake at adoption and wedge the
 * link while both sides report Connected. A newly handshaked session
 * displaces a held session that has been silent past the same window.
 * Listeners become app-lifecycle-bound:
 * unlike the old GMS WearableListenerService, nothing wakes a dead process
 * when a message arrives — sync resumes on next start() and state documents
 * are republished then. That is the honest cost of dropping Play services.
 */
class WearLinkNode internal constructor(
    private val appId: String,
    private val listener: WearLinkListener,
    val role: WearLinkRole,
    private val transport: WearLinkTransport,
    private val certHashHex: String?,
    private val packageName: String,
    parentScope: CoroutineScope? = null,
    private val peerCache: PeerAddressCache? = null,
    private val timings: WearLinkTimings = WearLinkTimings(),
    private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    pingIntervalMillis: Long? = null,
    staleSessionMillis: Long? = null,
) {
    constructor(
        context: Context,
        appId: String,
        listener: WearLinkListener,
        role: WearLinkRole,
        transport: WearLinkTransport = AndroidBluetoothTransport(context.applicationContext),
        certHashHex: String? = SigningTrust.localCertHashHex(context.applicationContext),
        packageName: String = context.applicationContext.packageName,
        parentScope: CoroutineScope? = null,
        peerCache: PeerAddressCache? = null,
        timings: WearLinkTimings = WearLinkTimings(),
        pingIntervalMillis: Long? = null,
        staleSessionMillis: Long? = null,
    ) : this(
        appId = appId,
        listener = listener,
        role = role,
        transport = transport,
        certHashHex = certHashHex,
        packageName = packageName,
        parentScope = parentScope,
        peerCache = peerCache,
        timings = timings,
        pingIntervalMillis = pingIntervalMillis,
        staleSessionMillis = staleSessionMillis,
    )

    companion object {
        private const val TAG = "WearLink"
        internal const val STREAM_REFUSED_OFFSET = -1L

        /** Keepalive cadence for a held session; see [staleSessionMillis]. */
        const val DEFAULT_PING_INTERVAL_MS = 10_000L

        /**
         * A held session with no inbound frame for this long is dead even
         * when its socket never EOFs (a killed peer process can leave an
         * RFCOMM stream half-open indefinitely): the watchdog closes it so
         * the slot frees and the peer's next dial can be adopted.
         */
        const val DEFAULT_STALE_SESSION_MS = 35_000L

        /** Runtime permissions the hosting activity must grant before start. */
        val REQUIRED_PERMISSIONS = arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT)
    }

    private val effectiveTimings: WearLinkTimings =
        if (pingIntervalMillis == null && staleSessionMillis == null) {
            timings.copy(
                keepaliveIntervalMillis = timings.keepaliveIntervalMillis.coerceAtLeast(1L),
                keepaliveTimeoutMillis = timings.keepaliveTimeoutMillis.coerceAtLeast(1L),
            )
        } else {
            val ping = (pingIntervalMillis ?: timings.keepaliveIntervalMillis).coerceAtLeast(1L)
            val stale = staleSessionMillis ?: (ping + timings.keepaliveTimeoutMillis)
            timings.copy(
                keepaliveIntervalMillis = ping,
                keepaliveTimeoutMillis = (stale - ping).coerceAtLeast(100L),
            )
        }
    private val effectiveStaleSessionMillis: Long =
        staleSessionMillis ?: (effectiveTimings.keepaliveIntervalMillis + effectiveTimings.keepaliveTimeoutMillis)

    private val scope = parentScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val instanceId = UUID.randomUUID().toString()
    private val ids = IdGenerator()
    private val reassembler = DataReassembler()
    private val seen = SeenMessageIds()
    private val seenHelloNonces = SeenNonces()
    private val lifecycleLock = Any()

    private val _state = MutableStateFlow<WearLinkState>(WearLinkState.Stopped)
    val state: StateFlow<WearLinkState> = _state.asStateFlow()
    val isConnected: Boolean get() = activeSession != null

    @Volatile
    private var activeSession: Session? = null

    @Volatile
    private var running = false

    @Volatile
    private var runGeneration = 0L

    @Volatile
    private var lastLinkLog: String? = null

    private var runJob: Job? = null
    private var runScope: CoroutineScope? = null
    private var acceptJob: Job? = null
    private var connectJob: Job? = null
    private var activeServer: WearLinkServerSocket? = null
    private val handshakingSockets = mutableSetOf<WearLinkSocket>()
    private var lastPeerInstanceId: String? = null
    private var lastGeneration = 0L

    private fun nowMillis(): Long = clockMillis()

    private fun isRunCurrent(gen: Long): Boolean = running && runGeneration == gen

    private fun logStatus(message: String) {
        runCatching { Log.status(TAG, message) }
    }

    private fun logLink(line: String) {
        if (line == lastLinkLog) return
        lastLinkLog = line
        logStatus(line)
    }

    private fun updateStateIfRunning(
        newState: WearLinkState,
        gen: Long,
    ) {
        synchronized(lifecycleLock) {
            if (running && runGeneration == gen) _state.value = newState
        }
    }

    private inner class Session(
        val socket: WearLinkSocket,
        val connectedAtMillis: Long = nowMillis(),
    ) {
        private val writeLock = Any()
        val responses = RequestTracker<CompletableDeferred<ByteArray?>>()
        val acks = RequestTracker<CompletableDeferred<Boolean>>()
        val streamAcks = RequestTracker<CompletableDeferred<Long>>()
        val receiving = mutableMapOf<Long, ReceivingStream>()
        val closed = CompletableDeferred<Unit>()
        val activityCount = AtomicLong(0L)
        val activityFlow = MutableStateFlow(0L)

        @Volatile
        var open = true

        @Volatile
        var lastActivityMillis: Long = connectedAtMillis

        @Volatile
        var keepaliveJob: Job? = null

        fun recordActivity() {
            lastActivityMillis = nowMillis()
            val seq = activityCount.incrementAndGet()
            activityFlow.value = seq
        }

        fun send(frame: WearLinkFrame) {
            synchronized(writeLock) {
                if (!open) throw IOException("session closed")
                try {
                    FrameCodec.encode(frame, socket.output)
                } catch (e: IOException) {
                    close()
                    throw e
                }
            }
        }

        fun failPending() {
            responses.failAll().forEach { it.complete(null) }
            acks.failAll().forEach { it.complete(false) }
            streamAcks.failAll().forEach { it.complete(STREAM_REFUSED_OFFSET) }
        }

        fun closeOrphanedStreams() {
            val orphaned =
                synchronized(receiving) {
                    receiving.values.toList().also { receiving.clear() }
                }
            orphaned.forEach { runCatching { it.sink.close(false) } }
        }

        fun close() {
            open = false
            keepaliveJob?.cancel()
            runCatching { socket.close() }
            failPending()
            closed.complete(Unit)
        }
    }

    private class ReceivingStream(
        val sink: StreamSink,
        val receiver: StreamReceiver,
    )

    fun start() {
        synchronized(lifecycleLock) {
            if (running) return
            if (transport is AndroidBluetoothTransport && !transport.hasConnectPermission()) {
                _state.value = WearLinkState.PermissionMissing
                logStatus("BLUETOOTH_CONNECT not granted")
                return
            }
            if (!transport.isAvailable()) {
                _state.value = WearLinkState.BluetoothOff
                return
            }
            if (certHashHex == null) {
                _state.value = WearLinkState.Failed("signing certificate unavailable")
                return
            }
            running = true
            val gen = ++runGeneration
            val job = SupervisorJob(scope.coroutineContext[Job])
            val activeRunScope = CoroutineScope(scope.coroutineContext + job)
            runJob = job
            runScope = activeRunScope
            logLink(
                "link: role=$role loops started " +
                    "(listen=${WearLinkRolePolicy.listens(role)}, dial=${WearLinkRolePolicy.dials(role)})",
            )
            if (WearLinkRolePolicy.listens(role)) {
                acceptJob = activeRunScope.launch(Dispatchers.IO) { acceptLoop(gen) }
            }
            if (WearLinkRolePolicy.dials(role)) {
                connectJob = activeRunScope.launch(Dispatchers.IO) { connectLoop(gen) }
            }
        }
    }

    fun stop() {
        val serverToClose: WearLinkServerSocket?
        val socketsToClose: List<WearLinkSocket>
        val sessionToClose: Session?
        val jobToCancel: Job?
        synchronized(lifecycleLock) {
            running = false
            runGeneration++
            serverToClose = activeServer
            activeServer = null
            socketsToClose = handshakingSockets.toList()
            handshakingSockets.clear()
            sessionToClose = activeSession
            activeSession = null
            jobToCancel = runJob
            runJob = null
            runScope = null
            acceptJob = null
            connectJob = null
            _state.value = WearLinkState.Stopped
        }
        jobToCancel?.cancel()
        runCatching { serverToClose?.close() }
        socketsToClose.forEach { runCatching { it.close() } }
        sessionToClose?.close()
        sessionToClose?.closeOrphanedStreams()
    }

    // -- Sending -------------------------------------------------------------

    /** Fire-and-forget, or acked when [requireAck]. False when not connected. */
    suspend fun sendMessage(
        path: String,
        body: ByteArray,
        requireAck: Boolean = false,
    ): Boolean {
        val session = activeSession ?: return false
        if (body.size > WearLinkProtocol.MAX_MESSAGE_BYTES) return false
        val id = ids.next()
        if (requireAck) {
            val deferred = CompletableDeferred<Boolean>()
            session.acks.register(id, deferred)
            return try {
                withContext(Dispatchers.IO) {
                    session.send(WearLinkFrame(FrameType.MESSAGE, id, path, body))
                }
                withTimeoutOrNull(10_000) { deferred.await() } ?: false
            } catch (ce: CancellationException) {
                throw ce
            } catch (expected: Exception) {
                logStatus("send $path failed: ${expected.message}")
                false
            } finally {
                session.acks.remove(id)
            }
        }
        return try {
            withContext(Dispatchers.IO) {
                session.send(WearLinkFrame(FrameType.MESSAGE, id, path, body))
            }
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (expected: Exception) {
            logStatus("send $path failed: ${expected.message}")
            false
        }
    }

    /** Correlated request/response over MESSAGE/RESPONSE frames. */
    suspend fun request(
        path: String,
        body: ByteArray,
        timeoutMillis: Long = 10_000,
    ): ByteArray? {
        val session = activeSession ?: return null
        if (body.size > WearLinkProtocol.MAX_MESSAGE_BYTES) return null
        val id = ids.next()
        val deferred = CompletableDeferred<ByteArray?>()
        session.responses.register(id, deferred)
        return try {
            withContext(Dispatchers.IO) {
                session.send(WearLinkFrame(FrameType.MESSAGE, id, path, body))
            }
            withTimeoutOrNull(timeoutMillis) { deferred.await() }
        } catch (ce: CancellationException) {
            throw ce
        } catch (expected: Exception) {
            logStatus("request $path failed: ${expected.message}")
            null
        } finally {
            session.responses.remove(id)
        }
    }

    /** Publish a path-keyed state document (chunked, generation-ordered). */
    suspend fun putData(
        path: String,
        body: ByteArray,
    ): Boolean {
        val session = activeSession ?: return false
        if (body.size > WearLinkProtocol.MAX_DATA_ITEM_BYTES) return false
        val generation =
            synchronized(this) {
                lastGeneration = maxOf(lastGeneration + 1, System.currentTimeMillis())
                lastGeneration
            }
        return try {
            withContext(Dispatchers.IO) {
                for (frame in DataItemCodec.chunk(path, generation, body)) {
                    ensureActive()
                    session.send(frame)
                }
            }
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (expected: Exception) {
            logStatus("putData $path failed: ${expected.message}")
            false
        }
    }

    /**
     * Stream [source] to [path]. Sends STREAM_OPEN, honours the receiver's
     * STREAM_ACK resume offset, then chunks + STREAM_CLOSE.
     */
    suspend fun sendStream(
        path: String,
        source: StreamSource,
    ): Boolean {
        val session = activeSession ?: return false
        if (source.size < 0 || source.size > WearLinkProtocol.MAX_STREAM_BYTES) return false
        val transferId = ids.next()
        val header = StreamHeader(source.size, source.sha256)
        val deferred = CompletableDeferred<Long>()
        session.streamAcks.register(transferId, deferred)
        return try {
            withContext(Dispatchers.IO) {
                session.send(WearLinkFrame(FrameType.STREAM_OPEN, transferId, path, header.encodeBody()))
            }
            val resume = withTimeoutOrNull(timings.streamAckWaitMillis) { deferred.await() }
            if (resume == null || resume !in 0L..source.size) {
                logStatus("stream $path refused or ack timed out (resume=$resume)")
                return false
            }
            withContext(Dispatchers.IO) {
                val sender = StreamSender(header, source.size)
                sender.seekTo(resume)
                while (true) {
                    ensureActive()
                    val chunk = sender.nextChunk(source::readAt) ?: break
                    val offset = sender.nextOffset - chunk.size
                    session.send(WearLinkFrame(FrameType.STREAM_CHUNK, transferId, path, chunk))
                    check(offset >= 0)
                }
                session.send(WearLinkFrame(FrameType.STREAM_CLOSE, transferId, path, ByteArray(0)))
            }
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (expected: Exception) {
            logStatus("stream $path failed: ${expected.message}")
            false
        } finally {
            session.streamAcks.remove(transferId)
        }
    }

    // -- Connection loops ----------------------------------------------------

    private suspend fun acceptLoop(gen: Long) {
        val backoff = WearLinkBackoff(timings.backoffBaseMillis, timings.backoffMaxMillis)
        while (isRunCurrent(gen)) {
            try {
                if (transport is AndroidBluetoothTransport && !transport.hasConnectPermission()) {
                    updateStateIfRunning(WearLinkState.PermissionMissing, gen)
                    delay(backoff.nextDelayMillis())
                    continue
                }
                if (!transport.isAvailable()) {
                    updateStateIfRunning(WearLinkState.BluetoothOff, gen)
                    delay(backoff.nextDelayMillis())
                    continue
                }
                val server =
                    withContext(Dispatchers.IO) {
                        val created = transport.listen(WearLinkProtocol.SERVICE_UUID, WearLinkProtocol.SERVICE_NAME)
                        synchronized(lifecycleLock) {
                            if (!isRunCurrent(gen)) {
                                runCatching { created.close() }
                                null
                            } else {
                                activeServer = created
                                created
                            }
                        }
                    } ?: return
                logLink("link: role=$role listening on ${WearLinkProtocol.SERVICE_UUID}")
                try {
                    while (isRunCurrent(gen)) {
                        val socket =
                            withContext(Dispatchers.IO) {
                                val accepted = server.accept()
                                if (!isRunCurrent(gen)) {
                                    runCatching { accepted.close() }
                                    null
                                } else {
                                    accepted
                                }
                            } ?: break
                        backoff.reset()
                        val targetScope =
                            synchronized(lifecycleLock) {
                                if (isRunCurrent(gen)) runScope else null
                            }
                        if (targetScope != null) {
                            targetScope.launch(Dispatchers.IO) {
                                handshakeAndAdopt(socket, isInitiator = false, gen = gen)
                            }
                        } else {
                            runCatching { socket.close() }
                        }
                    }
                } finally {
                    synchronized(lifecycleLock) {
                        if (activeServer === server) activeServer = null
                    }
                    runCatching { server.close() }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (expected: Exception) {
                logStatus("listen/accept failed: ${expected::class.simpleName}: ${expected.message}")
                if (isRunCurrent(gen)) delay(backoff.nextDelayMillis())
            }
        }
    }

    private suspend fun connectLoop(gen: Long) {
        val backoff = WearLinkBackoff(timings.backoffBaseMillis, timings.backoffMaxMillis)
        val selector = PairedWatchSelector(transport, peerCache, WearLinkProtocol.SERVICE_UUID)
        while (isRunCurrent(gen)) {
            try {
                val current = activeSession
                if (current != null && current.open) {
                    awaitSessionAndBackoff(current, backoff, gen)
                    continue
                }
                if (transport is AndroidBluetoothTransport && !transport.hasConnectPermission()) {
                    updateStateIfRunning(WearLinkState.PermissionMissing, gen)
                    delay(backoff.nextDelayMillis())
                    continue
                }
                if (!transport.isAvailable()) {
                    updateStateIfRunning(WearLinkState.BluetoothOff, gen)
                    delay(backoff.nextDelayMillis())
                    continue
                }
                val peers = ArrayList(withContext(Dispatchers.IO) { selector.selectPeers() })
                if (!isRunCurrent(gen)) break
                if (peers.isEmpty()) {
                    updateStateIfRunning(WearLinkState.NoBondedPeer, gen)
                    logLink("link: role=$role no SDP-verified paired watch yet; retrying")
                    delay(backoff.nextDelayMillis())
                    continue
                }
                logLink("link: role=$role dial candidates=${peers.joinToString { it.label }}")
                var adopted: Session? = null
                for (peer in peers) {
                    if (!isRunCurrent(gen) || activeSession != null) break
                    updateStateIfRunning(WearLinkState.Connecting(peer.label), gen)
                    val socket =
                        try {
                            withContext(Dispatchers.IO) {
                                val connected = transport.connect(peer, WearLinkProtocol.SERVICE_UUID)
                                if (!isRunCurrent(gen)) {
                                    runCatching { connected.close() }
                                    null
                                } else {
                                    connected
                                }
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (expected: Exception) {
                            logStatus("connect ${peer.label} failed: ${expected.message}")
                            null
                        }
                    if (socket != null) {
                        if (!isRunCurrent(gen)) {
                            runCatching { socket.close() }
                            break
                        }
                        adopted = handshakeAndAdopt(socket, isInitiator = true, gen = gen)
                    }
                    if (adopted != null) {
                        selector.onConnected(peer)
                        break
                    }
                    if (isRunCurrent(gen)) selector.onConnectFailure(peer)
                }
                if (!isRunCurrent(gen)) break
                if (adopted != null) {
                    awaitSessionAndBackoff(adopted, backoff, gen)
                } else if (activeSession == null) {
                    updateStateIfRunning(WearLinkState.Failed("no paired watch runs $appId"), gen)
                    delay(backoff.nextDelayMillis())
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (expected: Exception) {
                logStatus("connect loop error: ${expected::class.simpleName}: ${expected.message}")
                if (isRunCurrent(gen)) delay(backoff.nextDelayMillis())
            }
        }
    }

    private suspend fun awaitSessionAndBackoff(
        session: Session,
        backoff: WearLinkBackoff,
        gen: Long,
    ) {
        while (isRunCurrent(gen) && session.open) {
            val aliveFor = nowMillis() - session.connectedAtMillis
            if (aliveFor >= timings.shortSessionMillis) {
                backoff.reset()
                session.closed.await()
                break
            }
            withTimeoutOrNull(timings.shortSessionMillis - aliveFor) {
                session.closed.await()
            }
        }
        val lasted = nowMillis() - session.connectedAtMillis
        if (lasted >= timings.shortSessionMillis) {
            backoff.reset()
        } else if (isRunCurrent(gen)) {
            delay(backoff.nextDelayMillis())
        }
    }

    /** Run the 3-way handshake on [socket] under a watchdog; adopt if it wins. */
    private suspend fun handshakeAndAdopt(
        socket: WearLinkSocket,
        isInitiator: Boolean,
        gen: Long,
    ): Session? {
        if (!WearLinkRolePolicy.acceptsInitiation(role, isInitiator)) {
            logStatus("refusing ${if (isInitiator) "dial" else "accept"} in role $role")
            runCatching { socket.close() }
            return null
        }
        val cert =
            certHashHex ?: run {
                runCatching { socket.close() }
                return null
            }
        val activeRunScope =
            synchronized(lifecycleLock) {
                if (!isRunCurrent(gen)) {
                    runCatching { socket.close() }
                    return null
                }
                val currentScope =
                    runScope ?: run {
                        runCatching { socket.close() }
                        return null
                    }
                handshakingSockets.add(socket)
                currentScope
            }
        val watchdog =
            activeRunScope.launch {
                delay(timings.handshakeTimeoutMillis)
                logStatus("handshake timed out after ${timings.handshakeTimeoutMillis}ms")
                runCatching { socket.close() }
            }
        return try {
            val peerHello =
                if (isInitiator) {
                    HandshakeExchange.performInitiator(socket, appId, packageName, instanceId, role, cert)
                } else {
                    HandshakeExchange.performAcceptor(
                        socket = socket,
                        appId = appId,
                        packageName = packageName,
                        instanceId = instanceId,
                        role = role,
                        cert = cert,
                        seenHelloNonces = seenHelloNonces,
                        reconcileBeforeAck = { reconcileExistingSession(gen) },
                        isRunning = { isRunCurrent(gen) },
                    )
                }
            watchdog.cancel()
            val session = Session(socket)
            if (adopt(session, socket.peerLabel, peerHello.instanceId, gen)) session else null
        } catch (ce: CancellationException) {
            runCatching { socket.close() }
            throw ce
        } catch (expected: Exception) {
            logStatus("handshake failed: ${expected.message}")
            runCatching { socket.close() }
            null
        } finally {
            watchdog.cancel()
            synchronized(lifecycleLock) { handshakingSockets.remove(socket) }
        }
    }

    /**
     * Probe any open [activeSession] before sending `HELLO_ACK`. Returns true
     * if the incoming handshake may proceed (no live session or stale session
     * closed), false if the existing session answered and remains live.
     */
    private suspend fun reconcileExistingSession(gen: Long): Boolean {
        if (!isRunCurrent(gen)) return false
        val existing = activeSession ?: return true
        if (!existing.open) return true
        val seqBefore = existing.activityCount.get()
        val activeRunScope =
            synchronized(lifecycleLock) {
                if (isRunCurrent(gen)) runScope else null
            } ?: return false
        val sendJob =
            activeRunScope.launch(Dispatchers.IO) {
                runCatching { existing.send(WearLinkFrame(FrameType.PING, ids.next())) }
            }
        try {
            val answered =
                withTimeoutOrNull(effectiveTimings.reconcileTimeoutMillis) {
                    existing.activityFlow.first { it != seqBefore || !existing.open || !isRunCurrent(gen) }
                    existing.activityCount.get() != seqBefore
                } == true
            if (!isRunCurrent(gen)) return false
            if (answered || existing.activityCount.get() != seqBefore) {
                return false
            }
            logStatus("closing stale active session before accepting new peer")
            existing.close()
            return true
        } finally {
            sendJob.cancel()
        }
    }

    private fun adopt(
        session: Session,
        peerLabel: String,
        peerInstanceId: String,
        gen: Long,
    ): Boolean {
        val activeRunScope: CoroutineScope
        val displaced: Session?
        val peerProcessChanged: Boolean
        synchronized(lifecycleLock) {
            if (!isRunCurrent(gen)) {
                session.close()
                return false
            }
            val existing = activeSession
            if (existing != null && existing.open) {
                val silentFor = nowMillis() - existing.lastActivityMillis
                if (silentFor < effectiveStaleSessionMillis) {
                    session.close()
                    return false
                }
                logStatus("displacing session silent for ${silentFor}ms")
                displaced = existing
            } else {
                displaced = null
            }
            activeRunScope =
                runScope ?: run {
                    session.close()
                    return false
                }
            peerProcessChanged =
                peerInstanceId.isNotEmpty() &&
                    lastPeerInstanceId != null &&
                    lastPeerInstanceId != peerInstanceId
            if (peerInstanceId.isNotEmpty()) {
                lastPeerInstanceId = peerInstanceId
            }
            activeSession = session
            _state.value = WearLinkState.Connected(peerLabel)
            logLink("link: role=$role connected to $peerLabel")
        }
        if (peerProcessChanged) {
            reassembler.reset()
        } else {
            reassembler.clearPending()
        }
        displaced?.close()
        session.keepaliveJob = activeRunScope.launch { keepaliveLoop(session, gen) }
        activeRunScope.launch(Dispatchers.IO) { readLoop(session, gen) }
        return true
    }

    private suspend fun keepaliveLoop(
        session: Session,
        gen: Long,
    ) {
        while (isRunCurrent(gen) && session.open) {
            val idleMillis = nowMillis() - session.lastActivityMillis
            val remaining = effectiveTimings.keepaliveIntervalMillis - idleMillis
            if (remaining > 0L) {
                delay(remaining)
                continue
            }
            if (!isRunCurrent(gen) || !session.open) break
            val seqBeforePing = session.activityCount.get()
            try {
                coroutineScope {
                    val watchdog =
                        launch {
                            val answered =
                                withTimeoutOrNull(effectiveTimings.keepaliveTimeoutMillis) {
                                    session.activityFlow.first { it != seqBeforePing }
                                    true
                                } == true
                            if (!answered && session.open && session.activityCount.get() == seqBeforePing) {
                                logStatus("keepalive timeout: no peer activity")
                                session.close()
                            }
                        }
                    withContext(Dispatchers.IO) {
                        session.send(WearLinkFrame(FrameType.PING, ids.next()))
                    }
                    watchdog.join()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (expected: Exception) {
                logStatus("keepalive ping failed: ${expected.message}")
                session.close()
                break
            }
        }
    }

    private fun readLoop(
        session: Session,
        gen: Long,
    ) {
        try {
            while (isRunCurrent(gen) && session.open) {
                val frame = FrameCodec.decode(session.socket.input)
                if (frame == null) {
                    logStatus("session ended: peer closed")
                    break
                }
                if (!isRunCurrent(gen) || !session.open) break
                session.recordActivity()
                dispatch(session, frame)
            }
        } catch (expected: Exception) {
            logStatus("session ended: ${expected.message}")
        } finally {
            session.close()
            synchronized(lifecycleLock) {
                if (activeSession === session) {
                    activeSession = null
                    if (isRunCurrent(gen)) _state.value = WearLinkState.Failed("peer disconnected")
                }
            }
            session.closeOrphanedStreams()
        }
    }

    private fun dispatch(
        session: Session,
        frame: WearLinkFrame,
    ) {
        when (frame.type) {
            FrameType.PING ->
                runCatching {
                    session.send(WearLinkFrame(FrameType.PONG, frame.id))
                }
            FrameType.PONG -> Unit
            FrameType.MESSAGE -> {
                session.send(WearLinkFrame(FrameType.MESSAGE_ACK, frame.id))
                if (!seen.markIfNew(frame.id)) return
                val response =
                    try {
                        listener.onRequest(frame.path, frame.body)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (expected: Exception) {
                        logStatus("listener onRequest failed for ${frame.path}: ${expected.message}")
                        null
                    }
                if (response != null) {
                    runCatching {
                        session.send(WearLinkFrame(FrameType.RESPONSE, frame.id, frame.path, response))
                    }
                } else {
                    try {
                        listener.onMessage(frame.path, frame.body)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (expected: Exception) {
                        logStatus("listener onMessage failed for ${frame.path}: ${expected.message}")
                    }
                }
            }
            FrameType.RESPONSE -> session.responses.complete(frame.id)?.complete(frame.body)
            FrameType.MESSAGE_ACK -> session.acks.complete(frame.id)?.complete(true)
            FrameType.DATA ->
                reassembler.onFrame(frame)?.let { payload ->
                    try {
                        listener.onData(frame.path, payload)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (expected: Exception) {
                        logStatus("listener onData failed for ${frame.path}: ${expected.message}")
                    }
                }
            FrameType.STREAM_OPEN -> onStreamOpen(session, frame)
            FrameType.STREAM_CHUNK -> onStreamChunk(session, frame)
            FrameType.STREAM_CLOSE -> onStreamClose(session, frame)
            FrameType.STREAM_ACK ->
                decodeOffsetBody(frame.body)?.let {
                    session.streamAcks.complete(frame.id)?.complete(it)
                }
            else -> Unit
        }
    }

    private fun sendStreamRefusal(
        session: Session,
        frame: WearLinkFrame,
    ) {
        runCatching {
            session.send(
                WearLinkFrame(
                    FrameType.STREAM_ACK,
                    frame.id,
                    frame.path,
                    encodeOffsetBody(STREAM_REFUSED_OFFSET),
                ),
            )
        }
    }

    private fun onStreamOpen(
        session: Session,
        frame: WearLinkFrame,
    ) {
        val header = StreamHeader.decodeBody(frame.body)
        if (header == null || header.totalSize < 0 || header.totalSize > WearLinkProtocol.MAX_STREAM_BYTES) {
            sendStreamRefusal(session, frame)
            return
        }
        val sink =
            try {
                listener.onStreamOpen(frame.path, header)
            } catch (ce: CancellationException) {
                throw ce
            } catch (expected: Exception) {
                logStatus("listener onStreamOpen failed for ${frame.path}: ${expected.message}")
                null
            } ?: run {
                sendStreamRefusal(session, frame)
                return
            }
        val receiver =
            runCatching {
                StreamReceiver(header, sink.resumeOffset, sink.prefixStream())
            }.getOrElse { expected ->
                logStatus("stream open rejected for ${frame.path}: ${expected.message}")
                runCatching { sink.close(false) }
                sendStreamRefusal(session, frame)
                return
            }
        val displaced =
            synchronized(session.receiving) {
                session.receiving.put(frame.id, ReceivingStream(sink, receiver))
            }
        if (displaced != null) {
            runCatching { displaced.sink.close(false) }
        }
        runCatching {
            session.send(
                WearLinkFrame(
                    FrameType.STREAM_ACK,
                    frame.id,
                    frame.path,
                    encodeOffsetBody(receiver.ackOffset),
                ),
            )
        }
    }

    private fun onStreamChunk(
        session: Session,
        frame: WearLinkFrame,
    ) {
        val context = synchronized(session.receiving) { session.receiving[frame.id] } ?: return
        val offset = context.receiver.received
        if (!context.receiver.onChunk(offset, frame.body)) {
            val aborted =
                synchronized(session.receiving) {
                    if (session.receiving[frame.id] === context) session.receiving.remove(frame.id) else null
                }
            if (aborted != null) runCatching { aborted.sink.close(false) }
            return
        }
        try {
            context.sink.write(frame.body, offset)
        } catch (expected: Exception) {
            logStatus("stream write failed for ${frame.path}: ${expected.message}")
            val aborted =
                synchronized(session.receiving) {
                    if (session.receiving[frame.id] === context) session.receiving.remove(frame.id) else null
                }
            if (aborted != null) runCatching { aborted.sink.close(false) }
        }
    }

    private fun onStreamClose(
        session: Session,
        frame: WearLinkFrame,
    ) {
        val context = synchronized(session.receiving) { session.receiving.remove(frame.id) } ?: return
        val verified = context.receiver.verifyComplete()
        runCatching { context.sink.close(verified) }
    }
}
