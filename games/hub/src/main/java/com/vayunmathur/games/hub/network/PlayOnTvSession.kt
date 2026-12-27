package com.vayunmathur.games.hub.network

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.VibratorManager
import com.vayunmathur.e2ee.Pqc
import com.vayunmathur.games.hub.data.GamesHubRepository
import com.vayunmathur.games.hub.data.HubPrefs
import com.vayunmathur.games.hub.data.entities.encode
import com.vayunmathur.games.hub.ui.screens.ControllerPadState
import com.vayunmathur.library.log.Log
import com.vayunmathur.sdk.controller.ClientState
import com.vayunmathur.sdk.controller.ControllerClient
import com.vayunmathur.sdk.controller.ControllerDiscovery
import com.vayunmathur.sdk.controller.ControllerHostInfo
import com.vayunmathur.sdk.controller.RumbleFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "PlayOnTvSession"

/**
 * The hub's "Play on TV" session: the phone side of the generic controller protocol.
 *
 * Owns a [ControllerDiscovery] (browse `_gamepad._tcp`) and a [ControllerClient] (connect, pair,
 * join, emit), and reduces their flows into one [ControllerPadState] the screen renders. Rumble
 * from the TV plays on the vibrator; the default rumble display in `ControllerPad` shows the
 * duration alongside.
 *
 * Secrets follow the same rule as the kart TV host: the per-TV device keys live in their own
 * `hub_controller` DataStore owned by [HubPrefs], NOT in the shared `datastore_default`. A
 * restored backup must not silently inherit this phone's pairings. Sealing to the TV's bundle is
 * plain `Pqc.encryptTo` (the cast `SecretSealing` shape, without depending on `:cast:protocol`);
 * the phone holds no long-term PQC identity of its own — the session secret is fresh per
 * connection and the device key is the only thing persisted.
 */
