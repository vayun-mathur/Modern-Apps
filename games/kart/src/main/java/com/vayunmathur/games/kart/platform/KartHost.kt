package com.vayunmathur.games.kart.platform

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Base64
import androidx.core.content.edit
import com.vayunmathur.games.kart.domain.LanSanitizer
import com.vayunmathur.library.log.Log
import com.vayunmathur.sdk.controller.ControllerAdvertiser
import com.vayunmathur.sdk.controller.ControllerContract
import com.vayunmathur.sdk.controller.ControllerHost
import com.vayunmathur.sdk.controller.ControllerInput
import com.vayunmathur.sdk.controller.ControllerSocket
import com.vayunmathur.sdk.controller.LanGameBeacon
import com.vayunmathur.sdk.controller.LobbyState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "KartHost"
private const val PREFS = "kart_host"
private const val KEY_HOST_ID = "host_id"
private const val DEVICE_KEY_PREFIX = "device_"
private const val ACCEPT_WINDOW_MS = 1_000L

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
 * half. Device keys are preloaded on [Dispatchers.IO] during [start] and cached in memory so
 * [ControllerHost]'s synchronous key callbacks never block on disk I/O.
 *
 * PQC stays behind the lambdas deliberately: this module never touches the native library
 * directly, and tests construct a `KartHost` with fake keys.
 */
