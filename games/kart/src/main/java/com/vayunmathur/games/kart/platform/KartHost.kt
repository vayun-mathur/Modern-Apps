package com.vayunmathur.games.kart.platform

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import com.vayunmathur.sdk.controller.ControllerAdvertiser
import com.vayunmathur.sdk.controller.ControllerContract
import com.vayunmathur.sdk.controller.ControllerHost
import com.vayunmathur.sdk.controller.ControllerInput
import com.vayunmathur.sdk.controller.ControllerSocket
import com.vayunmathur.sdk.controller.LanGameBeacon
import com.vayunmathur.sdk.controller.LobbyState
import java.io.IOException
import java.net.ServerSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private const val TAG = "KartHost"
private const val PREFS = "kart_host"
private const val KEY_HOST_ID = "host_id"

/** The one track the engine ships, named in the beacon when no cup label is loaded yet. */
private const val DEFAULT_TRACK = "Sunset Oval"

/**
 * The LAN lobby owner: broadcasts this phone as an open LAN game, accepts
 * phones, and exposes the [ControllerHost] fan-in the race loop reads.
 *
 * The broadcast is the `_gamepad._tcp` NSD record the controller SDK
 * already advertises, carrying a [LanGameBeacon] in its TXT attributes:
 * host name, game, seated/capacity counts and the track. Anyone on the
 * Wi-Fi who reads it can join unilaterally — the inner host runs with
 * `openJoin = true`, so a connecting phone is paired on the spot with no
 * pairing code shown anywhere and no approval step. While the race is
 * running, or every seat is taken, the beacon turns `open` off, so the
 * game stops looking joinable instead of refusing taps after the fact.
 *
 * Key material is injectable: [publicBundle] is the ML-KEM+ML-DSA bundle from `:library:e2ee-p2p`
 * (`PqcIdentity.publicBundle`), [unsealSecret] opens a sealed session secret with the KEM private
 * half. The session channel stays sealed and encrypted exactly as the
 * coded flow left it; only the human code ritual is gone. When
 * [pairingStore] is present, the host id lives in the same non-backed-up
 * file as the identity, so a restored backup cannot silently inherit this
 * phone's identity; without it (tests) they fall back to private prefs.
 * Either way the host id is a stable id minted once.
 *
 * PQC stays behind the lambdas deliberately: this module never touches the native library
 * directly, and tests construct a `KartHost` with fake keys.
 *
 * Construction is synchronous (the lobby/idle flows exist from `init`), but the [ControllerHost]
 * itself is built in [start] once the suspend host id resolves — before that the lobby reads
 * empty and handshakes cannot arrive because nothing is advertised yet.
 */
