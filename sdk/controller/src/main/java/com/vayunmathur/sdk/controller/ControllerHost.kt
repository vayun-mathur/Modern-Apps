package com.vayunmathur.sdk.controller

import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Base64

private const val TAG = "ControllerHost"
private const val MAX_AVATAR_CONFIG_CHARS = 4096

/** JVM Base64, so the pairing path round-trips in a plain JVM test. */
private object HostBase64 {
    fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun decode(text: String): ByteArray? = runCatching { Base64.getDecoder().decode(text) }.getOrNull()
}

/**
 * One connected phone, as the host tracks it.
 *
 * [lastSeq] is the high-water mark: anything at or below it is a replay and is ignored.
 * [inputTimestampsMs] is the rolling arrival record the rate limit is checked against.
 * [deviceKey] is the remembered secret from a code pairing, or what the phone just proved.
 */
private data class RemotePlayer(
    val slot: PlayerSlot,
    val socket: ControllerSocket,
    var keys: ControllerKeys? = null,
    val gate: ControllerInputGate = ControllerInputGate(),
    var deviceKey: ByteArray? = null,
)

/**
 * The TV side of the controller protocol: N player slots, join/leave, lobby snapshots, and the
 * 20-30 Hz input fan-in.
 *
 * Sessions are single-TV: one host per device, up to [ControllerContract.MAX_PLAYERS] phones plus
 * whatever gamepads the game merges in itself. A network drop frees the slot; a rejoin is a fresh
 * seat, never a resume, because input state ([lastSeq]) belongs to a connection, not a player.
 *
 * UDP later is a transport swap, not a redesign: [ControllerInput.seq], the replay window, and the
 * idempotent per-sample apply are already here, so only [ControllerSocket] changes underneath.
 *
 * Pairing reuses the `:cast:protocol` shape (sealed secret, transcript-bound HMAC proof, 6-digit
 * code with 3 attempts, remembered device keys) but with this SDK's own HKDF namespace, so a key
 * derived for casting can never be mistaken for one derived for controlling.
 */
