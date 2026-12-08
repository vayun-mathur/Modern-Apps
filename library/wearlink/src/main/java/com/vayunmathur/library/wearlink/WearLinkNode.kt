package com.vayunmathur.library.wearlink

import android.content.Context
import com.vayunmathur.library.log.Log
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Callbacks for one WearLink peer session. All run off the main thread. */
interface WearLinkListener {
    /** Fire-and-forget message (or acked message) from the peer. */
    fun onMessage(path: String, body: ByteArray) {}

    /** Request message; return a response body, or null for no reply. */
    fun onRequest(path: String, body: ByteArray): ByteArray? = null

    /** A complete, hash-verified data item arrived for [path]. */
    fun onData(path: String, body: ByteArray) {}

    /**
     * A stream is opening for [path]. Return the sink to write it into, or
     * null to refuse. [StreamSink.resumeOffset]/[StreamSink.prefix] let a
     * retained partial resume instead of restarting.
     */
    fun onStreamOpen(path: String, header: StreamHeader): StreamSink? = null
}

/** Receiving end of one incoming stream. */
interface StreamSink {
    val resumeOffset: Long get() = 0L

    /** Stream of bytes already held for [resumeOffset] (fed into the hash). */
    fun prefixStream(): java.io.InputStream? = null

    fun write(bytes: ByteArray, offset: Long)

    /** Stream ended; [verified] is the library's size+SHA-256 verdict. */
    fun close(verified: Boolean)
}

/** Random-access byte source for outgoing streams. */
interface StreamSource {
    val size: Long
    val sha256: String
    fun readAt(offset: Long, length: Int): ByteArray
}

class FileStreamSource(private val file: File, override val sha256: String) : StreamSource {
    override val size: Long get() = file.length()