class PlayOnTvSession internal constructor(
    context: Context,
    internal val senderId: String,
    initialDeviceKeys: Map<String, ByteArray>,
    private val prefs: HubPrefs = HubPrefs(context),
    private val defaultPlayerName: String? = null,
    private val activeYuuConfigJson: String? = null,
) {
    private val appContext = context.applicationContext

    private val discovery = ControllerDiscovery(appContext)

    private val deviceKeys = ConcurrentHashMap<String, ByteArray>(initialDeviceKeys)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val client =
        ControllerClient(
            senderId = senderId,
            senderName = Build.MODEL ?: "Phone",
            sealToBundle = { bundle, secret ->
                try {
                    Pqc.encryptTo(bundle, secret)
                } catch (e: GeneralSecurityException) {
                    Log.error(TAG, "PQC sealing failed", e)
                    null
                } catch (e: IllegalArgumentException) {
                    Log.error(TAG, "PQC sealing failed", e)
                    null
                } catch (e: IllegalStateException) {
                    Log.error(TAG, "PQC sealing failed", e)
                    null
                }
            },
            loadDeviceKey = { hostId -> loadDeviceKey(hostId) },
            saveDeviceKey = { hostId, key -> saveDeviceKey(hostId, key) },
        )

    private val lastRumbleFlow = MutableStateFlow<RumbleFeedback?>(null)

    /** The pad state the screen renders. Collect with the lifecycle. */
    val state: StateFlow<ControllerPadState> =
        combine(
            combine(client.state, discovery.hosts, discovery.localNetworkBlocked) { s, h, b -> Triple(s, h, b) },
            combine(client.lobby, lastRumbleFlow, client.latencyMs) { l, r, lat -> Triple(l, r, lat) },
        ) { (clientState, hosts, blocked), (lobby, rumble, latencyMs) ->
            ControllerPadState(
                clientState = clientState,
                hosts = hosts,
                localNetworkBlocked = blocked,
                lobby = lobby,
                lastRumble = rumble,
                localPlayerId = senderId,
                defaultPlayerName = defaultPlayerName,
                latencyMs = latencyMs,
            )
        }.stateIn(
            scope,
            SharingStarted.Eagerly,
            ControllerPadState(localPlayerId = senderId, defaultPlayerName = defaultPlayerName),
        )

    private var discoverJob: Job? = null

    init {
        client.onRumble = { rumble ->
            lastRumbleFlow.value = rumble
            playRumble(rumble)
        }
        startDiscovery()
    }

    /**
     * Connect to [host]. Open LAN games (Kart, `host.openJoin`) move
     * IDLE → CONNECTING → PAIRED with no code step; coded hosts still stop
     * at AWAITING_CODE until [proveCode].
     */
    fun connect(host: ControllerHostInfo) {
        client.connect(host)
    }

    /** Prove the six digits on the TV screen. Only valid in [ClientState.AWAITING_CODE]. */
    fun proveCode(code: String) {
        client.proveCode(code)
    }

    /** Take a seat, forwarding the active Yuu config JSON when present. Only valid once paired. */
    fun join(displayName: String) {
        client.join(displayName, activeYuuConfigJson)
    }

    /** One input sample at the pad's emit cadence. Drops when not joined. */
    fun sendInput(
        buttons: Long,
        axes: List<Float>,
        hatX: Int,
        hatY: Int,
    ) {
        client.sendInput(buttons = buttons, axes = axes, hatX = hatX, hatY = hatY)
    }

    /** Leave the lobby. The client returns to IDLE. */
    fun leave() {
        client.leave()
    }

    /**
     * Re-run discovery. Cancels the in-flight browse first (a second concurrent `discover()`
     * would register a second NSD listener and double-report every TV), clears the list so gone
     * TVs disappear, and starts over.
     */
    fun rescan() {
        discovery.clear()
        startDiscovery()
    }

    /** Tear down: close the client and stop the browse. Called when the screen leaves. */
    fun close() {
        discoverJob?.cancel()
        discoverJob = null
        try {
            client.close()
        } catch (e: IOException) {
            Log.error(TAG, "ControllerClient close failed", e)
        } catch (e: IllegalStateException) {
            Log.error(TAG, "ControllerClient close failed", e)
        }
        scope.cancel()
    }

    private fun startDiscovery() {
        discoverJob?.cancel()
        discoverJob =
            scope.launch(Dispatchers.IO) {
                try {
                    discovery.discover().collectLatest { /* hosts accumulate in discovery.hosts */ }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SecurityException) {
                    Log.error(TAG, "Controller discovery failed", e)
                } catch (e: IOException) {
                    Log.error(TAG, "Controller discovery failed", e)
                } catch (e: IllegalStateException) {
                    Log.error(TAG, "Controller discovery failed", e)
                }
            }
    }

    private fun playRumble(rumble: RumbleFeedback) {
        // minSdk is 31 (S), so VibratorManager is always available.
        val manager = appContext.getSystemService(VibratorManager::class.java) ?: return
        val vibrator = manager.defaultVibrator
        val duration = rumble.durationMs.coerceIn(1, MAX_RUMBLE_MS).toLong()
        val amplitude =
            (rumble.highFreq.coerceIn(0f, 1f) * MAX_AMPLITUDE)
                .toInt()
                .coerceIn(1, MAX_AMPLITUDE)
        try {
            vibrator.vibrate(VibrationEffect.createOneShot(duration, amplitude))
        } catch (e: SecurityException) {
            Log.error(TAG, "Rumble vibration failed", e)
        } catch (e: IllegalArgumentException) {
            Log.error(TAG, "Rumble vibration failed", e)
        } catch (e: IllegalStateException) {
            Log.error(TAG, "Rumble vibration failed", e)
        }
    }

    private fun loadDeviceKey(hostId: String): ByteArray? = deviceKeys[hostId]?.copyOf()

    private fun saveDeviceKey(
        hostId: String,
        key: ByteArray,
    ) {
        // Refuse to persist a degenerate key: an empty key proves nothing and would
        // wedge the next session into the no-code path against a TV that forgot us.
        if (hostId.isBlank() || key.isEmpty()) return
        deviceKeys[hostId] = key.copyOf()
        scope.launch(Dispatchers.IO) {
            prefs.saveDeviceKey(hostId, key)
        }
    }

    /** Factory methods for creating a [PlayOnTvSession] off the main thread. */
    companion object {
        private const val MAX_RUMBLE_MS = 1_000
        private const val MAX_AMPLITUDE = 255

        /**
         * Loads the persisted sender id and device keys on [Dispatchers.IO] and
         * constructs a ready [PlayOnTvSession] without blocking the main thread.
         */
        suspend fun create(context: Context): PlayOnTvSession =
            withContext(Dispatchers.IO) {
                val prefs = HubPrefs(context)
                val senderId = prefs.getOrCreateSenderId()
                val keys = prefs.loadAllDeviceKeys()
                val (yuuName, yuuJson) = loadActiveYuuForJoin(context)
                PlayOnTvSession(
                    context = context,
                    senderId = senderId,
                    initialDeviceKeys = keys,
                    prefs = prefs,
                    defaultPlayerName = yuuName,
                    activeYuuConfigJson = yuuJson,
                )
            }

        private suspend fun loadActiveYuuForJoin(context: Context): Pair<String?, String?> =
            try {
                val repo = GamesHubRepository.get(context.applicationContext)
                val yuu = repo.yuus.getProfileYuu()
                val profileName =
                    repo.profile
                        .getProfile()
                        ?.displayName
                        ?.takeIf { it.isNotBlank() }
                val name = yuu?.name?.takeIf { it.isNotBlank() } ?: profileName
                val json = yuu?.config?.sanitized()?.encode()
                name to json
            } catch (e: CancellationException) {
                throw e
            } catch (e: GeneralSecurityException) {
                Log.error(TAG, "Keystore unavailable while loading active Yuu for Play on TV", e)
                null to null
            } catch (e: IOException) {
                Log.error(TAG, "I/O error loading active Yuu for Play on TV", e)
                null to null
            } catch (e: android.database.SQLException) {
                Log.error(TAG, "Could not load active Yuu for Play on TV", e)
                null to null
            } catch (e: IllegalStateException) {
                Log.error(TAG, "Could not load active Yuu for Play on TV", e)
                null to null
            }
    }
}