class ControllerHost(
    private val gameId: String,
    private val hostId: String,
    private val hostName: String = android.os.Build.MODEL ?: "TV",
    private val providePublicBundle: () -> ByteArray?,
    private val unsealSecret: (sealed: ByteArray) -> ByteArray?,
    private val loadDeviceKey: (senderId: String) -> ByteArray?,
    private val saveDeviceKey: (senderId: String, key: ByteArray) -> Unit,
    /**
     * True for an open LAN lobby: any phone that connects is paired
     * immediately — no code on screen, no proof, no approval step. The
     * session secret is still sealed and the channel still encrypted; only
     * the human ritual is gone. Full and racing lobbies still refuse joins
     * in [admitPlayer]. Defaults to the coded flow every existing host uses.
     */
    private val openJoin: Boolean = false,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _lobby = MutableStateFlow(LobbyState(gameId = gameId))

    /** The current lobby, broadcast to every phone whenever it changes. Replaces wholesale. */
    val lobby: StateFlow<LobbyState> = _lobby.asStateFlow()

    private val _inputs = MutableStateFlow<Map<String, ControllerInput>>(emptyMap())

    /**
     * The latest accepted sample per player.
     *
     * The game reads this on its own tick; samples are idempotent snapshots, so a missed frame
     * costs one tick of staleness and repairs itself with no sequence numbers to resynchronise.
     */
    val inputs: StateFlow<Map<String, ControllerInput>> = _inputs.asStateFlow()

    private val players = mutableMapOf<String, RemotePlayer>()
    private val pairingGates = mutableMapOf<ControllerSocket, ControllerPairingGate>()
    private val lock = Any()
    private var heartbeatStarted = false

    /** The code currently on screen for the phone asking, or null when none is pairing. */
    @Volatile
    var pairingCode: String? = null
        private set

    /**
     * Accept a freshly-connected [socket]. Runs the handshake (HELLO → HOST_HELLO →
     * SEALED_SECRET → PAIR_REQUIRED → PAIR_PROOF → PAIR_OK) then the JOIN/INPUT loop, all on the
     * host's IO scope. Returns when the session ends; the seat is freed on the way out.
     */
    fun accept(socket: ControllerSocket) {
        scope.launch { runSession(socket) }
    }

    /**
     * A gamepad plugged into the TV takes a seat without a handshake.
     *
     * Indistinguishable downstream: the game reads [inputs] and [lobby] and never learns which
     * seats are network and which are local.
     */
    fun addLocalPlayer(
        playerId: String,
        displayName: String,
        avatarConfigJson: String? = null,
    ) {
        synchronized(lock) {
            if (players.size >= ControllerContract.MAX_PLAYERS) {
                Log.status(TAG, "lobby full - local player $displayName refused")
                return
            }
            if (players.containsKey(playerId)) return
            val slot =
                PlayerSlot(
                    playerId = playerId,
                    displayName = displayName,
                    remote = false,
                    avatarConfigJson = avatarConfigJson?.take(MAX_AVATAR_CONFIG_CHARS),
                )
            players[playerId] = RemotePlayer(slot, ControllerSocket().also { it.close() })
            publishLobbyLocked()
        }
    }

    /** Feed one gamepad sample into the fan-in. No seq window: local input is trusted. */
    fun onLocalInput(input: ControllerInput) {
        synchronized(lock) {
            if (!players.containsKey(input.playerId)) return
            _inputs.value = _inputs.value + (input.playerId to input)
        }
    }

    fun removeLocalPlayer(playerId: String) {
        synchronized(lock) {
            players.remove(playerId) ?: return
            _inputs.value = _inputs.value - playerId
            publishLobbyLocked()
        }
    }

    /** Ask one phone to buzz. Fire and forget - a missed buzz is not worth a round trip. */
    fun rumble(
        playerId: String,
        rumble: RumbleFeedback,
    ) {
        val player = synchronized(lock) { players[playerId] } ?: return
        if (!player.slot.remote) return
        player.socket.send(ControllerRumble(rumble))
    }

    /** Lock joins and mark the lobby racing. New JOINs are refused until [endRace]. */
    fun startRace() {
        synchronized(lock) {
            _lobby.value = _lobby.value.copy(racing = true)
        }
        broadcastLobby()
    }

    fun endRace() {
        synchronized(lock) {
            _lobby.value = _lobby.value.copy(racing = false)
        }
        broadcastLobby()
    }

    fun close() {
        scope.cancel()
        val socketsToClose =
            synchronized(lock) {
                val sockets = players.values.map { it.socket }
                players.clear()
                pairingGates.clear()
                pairingCode = null
                _inputs.value = emptyMap()
                // A restarted host must heartbeat again: the loop died with the cancelled scope.
                heartbeatStarted = false
                publishLobbyLocked()
                sockets
            }
        socketsToClose.forEach { runCatching { it.close() } }
    }

    private fun runSession(socket: ControllerSocket) {
        val transcript = ControllerTranscript()
        val hello = receiveHello(socket, transcript) ?: return
        val keys = negotiateSecret(socket, transcript) ?: return
        runPairing(socket, hello, keys, transcript)
    }

    /** HELLO: reads and version-checks the phone's greeting, or closes and returns null. */
    private fun receiveHello(
        socket: ControllerSocket,
        transcript: ControllerTranscript,
    ): ControllerHello? {
        val hello =
            socket.receive() ?: run {
                socket.close()
                return null
            }
        transcript.add(hello.body)
        val helloMsg =
            hello.message as? ControllerHello
                ?: run {
                    socket.close()
                    return null
                }
        if (helloMsg.version != ControllerContract.CONTROLLER_PROTOCOL_VERSION) {
            Log.status(TAG, "refusing version ${helloMsg.version} from ${helloMsg.senderName}")
            socket.close()
            return null
        }
        return helloMsg
    }

    /** HOST_HELLO → SEALED_SECRET: unseals the session secret and installs its control key. */
    private fun negotiateSecret(
        socket: ControllerSocket,
        transcript: ControllerTranscript,
    ): ControllerKeys? {
        val bundle =
            providePublicBundle() ?: run {
                socket.close()
                return null
            }
        val hostHello =
            ControllerHostHello(
                hostName = hostName,
                hostId = hostId,
                publicBundle = HostBase64.encode(bundle),
                gameId = gameId,
            )
        val hostHelloBody =
            socket.send(hostHello) ?: run {
                socket.close()
                return null
            }
        transcript.add(hostHelloBody)
        val sealed =
            socket.receive() ?: run {
                socket.close()
                return null
            }
        transcript.add(sealed.body)
        val sealedMsg =
            sealed.message as? ControllerSealedSecret
                ?: run {
                    socket.close()
                    return null
                }
        val secretBytes =
            HostBase64.decode(sealedMsg.sealed)?.let { unsealSecret(it) }
                ?: run {
                    socket.close()
                    return null
                }
        if (secretBytes.size != ControllerKeys.SECRET_BYTES) {
            Log.status(TAG, "refusing ${secretBytes.size}-byte unsealed secret")
            socket.close()
            return null
        }
        val keys = ControllerKeys.of(secretBytes)
        socket.codec.useSessionKey(keys.control)
        return keys
    }

    /** PAIR_REQUIRED → PAIR_PROOF → PAIR_OK/PAIR_FAILED, then the joined loop on success. */
    private fun runPairing(
        socket: ControllerSocket,
        hello: ControllerHello,
        keys: ControllerKeys,
        transcript: ControllerTranscript,
    ) {
        if (openJoin) {
            // Open LAN: tell the phone no code is coming, then pair it on the
            // spot. The phone's next message is its JOIN — see runJoined.
            if (socket.send(ControllerPairRequired(code = false)) == null ||
                socket.send(ControllerPairOk(deviceKey = null)) == null
            ) {
                socket.close()
                return
            }
            runJoined(socket, hello, keys, deviceKey = null)
            return
        }
        val remembered = loadDeviceKey(hello.senderId)
        var wantsCode = remembered == null || !hello.paired
        val gate = ControllerPairingGate()
        synchronized(lock) { pairingGates[socket] = gate }
        if (wantsCode) pairingCode = gate.code
        if (socket.send(ControllerPairRequired(code = wantsCode)) == null) {
            finishPairing(socket)
            socket.close()
            return
        }
        val proofBytes = receiveProof(socket) ?: return
        var result =
            verifyProof(socket, gate, wantsCode, keys, transcript.value(), remembered, proofBytes)
                ?: return
        if (result is ControllerPairResult.Wrong && !wantsCode) {
            // The remembered-device proof failed: the phone holds a key this TV no
            // longer matches (or vice versa). Falling back to the code on this same
            // session is the only repair - closing here would repeat the identical
            // failing proof on every reconnect, because neither end has a reason to
            // drop its stored key, and the phone would be locked out for good.
            wantsCode = true
            pairingCode = gate.code
            if (socket.send(ControllerPairRequired(code = true)) == null) {
                finishPairing(socket)
                socket.close()
                return
            }
            val codeProofBytes = receiveProof(socket) ?: return
            result = verifyProof(
                socket,
                gate,
                wantsCode,
                keys,
                transcript.value(),
                remembered,
                codeProofBytes,
            ) ?: return
        }
        when (result) {
            is ControllerPairResult.Ok -> {
                result.deviceKey?.let { saveDeviceKey(hello.senderId, it) }
                val sent =
                    socket.send(
                        ControllerPairOk(result.deviceKey?.let { HostBase64.encode(it) }),
                    )
                if (sent == null) {
                    finishPairing(socket)
                    socket.close()
                    return
                }
                finishPairing(socket)
                runJoined(socket, hello, keys, result.deviceKey ?: remembered)
            }
            is ControllerPairResult.Wrong -> {
                socket.send(ControllerPairFailed(result.attemptsLeft))
                finishPairing(socket)
                socket.close()
            }
        }
    }

    /** Reads and decodes PAIR_PROOF, finishing pairing and closing on any failure. */
    private fun receiveProof(socket: ControllerSocket): ByteArray? {
        val proof =
            socket.receive() ?: run {
                finishPairing(socket)
                socket.close()
                return null
            }
        val proofMsg =
            proof.message as? ControllerPairProof ?: run {
                finishPairing(socket)
                socket.close()
                return null
            }
        return HostBase64.decode(proofMsg.proof) ?: run {
            finishPairing(socket)
            socket.close()
            return null
        }
    }

    /**
     * Checks a proof against the on-screen code or the remembered device key.
     * Returns null only for the confused-host case, already failed closed inside.
     */
    private fun verifyProof(
        socket: ControllerSocket,
        gate: ControllerPairingGate,
        wantsCode: Boolean,
        keys: ControllerKeys,
        transcriptValue: ByteArray,
        remembered: ByteArray?,
        proofBytes: ByteArray,
    ): ControllerPairResult? {
        if (wantsCode) return gate.verifyCode(keys, transcriptValue, proofBytes)
        // The no-code path is reached only when the TV holds a key for this phone
        // (`wantsCode` is `remembered == null || !paired`), so `remembered` is present.
        // Checked rather than asserted: a null here is a confused host, and failing closed
        // beats crashing the session thread.
        val rememberedKey =
            remembered ?: run {
                socket.send(ControllerPairFailed(ControllerPairCode.MAX_ATTEMPTS))
                finishPairing(socket)
                socket.close()
                return null
            }
        return gate.verifyDevice(keys, transcriptValue, rememberedKey, proofBytes)
    }

    private fun finishPairing(socket: ControllerSocket) {
        synchronized(lock) { pairingGates.remove(socket) }
        pairingCode = null
    }

    private fun runJoined(
        socket: ControllerSocket,
        hello: ControllerHello,
        keys: ControllerKeys,
        deviceKey: ByteArray?,
    ) {
        // JOIN
        val join =
            socket.receive() ?: run {
                socket.close()
                return
            }
        val joinMsg =
            join.message as? ControllerJoin ?: run {
                socket.close()
                return
            }
        val playerId = hello.senderId
        if (!admitPlayer(socket, playerId, joinMsg, keys, deviceKey)) {
            socket.send(ControllerBye("lobby full or racing"))
            socket.close()
            return
        }
        broadcastLobby()
        startHeartbeat()
        try {
            runInputLoop(socket, playerId)
        } finally {
            var removed = false
            synchronized(lock) {
                if (players[playerId]?.socket === socket) {
                    players.remove(playerId)
                    _inputs.value = _inputs.value - playerId
                    publishLobbyLocked()
                    removed = true
                }
            }
            if (removed) broadcastLobby()
            socket.close()
        }
    }

    /** Seats a joined phone unless the lobby is full or already racing. */
    private fun admitPlayer(
        socket: ControllerSocket,
        playerId: String,
        joinMsg: ControllerJoin,
        keys: ControllerKeys,
        deviceKey: ByteArray?,
    ): Boolean {
        var replacedSocket: ControllerSocket? = null
        val admitted =
            synchronized(lock) {
                if (_lobby.value.racing) return@synchronized false
                val existing = players[playerId]
                if (existing != null) {
                    if (!existing.slot.remote) return@synchronized false
                    replacedSocket = existing.socket
                } else if (players.size >= ControllerContract.MAX_PLAYERS) {
                    return@synchronized false
                }
                val slot =
                    PlayerSlot(
                        playerId = playerId,
                        displayName = joinMsg.displayName,
                        remote = true,
                        avatarConfigJson = joinMsg.avatarConfigJson?.take(MAX_AVATAR_CONFIG_CHARS),
                    )
                players[playerId] = RemotePlayer(slot, socket, keys, deviceKey = deviceKey)
                publishLobbyLocked()
                true
            }
        replacedSocket?.let { runCatching { it.close() } }
        return admitted
    }

    /** The joined session's message loop: input, leave, and ping echo until it ends. */
    private fun runInputLoop(
        socket: ControllerSocket,
        playerId: String,
    ) {
        var open = true
        while (open) {
            val received = socket.receive() ?: break
            when (val msg = received.message) {
                is ControllerInputFrame -> onRemoteInput(playerId, msg.input)
                is ControllerLeave -> open = false
                is ControllerPing -> socket.send(ControllerPing)
                is ControllerBye -> open = false
                else -> Log.status(TAG, "unexpected ${msg::class.simpleName} from $playerId")
            }
        }
    }

    /**
     * Apply one network sample: replay-window, then rate-limit, then publish.
     *
     * Both checks live in the player's [ControllerInputGate] and are per-player, so one faulty or
     * hostile client cannot crowd out the rest of the grid. Drops rather than applies over the
     * limit.
     */
    private fun onRemoteInput(
        playerId: String,
        input: ControllerInput,
    ) {
        val nowMs = android.os.SystemClock.uptimeMillis()
        synchronized(lock) {
            val player = players[playerId] ?: return
            if (player.gate.offer(input.seq, nowMs)) {
                _inputs.value = _inputs.value + (playerId to input)
            }
        }
    }

    private fun publishLobbyLocked() {
        _lobby.value = _lobby.value.copy(slots = players.values.map { it.slot })
    }

    /**
     * The session heartbeat both ends depend on.
     *
     * A read timeout is the only liveness check either end has, and it cannot tell a quiet lobby
     * from a dead one. Once the first player joins, every PING interval the host says PING to every
     * phone and the phones echo it straight back - so a session with no input and no lobby change
     * still produces traffic well inside the 60 s read bound, even while a human reads six digits.
     * Started once; a second join does not stack a second loop.
     */
    private fun startHeartbeat() {
        synchronized(lock) {
            if (heartbeatStarted) return
            heartbeatStarted = true
        }
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(ControllerContract.PING_INTERVAL_MS)
                val targets =
                    synchronized(lock) {
                        players.values.filter { it.slot.remote }.map { it.socket }
                    }
                targets.forEach { it.send(ControllerPing) }
            }
        }
    }

    private fun broadcastLobby() {
        val (snapshot, targets) =
            synchronized(lock) {
                _lobby.value to players.values.filter { it.slot.remote }.map { it.socket }
            }
        targets.forEach { it.send(ControllerLobby(snapshot)) }
    }
}