    override fun readAt(offset: Long, length: Int): ByteArray {
        val bytes = ByteArray(length)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            raf.readFully(bytes)
        }
        return bytes
    }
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
class WearLinkNode(
    context: Context,
    private val appId: String,
    private val listener: WearLinkListener,
    val role: WearLinkRole,
    private val transport: WearLinkTransport = AndroidBluetoothTransport(context.applicationContext),
    private val certHashHex: String? = SigningTrust.localCertHashHex(context.applicationContext),
    private val packageName: String = context.applicationContext.packageName,
    parentScope: CoroutineScope? = null,
    private val peerCache: PeerAddressCache? = null,
    private val pingIntervalMillis: Long = DEFAULT_PING_INTERVAL_MS,
    private val staleSessionMillis: Long = DEFAULT_STALE_SESSION_MS,
) {
    companion object {
        private const val TAG = "WearLink"
        private const val STREAM_ACK_WAIT_MS = 5_000L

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

    private val scope = parentScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val instanceId = UUID.randomUUID().toString()
    private val ids = IdGenerator()
    private val reassembler = DataReassembler()
    private val seen = SeenMessageIds()
    private val responses = RequestTracker<CompletableDeferred<ByteArray?>>()
    private val acks = RequestTracker<CompletableDeferred<Boolean>>()
    private val streamAcks = RequestTracker<CompletableDeferred<Long>>()

    private val _state = MutableStateFlow<WearLinkState>(WearLinkState.Stopped)
    val state: StateFlow<WearLinkState> = _state.asStateFlow()
    val isConnected: Boolean get() = activeSession != null

    @Volatile private var activeSession: Session? = null
    @Volatile private var running = false

    // Last link-state line emitted; link logs are state changes only, so a
    // retry loop holding one state never spams logcat.
    @Volatile private var lastLinkLog: String? = null

    private fun logLink(line: String) {
        if (line == lastLinkLog) return
        lastLinkLog = line
        Log.status(TAG, line)
    }
    private var acceptJob: Job? = null
    private var connectJob: Job? = null
    private var keepaliveJob: Job? = null
    private var lastGeneration = 0L
    private val receiving = mutableMapOf<Long, ReceivingStream>()

    private inner class Session(
        val socket: WearLinkSocket,
    ) {
        private val writeLock = Any()

        @Volatile var open = true

        /** Last inbound frame time (monotonic); the watchdog judges life by it. */
        @Volatile var lastInboundNanos: Long = System.nanoTime()

        fun send(frame: WearLinkFrame) {
            synchronized(writeLock) {
                if (!open) throw java.io.IOException("session closed")
                FrameCodec.encode(frame, socket.output)
            }
        }

        fun close() {
            open = false
            runCatching { socket.close() }
        }
    }

    private class ReceivingStream(val sink: StreamSink, val receiver: StreamReceiver)

    fun start() {
        if (running) return
        if (transport is AndroidBluetoothTransport && !transport.hasConnectPermission()) {
            _state.value = WearLinkState.PermissionMissing
            Log.status(TAG, "BLUETOOTH_CONNECT not granted")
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
        logLink(
            "link: role=$role loops started " +
                "(listen=${WearLinkRolePolicy.listens(role)}, dial=${WearLinkRolePolicy.dials(role)})",
        )
        // Fixed roles: the watch only ever listens, the phone only ever dials.
        if (WearLinkRolePolicy.listens(role)) {
            acceptJob = scope.launch { acceptLoop() }
        }
        if (WearLinkRolePolicy.dials(role)) {
            connectJob = scope.launch { connectLoop() }
        }
    }

    fun stop() {
        running = false
        acceptJob?.cancel(); connectJob?.cancel(); keepaliveJob?.cancel()
        activeSession?.close(); activeSession = null
        failPending()
        _state.value = WearLinkState.Stopped
    }

    // -- Sending -------------------------------------------------------------

    /** Fire-and-forget, or acked when [requireAck]. False when not connected. */
    suspend fun sendMessage(path: String, body: ByteArray, requireAck: Boolean = false): Boolean {
        val session = activeSession ?: return false
        if (body.size > WearLinkProtocol.MAX_MESSAGE_BYTES) return false
        val id = ids.next()
        if (requireAck) {
            val deferred = CompletableDeferred<Boolean>()
            acks.register(id, deferred)
            return try {
                session.send(WearLinkFrame(FrameType.MESSAGE, id, path, body))
                withTimeoutOrNull(10_000) { deferred.await() } ?: false
            } catch (expected: Exception) {
                Log.status(TAG, "send $path failed: ${expected.message}"); false
            } finally {
                acks.remove(id)
            }
        }
        return runCatching {
            session.send(WearLinkFrame(FrameType.MESSAGE, id, path, body)); true
        }.getOrDefault(false)
    }

    /** Correlated request/response over MESSAGE/RESPONSE frames. */
    suspend fun request(path: String, body: ByteArray, timeoutMillis: Long = 10_000): ByteArray? {
        val session = activeSession ?: return null
        val id = ids.next()
        val deferred = CompletableDeferred<ByteArray?>()
        responses.register(id, deferred)
        return try {
            session.send(WearLinkFrame(FrameType.MESSAGE, id, path, body))
            withTimeoutOrNull(timeoutMillis) { deferred.await() }
        } catch (expected: Exception) {
            Log.status(TAG, "request $path failed: ${expected.message}"); null
        } finally {
            responses.remove(id)
        }
    }

    /** Publish a path-keyed state document (chunked, generation-ordered). */
    suspend fun putData(path: String, body: ByteArray): Boolean {
        val session = activeSession ?: return false
        if (body.size > WearLinkProtocol.MAX_DATA_ITEM_BYTES) return false
        val generation = synchronized(this) {
            lastGeneration = maxOf(lastGeneration + 1, System.currentTimeMillis())
            lastGeneration
        }
        return runCatching {
            for (frame in DataItemCodec.chunk(path, generation, body)) session.send(frame)
            true
        }.getOrDefault(false)
    }

    /**
     * Stream [source] to [path]. Sends STREAM_OPEN, honours the receiver's
     * STREAM_ACK resume offset, then chunks + STREAM_CLOSE. The preceding
     * per-app offer message (size/hash contract) stays the app's job, as it
     * was over the old channel API.
     */
    suspend fun sendStream(path: String, source: StreamSource): Boolean {
        val session = activeSession ?: return false
        if (source.size > WearLinkProtocol.MAX_STREAM_BYTES) return false
        val transferId = ids.next()
        val header = StreamHeader(source.size, source.sha256)
        val deferred = CompletableDeferred<Long>()
        streamAcks.register(transferId, deferred)
        return try {
            session.send(WearLinkFrame(FrameType.STREAM_OPEN, transferId, path, header.encodeBody()))
            val resume = withTimeoutOrNull(STREAM_ACK_WAIT_MS) { deferred.await() } ?: 0L
            val sender = StreamSender(header, source.size)
            sender.seekTo(resume.coerceIn(0, source.size))
            while (true) {
                val chunk = sender.nextChunk(source::readAt) ?: break
                val offset = sender.nextOffset - chunk.size
                session.send(WearLinkFrame(FrameType.STREAM_CHUNK, transferId, path, chunk))
                // Offset is implicit (sequential delivery), kept in sync by sender state.
                check(offset >= 0)
            }
            session.send(WearLinkFrame(FrameType.STREAM_CLOSE, transferId, path, ByteArray(0)))
            true
        } catch (expected: Exception) {
            Log.status(TAG, "stream $path failed: ${expected.message}"); false
        } finally {
            streamAcks.remove(transferId)
        }
    }

    // -- Connection loops ----------------------------------------------------

    private suspend fun acceptLoop() {
        // Watch role only: one listener, retried with calm backoff. The
        // watch never dials, scans or rotates across devices.
        val backoff = WearLinkBackoff()
        while (running) {
            try {
                val server = transport.listen(WearLinkProtocol.SERVICE_UUID, WearLinkProtocol.SERVICE_NAME)
                logLink("link: role=$role listening on ${WearLinkProtocol.SERVICE_UUID}")
                try {
                    while (running) {
                        val socket = server.accept()
                        backoff.reset()
                        scope.launch { handshakeAndAdopt(socket, isInitiator = false) }
                    }
                } finally {
                    runCatching { server.close() }
                }
            } catch (expected: Exception) {
                Log.status(TAG, "listen/accept failed: ${expected::class.simpleName}: ${expected.message}")
                if (running) delay(backoff.nextDelayMillis())
            }
        }
    }

    private suspend fun connectLoop() {
        // Phone role only: one held connection to the paired watch. The
        // selector admits only SDP-verified bonded devices, so bonded
        // phones, headsets and other watches are never dialled in rotation.
        val backoff = WearLinkBackoff()
        val selector = PairedWatchSelector(transport, peerCache, WearLinkProtocol.SERVICE_UUID)
        while (running) {
            if (activeSession != null) {
                backoff.reset()
                delay(2_000)
                continue
            }
            // Snapshot: the dial loop iterates this while connects block, so
            // it must not alias a live transport-owned list.
            val peers = ArrayList(selector.selectPeers())
            if (peers.isEmpty()) {
                _state.value = WearLinkState.NoBondedPeer
                logLink("link: role=$role no SDP-verified paired watch yet; retrying")
                delay(backoff.nextDelayMillis())
                continue
            }
            logLink("link: role=$role dial candidates=${peers.joinToString { it.label }}")
            var connected = false
            for (peer in peers) {
                if (activeSession != null) break
                _state.value = WearLinkState.Connecting(peer.label)
                runCatching {
                    val socket = transport.connect(peer, WearLinkProtocol.SERVICE_UUID)
                    connected = handshakeAndAdopt(socket, isInitiator = true)
                }.onFailure { Log.status(TAG, "connect ${peer.label} failed: ${it.message}") }
                if (connected) {
                    selector.onConnected(peer)
                    break
                }
                selector.onConnectFailure(peer)
            }
            if (!connected && activeSession == null) {
                _state.value = WearLinkState.Failed("no paired watch runs $appId")
                delay(backoff.nextDelayMillis())
            }
        }
    }

    /** Run the handshake on [socket]; adopt if it wins. Returns adoption. */
    private fun handshakeAndAdopt(socket: WearLinkSocket, isInitiator: Boolean): Boolean {
        if (!WearLinkRolePolicy.acceptsInitiation(role, isInitiator)) {
            Log.status(TAG, "refusing ${if (isInitiator) "dial" else "accept"} in role $role")
            runCatching { socket.close() }
            return false
        }
        val cert = certHashHex ?: run { socket.close(); return false }
        val expectedPeerRole = WearLinkRolePolicy.expectedPeerRole(role)
        return try {
            val session: Session
            if (isInitiator) {
                val nonce = WearLinkHandshake.newNonce()
                val hello = HelloMessage(
                    WearLinkProtocol.PROTOCOL_VERSION, appId, packageName, instanceId,
                    nonce, WearLinkHandshake.token(cert, nonce, appId), role,
                )
                FrameCodec.encode(WearLinkFrame(FrameType.HELLO, 0, "", hello.encode()), socket.output)
                val ackFrame = FrameCodec.decode(socket.input)
                    ?: throw java.io.IOException("eof in handshake")
                val ack = HelloMessage.decode(ackFrame.body)
                    ?: throw java.io.IOException("bad hello ack")
                val combined = nonce + ack.nonce
                when (val result = HandshakeVerifier.verify(ack, appId, cert, combined, expectedPeerRole)) {
                    is HandshakeVerifier.Result.Rejected ->
                        throw java.io.IOException("handshake rejected: ${result.reason}")
                    is HandshakeVerifier.Result.Accepted -> Unit
                }
                session = Session(socket)
            } else {
                val helloFrame = FrameCodec.decode(socket.input)
                    ?: throw java.io.IOException("eof in handshake")
                val hello = HelloMessage.decode(helloFrame.body)
                    ?: throw java.io.IOException("bad hello")
                when (val result = HandshakeVerifier.verify(hello, appId, cert, hello.nonce, expectedPeerRole)) {
                    is HandshakeVerifier.Result.Rejected ->
                        throw java.io.IOException("handshake rejected: ${result.reason}")
                    is HandshakeVerifier.Result.Accepted -> Unit
                }
                val ackNonce = WearLinkHandshake.newNonce()
                val ack = HelloMessage(
                    WearLinkProtocol.PROTOCOL_VERSION, appId, packageName, instanceId,
                    ackNonce,
                    WearLinkHandshake.token(cert, hello.nonce + ackNonce, appId), role,
                )
                FrameCodec.encode(
                    WearLinkFrame(FrameType.HELLO_ACK, 0, "", ack.encode()), socket.output,
                )
                session = Session(socket)
            }
            adopt(session, socket.peerLabel)
        } catch (expected: Exception) {
            Log.status(TAG, "handshake failed: ${expected.message}")
            runCatching { socket.close() }
            false
        }
    }

    @Synchronized
    private fun adopt(session: Session, peerLabel: String): Boolean {
        // One held connection: a second candidate never displaces a live
        // session, so the link cannot flap between socket pairs. A session
        // that has produced no inbound frame for staleSessionMillis is not
        // live, however: its peer is gone (a killed process can leave the
        // RFCOMM stream half-open with no EOF ever arriving), so the newly
        // handshaked session — a peer that just proved itself present —
        // displaces it. Without this the held zombie wedges the link
        // forever: every redial handshakes, is rejected here, and its data
        // is written into a socket this side has already closed.
        val existing = activeSession
        if (existing != null && existing.open) {
            val silentFor = (System.nanoTime() - existing.lastInboundNanos) / 1_000_000
            if (silentFor < staleSessionMillis) {
                session.close()
                return false
            }
            Log.status(TAG, "displacing session silent for ${silentFor}ms")
            existing.close()
        }
        activeSession = session
        _state.value = WearLinkState.Connected(peerLabel)
        logLink("link: role=$role connected to $peerLabel")
        scope.launch { readLoop(session, peerLabel) }
        keepaliveJob?.cancel()
        keepaliveJob = scope.launch { keepaliveLoop(session) }
        return true
    }

    /**
     * PING the peer every [pingIntervalMillis] and reap the session when
     * no inbound frame (PONG or anything else) has arrived for
     * [staleSessionMillis]. Closing the session ends its read loop, which
     * clears the held slot and lets the dial/accept loops re-establish.
     */
    private suspend fun keepaliveLoop(session: Session) {
        while (running && session.open && activeSession === session) {
            delay(pingIntervalMillis)
            if (!running || !session.open || activeSession !== session) return
            val silentFor = (System.nanoTime() - session.lastInboundNanos) / 1_000_000
            if (silentFor >= staleSessionMillis) {
                Log.status(TAG, "session silent for ${silentFor}ms; closing as dead")
                session.close()
                return
            }
            runCatching { session.send(WearLinkFrame(FrameType.PING, ids.next())) }
        }
    }

    private fun readLoop(session: Session, peerLabel: String) {
        try {
            while (running && session.open) {
                val frame = FrameCodec.decode(session.socket.input)
                if (frame == null) {
                    Log.status(TAG, "session ended: peer closed")
                    break
                }
                session.lastInboundNanos = System.nanoTime()
                dispatch(session, frame)
            }
        } catch (expected: Exception) {
            Log.status(TAG, "session ended: ${expected.message}")
        } finally {
            session.close()
            synchronized(this) {
                if (activeSession === session) {
                    activeSession = null
                    if (running) _state.value = WearLinkState.Failed("peer disconnected")
                }
            }
            failPending()
            // Snapshot under the lock, close outside it: sink.close() is
            // listener code and must not run (or reenter) under the lock.
            val orphaned = synchronized(receiving) {
                receiving.values.toList().also { receiving.clear() }
            }
            orphaned.forEach { runCatching { it.sink.close(false) } }
        }
    }

    private fun failPending() {
        responses.failAll().forEach { it.complete(null) }
        acks.failAll().forEach { it.complete(false) }
        streamAcks.failAll().forEach { it.complete(0L) }
    }

    private fun dispatch(session: Session, frame: WearLinkFrame) {
        when (frame.type) {
            FrameType.PING -> runCatching {
                session.send(WearLinkFrame(FrameType.PONG, frame.id))
            }
            FrameType.MESSAGE -> {
                session.send(WearLinkFrame(FrameType.MESSAGE_ACK, frame.id))
                if (!seen.markIfNew(frame.id)) return
                val response = listener.onRequest(frame.path, frame.body)
                if (response != null) {
                    runCatching {
                        session.send(WearLinkFrame(FrameType.RESPONSE, frame.id, frame.path, response))
                    }
                } else {
                    listener.onMessage(frame.path, frame.body)
                }
            }
            FrameType.RESPONSE -> responses.complete(frame.id)?.complete(frame.body)
            FrameType.MESSAGE_ACK -> acks.complete(frame.id)?.complete(true)
            FrameType.DATA -> reassembler.onFrame(frame)?.let { listener.onData(frame.path, it) }
            FrameType.STREAM_OPEN -> onStreamOpen(session, frame)
            FrameType.STREAM_CHUNK -> onStreamChunk(frame)
            FrameType.STREAM_CLOSE -> onStreamClose(frame)
            FrameType.STREAM_ACK -> decodeOffsetBody(frame.body)?.let {
                streamAcks.complete(frame.id)?.complete(it)
            }
            else -> Unit
        }
    }

    private fun onStreamOpen(session: Session, frame: WearLinkFrame) {
        val header = StreamHeader.decodeBody(frame.body) ?: return
        if (header.totalSize > WearLinkProtocol.MAX_STREAM_BYTES) return
        val sink = listener.onStreamOpen(frame.path, header) ?: run {
            runCatching {
                session.send(
                    WearLinkFrame(
                        FrameType.STREAM_ACK, frame.id, frame.path, encodeOffsetBody(0),
                    ),
                )
            }
            return
        }
        val receiver = StreamReceiver(header, sink.resumeOffset, sink.prefixStream())
        synchronized(receiving) { receiving[frame.id] = ReceivingStream(sink, receiver) }
        runCatching {
            session.send(
                WearLinkFrame(
                    FrameType.STREAM_ACK, frame.id, frame.path,
                    encodeOffsetBody(receiver.ackOffset),
                ),
            )
        }
    }

    private fun onStreamChunk(frame: WearLinkFrame) {
        val context = synchronized(receiving) { receiving[frame.id] } ?: return
        val offset = context.receiver.received
        if (context.receiver.onChunk(offset, frame.body)) {
            runCatching { context.sink.write(frame.body, offset) }
        }
    }

    private fun onStreamClose(frame: WearLinkFrame) {
        val context = synchronized(receiving) { receiving.remove(frame.id) } ?: return
        val verified = context.receiver.verifyComplete()
        runCatching { context.sink.close(verified) }
    }
}