class KartHost(
    private val context: Context,
    private val publicBundle: () -> ByteArray?,
    private val unsealSecret: (ByteArray) -> ByteArray?,
    private val pairingStore: KartPairingStore? = null,
    /** The track/mode label for the beacon, e.g. the loaded cup's name. Read at advertise time. */
    private val trackName: () -> String = { DEFAULT_TRACK },
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private var inner: ControllerHost? = null

    private val _lobby = MutableStateFlow(LobbyState(gameId = "kart"))
    /** Mirrors the inner host's lobby once [start] builds it; empty before that. */
    val lobby: StateFlow<LobbyState> = _lobby.asStateFlow()

    private val _inputs = MutableStateFlow<Map<String, ControllerInput>>(emptyMap())
    /** Mirrors the inner host's inputs once [start] builds it; empty before that. */
    val inputs: StateFlow<Map<String, ControllerInput>> = _inputs.asStateFlow()

    /** The inner host, for the race loop. Null until [start]. */
    val host: ControllerHost?
        get() = inner

    /** Latest lobby, read from the host itself once it exists: the mirror above lags a hop. */
    fun latestLobby(): LobbyState = inner?.lobby?.value ?: _lobby.value

    /** Latest inputs, read from the host itself once it exists: the mirror above lags a hop. */
    fun latestInputs(): Map<String, ControllerInput> = inner?.inputs?.value ?: _inputs.value

    private val advertiser = ControllerAdvertiser(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: ServerSocket? = null
    private var started = false

    /** Identity of the live broadcast, so [refreshBeacon] can rebuild it. Null until bound. */
    private var broadcastHostId: String? = null
    private var broadcastPort: Int = 0

    /**
     * Resolve the host id, build the [ControllerHost], and start advertising + accepting. Safe to
     * call repeatedly; the second call is a no-op rather than a second lobby.
     */
    suspend fun start() {
        if (started) return
        started = true
        val hostId = pairingStore?.deviceId() ?: legacyHostId()
        val host = ControllerHost(
            gameId = "kart",
            hostId = hostId,
            providePublicBundle = publicBundle,
            unsealSecret = unsealSecret,
            loadDeviceKey = ::loadDeviceKey,
            saveDeviceKey = ::saveDeviceKey,
            openJoin = true,
        )
        inner = host
        scope.launch {
            host.lobby.collect {
                _lobby.value = it
                // The beacon carries the count and the joinability, so every
                // lobby change re-broadcasts: join, leave, race start/end.
                refreshBeacon()
            }
        }
        scope.launch { host.inputs.collect { _inputs.value = it } }
        scope.launch { acceptLoop(hostId, host) }
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        broadcastHostId = null
        broadcastPort = 0
        advertiser.unadvertise()
        inner?.close()
        inner = null
        scope.cancel()
    }

    /**
     * Re-broadcast the beacon for the current lobby. Called on every lobby
     * change, and by the ViewModel when the track label lands after start.
     * No-ops until the socket is bound.
     */
    fun refreshBeacon() {
        val hostId = broadcastHostId ?: return
        val port = broadcastPort.takeIf { it > 0 } ?: return
        val lobby = latestLobby()
        advertiser.advertise(
            friendlyName = android.os.Build.MODEL ?: "Phone",
            deviceId = hostId,
            port = port,
            gameId = "kart",
            beacon = LanGameBeacon(
                hostId = hostId,
                hostName = android.os.Build.MODEL ?: "Phone",
                gameId = "kart",
                // NSD supplies the endpoint on resolve; the TXT side of the
                // beacon never carries an address.
                hostAddress = "",
                port = port,
                playerCount = lobby.slots.size,
                capacity = ControllerContract.MAX_PLAYERS,
                track = trackName(),
                open = !lobby.racing && lobby.slots.size < ControllerContract.MAX_PLAYERS,
            ),
        )
    }

    private fun acceptLoop(hostId: String, host: ControllerHost) {
        val server = try {
            ServerSocket(0).also { this.server = it }
        } catch (e: IOException) {
            Log.status(TAG, "cannot bind a lobby port", e)
            return
        }
        broadcastHostId = hostId
        broadcastPort = server.localPort
        refreshBeacon()
        Log.status(TAG, "lobby open on port ${server.localPort}")
        while (true) {
            val accepted = try {
                server.accept()
            } catch (_: Exception) {
                return
            }
            val socket = ControllerSocket()
            socket.attach(accepted)
            host.accept(socket)
        }
    }

    private fun legacyHostId(): String = prefs.getString(KEY_HOST_ID, null) ?: run {
        val fresh = java.util.UUID.randomUUID().toString()
        prefs.edit { putString(KEY_HOST_ID, fresh) }
        fresh
    }

    private fun loadDeviceKey(senderId: String): ByteArray? {
        pairingStore?.let {
            return runBlocking(Dispatchers.IO) { it.deviceKey(senderId) }
        }
        return prefs.getString(deviceKeyOf(senderId), null)?.let {
            runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull()
        }
    }

    private fun saveDeviceKey(senderId: String, key: ByteArray) {
        pairingStore?.let {
            runBlocking(Dispatchers.IO) { it.remember(senderId, key) }
            return
        }
        prefs.edit { putString(deviceKeyOf(senderId), Base64.encodeToString(key, Base64.NO_WRAP)) }
    }

    private fun deviceKeyOf(senderId: String): String = "device_$senderId"
}
