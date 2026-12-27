package com.vayunmathur.sdk.controller

import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "ControllerClient"

/** JVM Base64, so the pairing path round-trips in a plain JVM test. */
private object ClientBase64 {
    fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun decode(text: String): ByteArray? = runCatching { Base64.getDecoder().decode(text) }.getOrNull()
}

/** Where a phone stands in the join flow. */
enum class ClientState {
    IDLE,
    CONNECTING,

    /** Waiting for the user to type the six digits the TV is showing. */
    AWAITING_CODE,
    PAIRED,
    JOINED,
    FAILED,
}

/**
 * The phone side of the controller protocol: connect, pair, join, and emit input at
 * [ControllerContract.INPUT_HZ].
 *
 * The secret is generated here and sealed to the TV's bundle with the caller's [sealToBundle];
 * the SDK never touches PQC itself, so the native library stays in `:library:e2ee-p2p`. Device
 * keys persist through [loadDeviceKey]/[saveDeviceKey] keyed by host id.
 */
class ControllerClient(
    private val senderId: String,
    private val senderName: String,
    private val sealToBundle: (bundle: ByteArray, secret: ByteArray) -> ByteArray?,
    private val loadDeviceKey: (hostId: String) -> ByteArray?,
    private val saveDeviceKey: (hostId: String, key: ByteArray) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(ClientState.IDLE)
    val state: StateFlow<ClientState> = _state.asStateFlow()

    private val _lobby = MutableStateFlow(LobbyState())

    /** The latest lobby snapshot the TV broadcast. Replaces wholesale. */
    val lobby: StateFlow<LobbyState> = _lobby.asStateFlow()

    private val _latencyMs = MutableStateFlow<Int?>(null)

    /** Last measured ping round-trip latency in milliseconds, or null before the first probe. */
    val latencyMs: StateFlow<Int?> = _latencyMs.asStateFlow()

    @Volatile
    private var lastPingSentMs: Long = 0L

    @Volatile
    private var socket: ControllerSocket? = null
    private val seq = AtomicLong(0L)

    @Volatile
    private var outboundInputs: Channel<ControllerInputFrame>? = null

    /**
     * Connect to [host] and run the handshake. Returns the state the attempt ended in: PAIRED
     * when the code path is needed (the caller then calls [proveCode]), JOINED for a remembered
     * device, FAILED otherwise.
     */
    fun connect(host: ControllerHostInfo) {
        scope.launch { runHandshake(host) }
    }

    /** Prove the six digits on the TV screen. Only valid in [ClientState.AWAITING_CODE]. */
    fun proveCode(code: String) {
        scope.launch { runCodeProof(code) }
    }

    /** Take a seat. Only valid once paired. */
    fun join(
        displayName: String,
        avatarConfigJson: String? = null,
    ) {
        scope.launch {
            val socket = socket ?: return@launch
            socket.send(ControllerJoin(displayName, avatarConfigJson))
            val joined = socket.receive()
            // The TV answers a JOIN by broadcasting the lobby; anything else is a refusal.
            val lobbyMsg = joined?.message as? ControllerLobby
            if (lobbyMsg != null) {
                _lobby.value = lobbyMsg.lobby
                val channel =
                    Channel<ControllerInputFrame>(
                        capacity = INPUT_QUEUE_CAPACITY,
                        onBufferOverflow = BufferOverflow.DROP_OLDEST,
                    )
                outboundInputs = channel
                _state.value = ClientState.JOINED
                runLoop(socket, channel)
            } else {
                _state.value = ClientState.FAILED
                disconnect()
            }
        }
    }

    /** One input sample, with the next sequence number. Drops when not joined. */
    fun sendInput(
        buttons: Long = 0L,
        axes: List<Float> = List(AXIS_COUNT) { 0f },
        hatX: Int = 0,
        hatY: Int = 0,
        touchX: Float? = null,
        touchY: Float? = null,
    ) {
        if (_state.value != ClientState.JOINED) return
        val channel = outboundInputs ?: return
        val input =
            ControllerInput(
                playerId = senderId,
                seq = seq.incrementAndGet(),
                buttons = buttons,
                axes = axes,
                hatX = hatX,
                hatY = hatY,
                touchX = touchX,
                touchY = touchY,
                clientTimestampMs = android.os.SystemClock.uptimeMillis(),
            )
        channel.trySend(ControllerInputFrame(input))
    }

    fun leave() {
        scope.launch {
            socket?.send(ControllerLeave())
            disconnect()
        }
    }

    private fun disconnect() {
        outboundInputs?.close()
        outboundInputs = null
        lastPingSentMs = 0L
        _latencyMs.value = null
        runCatching { socket?.close() }
        socket = null
        _state.value = ClientState.IDLE
    }

    fun close() {
        disconnect()
        scope.cancel()
    }

    private var pendingKeys: ControllerKeys? = null
    private var pendingTranscript: ControllerTranscript? = null
    private var pendingHostId: String? = null
    private var pendingWantsCode = false

    /** True when the tapped beacon advertised an open lobby: pair without any code. */
    private var pendingOpenJoin = false

    private fun runHandshake(host: ControllerHostInfo) {
        _state.value = ClientState.CONNECTING
        runCatching { this.socket?.close() }
        val socket = ControllerSocket()
        this.socket = socket
        try {
            socket.connect(host.host, host.port)
        } catch (e: java.io.IOException) {
            Log.status(TAG, "connect to ${host.friendlyName} failed", e)
            _state.value = ClientState.FAILED
            return
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "connect to ${host.friendlyName} failed", e)
            _state.value = ClientState.FAILED
            return
        }
        val transcript = ControllerTranscript()
        pendingTranscript = transcript
        pendingHostId = host.id
        pendingOpenJoin = host.openJoin
        val remembered = loadDeviceKey(host.id)
        val keys = negotiateSecret(socket, transcript, remembered) ?: return
        pendingKeys = keys
        when {
            // Open LAN beacon: the host pairs on connect, so the next frame
            // is PAIR_OK and there is never a code to type.
            pendingOpenJoin -> proveOpen(socket)
            !pendingWantsCode && remembered != null ->
                proveRemembered(socket, keys, transcript, remembered)
            else -> _state.value = ClientState.AWAITING_CODE
        }
    }

    /** Read the open host's immediate PAIR_OK. No proof is sent and no key is persisted. */
    private fun proveOpen(socket: ControllerSocket) {
        val answer = socket.receive() ?: return failed(socket)
        if (answer.message is ControllerPairOk) {
            _state.value = ClientState.PAIRED
        } else {
            failed(socket)
        }
    }

    /**
     * HELLO → HOST_HELLO → SEALED_SECRET → PAIR_REQUIRED. Returns the session keys
     * after recording [pendingWantsCode], or null after failing the attempt.
     */
    private fun negotiateSecret(
        socket: ControllerSocket,
        transcript: ControllerTranscript,
        remembered: ByteArray?,
    ): ControllerKeys? {
        val hostHello = exchangeHello(socket, transcript, remembered) ?: return null
        return sealSecret(socket, transcript, hostHello)
    }

    /** HELLO → HOST_HELLO with the protocol-version check. */
    private fun exchangeHello(
        socket: ControllerSocket,
        transcript: ControllerTranscript,
        remembered: ByteArray?,
    ): ControllerHostHello? {
        val helloBody =
            socket.send(
                ControllerHello(
                    senderName = senderName,
                    senderId = senderId,
                    paired = remembered != null,
                ),
            ) ?: run {
                failed(socket)
                return null
            }
        transcript.add(helloBody)
        val hostHello =
            socket.receive() ?: run {
                failed(socket)
                return null
            }
        transcript.add(hostHello.body)
        val hostHelloMsg =
            hostHello.message as? ControllerHostHello
                ?: run {
                    failed(socket)
                    return null
                }
        if (hostHelloMsg.version != ControllerContract.CONTROLLER_PROTOCOL_VERSION) {
            Log.status(TAG, "refusing version ${hostHelloMsg.version} from ${hostHelloMsg.hostName}")
            failed(socket)
            return null
        }
        return hostHelloMsg
    }

    /** Seals a fresh secret to the host bundle and reads PAIR_REQUIRED. */
    private fun sealSecret(
        socket: ControllerSocket,
        transcript: ControllerTranscript,
        hostHelloMsg: ControllerHostHello,
    ): ControllerKeys? {
        val bundle =
            ClientBase64.decode(hostHelloMsg.publicBundle)
                ?: run {
                    failed(socket)
                    return null
                }
        val secret = ControllerKeys.newSecret()
        val sealed =
            sealToBundle(bundle, secret) ?: run {
                failed(socket)
                return null
            }
        val keys = ControllerKeys.of(secret)
        val sealedBody =
            socket.send(ControllerSealedSecret(ClientBase64.encode(sealed)))
                ?: run {
                    failed(socket)
                    return null
                }
        transcript.add(sealedBody)
        socket.codec.useSessionKey(keys.control)
        val required =
            socket.receive() ?: run {
                failed(socket)
                return null
            }
        val requiredMsg =
            required.message as? ControllerPairRequired
                ?: run {
                    failed(socket)
                    return null
                }
        pendingWantsCode = requiredMsg.code
        return keys
    }

    /** Proves possession of the remembered device key; no code is shown on the TV. */
    private fun proveRemembered(
        socket: ControllerSocket,
        keys: ControllerKeys,
        transcript: ControllerTranscript,
        remembered: ByteArray,
    ) {
        val proof = keys.deviceProof(remembered, transcript.value())
        socket.send(ControllerPairProof(ClientBase64.encode(proof))) ?: return failed(socket)
        val answer = socket.receive() ?: return failed(socket)
        when (val message = answer.message) {
            is ControllerPairOk -> _state.value = ClientState.PAIRED
            is ControllerPairRequired -> {
                // The TV no longer matches the remembered key and has put a code on
                // screen instead: fall back to typing it. pendingSession() already
                // holds this session's keys and transcript, so proveCode picks up
                // exactly where this leaves off.
                if (!message.code) return failed(socket)
                pendingWantsCode = true
                _state.value = ClientState.AWAITING_CODE
            }
            else -> failed(socket)
        }
    }

    private fun runCodeProof(code: String) {
        if (_state.value != ClientState.AWAITING_CODE) return
        if (!ControllerPairCode.isWellFormed(code)) return
        val (socket, keys, transcript) = pendingSession() ?: return failed()
        val proof = keys.pairProof(code, transcript.value())
        socket.send(ControllerPairProof(ClientBase64.encode(proof))) ?: return failed()
        val ok = socket.receive() ?: return failed()
        val okMsg =
            ok.message as? ControllerPairOk ?: run {
                _state.value = ClientState.AWAITING_CODE
                return
            }
        saveProvedDeviceKey(okMsg)
        _state.value = ClientState.PAIRED
    }

    /** The in-flight pairing pieces, or null when any of them is gone. */
    private fun pendingSession(): Triple<ControllerSocket, ControllerKeys, ControllerTranscript>? {
        val s = socket ?: return null
        val k = pendingKeys ?: return null
        val tr = pendingTranscript ?: return null
        return Triple(s, k, tr)
    }

    /** Persists the fresh device key from a successful code pairing, when one was issued. */
    private fun saveProvedDeviceKey(okMsg: ControllerPairOk) {
        okMsg.deviceKey?.let { encoded ->
            ClientBase64.decode(encoded)?.let { key ->
                pendingHostId?.let { saveDeviceKey(it, key) }
            }
        }
    }

    private fun runLoop(
        socket: ControllerSocket,
        inputChannel: Channel<ControllerInputFrame>,
    ) {
        scope.launch {
            val sender =
                launch {
                    for (frame in inputChannel) {
                        if (socket.send(frame) == null) break
                    }
                }
            val heartbeat =
                launch {
                    // Immediate initial latency probe, then periodic heartbeat inside the 60 s read bound.
                    while (_state.value == ClientState.JOINED) {
                        lastPingSentMs = android.os.SystemClock.uptimeMillis()
                        socket.send(ControllerPing)
                        kotlinx.coroutines.delay(ControllerContract.PING_INTERVAL_MS)
                    }
                }
            try {
                var open = true
                while (open) {
                    val received = socket.receive() ?: break
                    when (val msg = received.message) {
                        is ControllerLobby -> _lobby.value = msg.lobby
                        is ControllerRumble -> onRumble(msg.rumble)
                        is ControllerPing -> {
                            val sent = lastPingSentMs
                            if (sent > 0L) {
                                lastPingSentMs = 0L
                                val rtt = (android.os.SystemClock.uptimeMillis() - sent).toInt().coerceIn(0, 9_999)
                                _latencyMs.value = rtt
                            } else {
                                socket.send(ControllerPing)
                            }
                        }
                        is ControllerBye -> open = false
                        else -> Log.status(TAG, "unexpected ${msg::class.simpleName} from host")
                    }
                }
            } finally {
                if (outboundInputs === inputChannel) outboundInputs = null
                inputChannel.close()
                sender.cancel()
                heartbeat.cancel()
                runCatching { socket.close() }
                if (this@ControllerClient.socket === socket) this@ControllerClient.socket = null
                _state.value = ClientState.IDLE
            }
        }
    }

    private companion object {
        const val INPUT_QUEUE_CAPACITY = 64
    }

    /** Renders [RumbleFeedback] on the vibrator. Set by the hosting app; the default logs. */
    var onRumble: (RumbleFeedback) -> Unit = { rumble ->
        Log.status(TAG, "rumble ${rumble.durationMs}ms")
    }

    private fun failed(socket: ControllerSocket? = this.socket) {
        runCatching { socket?.close() }
        _state.value = ClientState.FAILED
    }
}