class KartHost(
    private val context: Context,
    private val publicBundle: () -> ByteArray?,
    private val unsealSecret: (ByteArray) -> ByteArray?,
    private val pairingStore: KartPairingStore? = null,
    /** The track/mode label for the beacon, e.g. the loaded cup's name. Read at advertise time. */
    private val trackName: () -> String = { DEFAULT_TRACK },
) {
    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    private val deviceKeys = ConcurrentHashMap<String, ByteArray>()

    @Volatile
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
    private val exceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            Log.error(TAG, "Unhandled error in KartHost coroutine", throwable)
        }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    @Volatile
    private var server: ServerSocket? = null
    private val started = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)

    /** Identity of the live broadcast, so [refreshBeacon] can rebuild it. Null until bound. */
    @Volatile
    private var broadcastHostId: String? = null

    @Volatile
    private var broadcastPort: Int = 0

    /**
     * Resolve the host id, preload remembered device keys off the main thread,
     * build the [ControllerHost], and start advertising + accepting. Safe to
     * call repeatedly; the second call is a no-op rather than a second lobby.
     */
    suspend fun start() {
        if (stopped.get() || !started.compareAndSet(false, true)) return
        val hostId =
            withContext(Dispatchers.IO) {
                preloadDeviceKeys()
                pairingStore?.deviceId() ?: legacyHostId()
            }
        if (stopped.get()) return
        val host =
            ControllerHost(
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
        stopped.set(true)
        try {
            server?.close()
        } catch (e: IOException) {
            Log.error(TAG, "Error closing lobby server socket", e)
        }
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
        if (stopped.get()) return
        val hostId = broadcastHostId ?: return
        val port = broadcastPort.takeIf { it > 0 } ?: return
        val lobby = latestLobby()
        val hostName =
            LanSanitizer.sanitizeDisplayName(
                android.os.Build.MODEL ?: "Phone",
                fallback = "Phone",
            )
        val track = LanSanitizer.sanitizeTrackName(trackName(), fallback = DEFAULT_TRACK)
        advertiser.advertise(
            friendlyName = hostName,
            deviceId = hostId,
            port = port,
            gameId = "kart",
            beacon =
                LanGameBeacon(
                    hostId = hostId,
                    hostName = hostName,
                    gameId = "kart",
                    // NSD supplies the endpoint on resolve; the TXT side of the
                    // beacon never carries an address.
                    hostAddress = "",
                    port = port,
                    playerCount = lobby.slots.size,
                    capacity = ControllerContract.MAX_PLAYERS,
                    track = track,
                    open = !lobby.racing && lobby.slots.size < ControllerContract.MAX_PLAYERS,
                ),
        )
    }

    private suspend fun acceptLoop(
        hostId: String,
        host: ControllerHost,
    ) {
        val boundServer =
            try {
                ServerSocket(0).also { this.server = it }
            } catch (e: IOException) {
                Log.status(TAG, "cannot bind a lobby port", e)
                return
            } catch (e: SecurityException) {
                Log.error(TAG, "permission denied binding lobby port", e)
                return
            }
        broadcastHostId = hostId
        broadcastPort = boundServer.localPort
        refreshBeacon()
        Log.status(TAG, "lobby open on port ${boundServer.localPort}")
        val acceptTimestamps = ArrayDeque<Long>()
        try {
            while (currentCoroutineContext().isActive && !stopped.get() && !boundServer.isClosed) {
                val accepted =
                    try {
                        boundServer.accept()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        if (!stopped.get() && !boundServer.isClosed) {
                            Log.error(TAG, "lobby accept failed", e)
                        }
                        return
                    } catch (e: SecurityException) {
                        Log.error(TAG, "lobby accept blocked by security policy", e)
                        return
                    }
                handleAcceptedSocket(accepted, host, acceptTimestamps)
            }
        } finally {
            try {
                boundServer.close()
            } catch (e: IOException) {
                Log.error(TAG, "Error closing lobby server socket on loop exit", e)
            }
        }
    }

    private fun handleAcceptedSocket(
        accepted: Socket,
        host: ControllerHost,
        acceptTimestamps: ArrayDeque<Long>,
    ) {
        val nowMs = SystemClock.uptimeMillis()
        while (acceptTimestamps.isNotEmpty() && nowMs - acceptTimestamps.first() >= ACCEPT_WINDOW_MS) {
            acceptTimestamps.removeFirst()
        }
        val lobbyState = latestLobby()
        if (acceptTimestamps.size >= LanSanitizer.MAX_ACCEPTS_PER_SECOND || lobbyState.racing) {
            Log.status(TAG, "shedding inbound lobby socket (rate limit or race in progress)")
            closeQuietly(accepted)
            return
        }
        acceptTimestamps.addLast(nowMs)
        val socket = ControllerSocket()
        try {
            socket.attach(accepted)
        } catch (e: IOException) {
            Log.error(TAG, "Failed attaching accepted controller socket", e)
            closeQuietly(accepted)
            return
        }
        host.accept(socket)
    }

    private fun closeQuietly(socket: Socket) {
        try {
            socket.close()
        } catch (e: IOException) {
            Log.error(TAG, "Error closing rejected socket", e)
        }
    }

    private suspend fun preloadDeviceKeys() {
        val store = pairingStore
        if (store != null) {
            deviceKeys.putAll(store.loadAllDeviceKeys())
            return
        }
        prefs.all.entries
            .asSequence()
            .filter { it.key.startsWith(DEVICE_KEY_PREFIX) }
            .mapNotNull { (key, value) -> decodeLegacyDeviceKey(key, value) }
            .take(LanSanitizer.MAX_DEVICE_KEYS)
            .forEach { (senderId, bytes) -> deviceKeys[senderId] = bytes }
    }

    private fun decodeLegacyDeviceKey(
        key: String,
        value: Any?,
    ): Pair<String, ByteArray>? {
        val senderId = LanSanitizer.sanitizeSenderId(key.removePrefix(DEVICE_KEY_PREFIX)) ?: return null
        val encoded = value as? String ?: return null
        val decoded =
            try {
                Base64.decode(encoded, Base64.NO_WRAP)
            } catch (e: IllegalArgumentException) {
                Log.error(TAG, "Ignoring corrupt device key in legacy prefs", e)
                null
            }
        return decoded?.takeIf { it.isNotEmpty() }?.let { senderId to it }
    }

    private fun legacyHostId(): String =
        prefs.getString(KEY_HOST_ID, null)?.takeIf { it.isNotBlank() } ?: run {
            val fresh =
                java.util.UUID
                    .randomUUID()
                    .toString()
            prefs.edit { putString(KEY_HOST_ID, fresh) }
            fresh
        }

    private fun loadDeviceKey(senderId: String): ByteArray? {
        val cleanId = LanSanitizer.sanitizeSenderId(senderId) ?: return null
        return deviceKeys[cleanId]?.copyOf()
    }

    private fun saveDeviceKey(
        senderId: String,
        key: ByteArray,
    ) {
        val cleanId = LanSanitizer.sanitizeSenderId(senderId) ?: return
        if (key.isEmpty()) return
        if (!deviceKeys.containsKey(cleanId) && deviceKeys.size >= LanSanitizer.MAX_DEVICE_KEYS) {
            Log.status(TAG, "device key cache full; ignoring new pairing key")
            return
        }
        val keyCopy = key.copyOf()
        deviceKeys[cleanId] = keyCopy
        val store = pairingStore
        if (store != null) {
            scope.launch(Dispatchers.IO) {
                store.remember(cleanId, keyCopy)
            }
            return
        }
        scope.launch(Dispatchers.IO) {
            prefs.edit { putString(deviceKeyOf(cleanId), Base64.encodeToString(keyCopy, Base64.NO_WRAP)) }
        }
    }

    private fun deviceKeyOf(senderId: String): String = "$DEVICE_KEY_PREFIX$senderId"
}
