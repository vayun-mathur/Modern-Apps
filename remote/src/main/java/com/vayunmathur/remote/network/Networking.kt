package com.vayunmathur.remote.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import com.vayunmathur.library.log.Log
import com.vayunmathur.remote.data.RemotePrefs
import com.vayunmathur.remote.domain.ConnectionStatus
import com.vayunmathur.remote.domain.DiscoveredTv
import com.vayunmathur.remote.domain.HostValidation
import com.vayunmathur.remote.domain.PairingPhase
import com.vayunmathur.remote.domain.PairingUiState
import com.vayunmathur.remote.domain.ReconnectPolicy
import com.vayunmathur.remote.domain.RemoteProtocol
import com.vayunmathur.remote.domain.ResolveGate
import com.vayunmathur.remote.domain.SavedTv
import com.vayunmathur.remote.domain.TvSessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException

private const val TAG = "RemoteNetworking"
private const val RESOLVE_TIMEOUT_MS = 10_000L
private const val REFRESH_BURST_MS = 2_000L
private const val VOLUME_PULSE_MS = 40L

/**
 * Single public networking entry point for `:remote`.
 *
 * Owns `_androidtvremote2._tcp.` NSD discovery, the persistent RSA-2048 client identity,
 * port-6467 pairing sessions, and port-6466 mTLS remote sessions with bounded reconnect.
 */
class Networking(
    context: Context,
    private val prefs: RemotePrefs,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val connectivityManager: ConnectivityManager? =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val identityMutex = Mutex()
    private var cachedIdentity: ClientIdentity? = null

    private val _localNetworkBlocked = MutableStateFlow(false)
    val localNetworkBlocked: StateFlow<Boolean> = _localNetworkBlocked.asStateFlow()

    /** True only during an active initial/manual refresh burst, not passive NSD listening. */
    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _discoveredTvs = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    val discoveredTvs: StateFlow<List<DiscoveredTv>> = _discoveredTvs.asStateFlow()

    private val _sessionState = MutableStateFlow(TvSessionState())
    val sessionState: StateFlow<TvSessionState> = _sessionState.asStateFlow()

    private val _pairingState = MutableStateFlow(PairingUiState())
    val pairingState: StateFlow<PairingUiState> = _pairingState.asStateFlow()

    private val nsdLock = Any()
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var discoveryWanted = false
    private val resolveGate = ResolveGate(RESOLVE_TIMEOUT_MS)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var refreshBurstJob: Job? = null

    private var remoteJob: Job? = null
    private var activeClient: AndroidTvRemoteClient? = null

    private val pairingLock = Any()
    private var pairingClient: AndroidTvPairingClient? = null
    private var pairingJob: Job? = null

    fun startDiscovery() {
        val manager =
            nsdManager ?: run {
                Log.status(TAG, "NsdManager unavailable; cannot scan for Google TVs")
                return
            }
        var shouldWatch = false
        synchronized(nsdLock) {
            if (discoveryListener != null) return
            discoveryWanted = true
            val listener = createDiscoveryListener(manager)
            discoveryListener = listener
            try {
                manager.discoverServices(RemoteProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
                _localNetworkBlocked.value = false
                shouldWatch = true
            } catch (e: SecurityException) {
                _localNetworkBlocked.value = true
                _isRefreshing.value = false
                discoveryListener = null
                discoveryWanted = false
                Log.status(TAG, "Local network access refused during NSD scan", e)
            } catch (e: IllegalArgumentException) {
                discoveryListener = null
                _isRefreshing.value = false
                Log.status(TAG, "discoverServices failed", e)
            }
        }
        if (shouldWatch) {
            watchNetwork()
            if (_discoveredTvs.value.isEmpty()) pulseRefreshIndicator()
        }
    }

    fun restartDiscovery() {
        stopDiscoveryInternal(clearWanted = false)
        _discoveredTvs.value = emptyList()
        pulseRefreshIndicator()
        startDiscovery()
    }

    fun stopDiscovery() {
        refreshBurstJob?.cancel()
        refreshBurstJob = null
        _isRefreshing.value = false
        stopDiscoveryInternal(clearWanted = true)
        unwatchNetwork()
    }

    private fun pulseRefreshIndicator() {
        refreshBurstJob?.cancel()
        _isRefreshing.value = true
        refreshBurstJob =
            scope.launch {
                delay(REFRESH_BURST_MS)
                _isRefreshing.value = false
            }
    }

    fun connect(tv: SavedTv) {
        disconnect()
        _sessionState.value =
            TvSessionState(
                deviceId = tv.id,
                status = ConnectionStatus.CONNECTING,
            )
        remoteJob =
            scope.launch {
                val identity = loadOrCreateIdentity()
                val info =
                    RemoteProtocol.DeviceInfo(
                        model = Build.MODEL.orEmpty().ifBlank { "Phone" },
                        vendor = Build.MANUFACTURER.orEmpty().ifBlank { "Modern Apps" },
                    )
                var attempt = 0
                var keepGoing = true
                while (isActive && keepGoing) {
                    val client = AndroidTvRemoteClient(identity, info)
                    activeClient = client
                    val reason =
                        client.runLoop(
                            host = tv.host,
                            port = tv.port,
                            expectedCertSha256Hex = tv.certSha256Hex,
                        ) { event ->
                            handleSessionEvent(tv.id, event)
                        }
                    activeClient = null
                    when (reason) {
                        RemoteDisconnectReason.CLOSED_BY_CALLER -> keepGoing = false
                        RemoteDisconnectReason.CERT_MISMATCH -> {
                            _sessionState.update { it.copy(status = ConnectionStatus.CERT_MISMATCH) }
                            keepGoing = false
                        }
                        RemoteDisconnectReason.PAIRING_REQUIRED -> {
                            _sessionState.update { it.copy(status = ConnectionStatus.PAIRING_REQUIRED) }
                            keepGoing = false
                        }
                        RemoteDisconnectReason.NETWORK_ERROR -> {
                            if (_sessionState.value.status == ConnectionStatus.CONNECTED) attempt = 0
                            _sessionState.update { it.copy(status = ConnectionStatus.RECONNECTING) }
                            delay(ReconnectPolicy.delayMs(attempt++))
                        }
                    }
                }
            }
    }

    fun disconnect() {
        remoteJob?.cancel()
        remoteJob = null
        activeClient?.close()
        activeClient = null
        _sessionState.value = TvSessionState()
    }

    fun sendKey(
        keyCode: Int,
        direction: RemoteProtocol.KeyDirection = RemoteProtocol.KeyDirection.SHORT,
    ) {
        val client = activeClient ?: return
        scope.launch {
            client.sendKey(keyCode, direction)
        }
    }

    /** Sends a real key-down + 40 ms + key-up pulse so CEC and Google TV volume handlers accept it. */
    fun sendVolumeKey(keyCode: Int) {
        val client = activeClient ?: return
        scope.launch {
            client.sendKey(keyCode, RemoteProtocol.KeyDirection.START_LONG)
            delay(VOLUME_PULSE_MS)
            client.sendKey(keyCode, RemoteProtocol.KeyDirection.END_LONG)
        }
    }

    suspend fun sendText(text: String): Boolean =
        withContext(ioDispatcher) {
            val client = activeClient ?: return@withContext false
            client.sendText(text, _sessionState.value.ime)
        }

    suspend fun launchApp(appLink: String): Boolean =
        withContext(ioDispatcher) {
            val client = activeClient ?: return@withContext false
            client.launchApp(appLink)
        }

    fun startPairing(
        host: String,
        remotePort: Int,
        displayName: String,
    ) {
        val previousClient = detachPairingSession()
        val pairingPort = HostValidation.pairingPortFor(remotePort)
        _pairingState.value =
            PairingUiState(
                host = host,
                remotePort = remotePort,
                name = displayName.ifBlank { host },
                phase = PairingPhase.CONNECTING,
            )
        pairingJob =
            scope.launch {
                previousClient?.close()
                try {
                    val identity = loadOrCreateIdentity()
                    val clientName = Build.MODEL.orEmpty().ifBlank { "Modern Apps Remote" }
                    val client = AndroidTvPairingClient(identity, clientName)
                    synchronized(pairingLock) { pairingClient = client }
                    val serverName = client.openAndRequestCode(host, pairingPort)
                    _pairingState.update {
                        it.copy(
                            name = it.name.ifBlank { serverName.ifBlank { host } },
                            phase = PairingPhase.AWAITING_CODE,
                            errorDetail = "",
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SecurityException) {
                    _localNetworkBlocked.value = true
                    _pairingState.update {
                        it.copy(
                            phase = PairingPhase.FAILED,
                            errorDetail = e.message ?: "Local network permission denied",
                        )
                    }
                } catch (e: IOException) {
                    Log.status(TAG, "Pairing start failed for $host:$pairingPort", e)
                    _pairingState.update {
                        it.copy(
                            phase = PairingPhase.FAILED,
                            errorDetail = e.message ?: "Could not reach TV",
                        )
                    }
                } catch (e: GeneralSecurityException) {
                    Log.status(TAG, "Pairing TLS setup failed for $host:$pairingPort", e)
                    _pairingState.update {
                        it.copy(
                            phase = PairingPhase.FAILED,
                            errorDetail = e.message ?: "TLS setup failed",
                        )
                    }
                }
            }
    }

    /** Verifies [rawCode] on [ioDispatcher] and returns the newly paired [SavedTv] on success. */
    suspend fun submitPairingCode(rawCode: String): SavedTv? =
        withContext(ioDispatcher) {
            val snapshot = _pairingState.value
            _pairingState.update { it.copy(phase = PairingPhase.VERIFYING, errorDetail = "") }
            val client = synchronized(pairingLock) { pairingClient }
            if (client == null) {
                _pairingState.update {
                    it.copy(phase = PairingPhase.FAILED, errorDetail = "Pairing session expired")
                }
                return@withContext null
            }
            when (val result = client.submitCode(rawCode)) {
                is PairingSubmitResult.Success -> {
                    synchronized(pairingLock) {
                        if (pairingClient === client) pairingClient = null
                    }
                    val tvName = snapshot.name.ifBlank { result.completion.serverName.ifBlank { snapshot.host } }
                    val tv =
                        SavedTv(
                            id = HostValidation.deviceIdFor(snapshot.host, snapshot.remotePort),
                            name = tvName,
                            host = snapshot.host,
                            port = snapshot.remotePort,
                            certSha256Hex = result.completion.serverCertSha256Hex,
                            lastConnectedAtMs = System.currentTimeMillis(),
                        )
                    prefs.upsertSavedTv(tv)
                    _pairingState.update {
                        it.copy(phase = PairingPhase.SUCCEEDED, pairedTvId = tv.id, name = tvName)
                    }
                    tv
                }
                PairingSubmitResult.BadCode -> {
                    _pairingState.update { it.copy(phase = PairingPhase.BAD_CODE) }
                    null
                }
                is PairingSubmitResult.Failed -> {
                    synchronized(pairingLock) {
                        if (pairingClient === client) pairingClient = null
                    }
                    client.close()
                    _pairingState.update {
                        it.copy(phase = PairingPhase.FAILED, errorDetail = result.message)
                    }
                    null
                }
            }
        }

    fun cancelPairing() {
        val old = detachPairingSession()
        if (old != null) scope.launch { old.close() }
        _pairingState.value = PairingUiState()
    }

    fun shutdown() {
        stopDiscovery()
        disconnect()
        val old = detachPairingSession()
        old?.close()
        scope.cancel()
    }

    private fun detachPairingSession(): AndroidTvPairingClient? {
        pairingJob?.cancel()
        pairingJob = null
        return synchronized(pairingLock) {
            pairingClient.also { pairingClient = null }
        }
    }

    private fun handleSessionEvent(
        deviceId: String,
        event: RemoteSessionEvent,
    ) {
        when (event) {
            RemoteSessionEvent.Ready ->
                _sessionState.update {
                    if (it.deviceId == deviceId) it.copy(status = ConnectionStatus.CONNECTED) else it
                }
            is RemoteSessionEvent.PowerChanged ->
                _sessionState.update {
                    if (it.deviceId == deviceId) it.copy(poweredOn = event.poweredOn) else it
                }
            is RemoteSessionEvent.VolumeChanged -> {
                Log.status(
                    TAG,
                    "TV volume level=${event.volume.level}/${event.volume.max} muted=${event.volume.muted}",
                )
                _sessionState.update {
                    if (it.deviceId == deviceId) it.copy(volume = event.volume) else it
                }
            }
            is RemoteSessionEvent.ImeUpdated ->
                _sessionState.update {
                    if (it.deviceId == deviceId) {
                        it.copy(
                            activeAppPackage = event.appPackage.ifBlank { it.activeAppPackage },
                            ime = event.ime,
                        )
                    } else {
                        it
                    }
                }
            is RemoteSessionEvent.KeyboardRequested ->
                _sessionState.update {
                    if (it.deviceId == deviceId) {
                        it.copy(
                            ime =
                                it.ime.copy(
                                    fieldCounter = event.fieldCounter,
                                    fieldLabel = event.label,
                                    fieldValue = event.value,
                                    keyboardRequested = true,
                                ),
                        )
                    } else {
                        it
                    }
                }
        }
    }

    private suspend fun loadOrCreateIdentity(): ClientIdentity =
        identityMutex.withLock {
            cachedIdentity?.let { return@withLock it }
            val restored = prefs.readClientIdentity()?.let(ClientIdentity::fromStored)
            if (restored != null) {
                cachedIdentity = restored
                return@withLock restored
            }
            val created = ClientIdentity.generate()
            prefs.saveClientIdentity(created.toStored())
            cachedIdentity = created
            created
        }

    private fun stopDiscoveryInternal(clearWanted: Boolean) {
        val listener =
            synchronized(nsdLock) {
                if (clearWanted) discoveryWanted = false
                resolveGate.clear()
                discoveryListener.also { discoveryListener = null }
            }
        if (listener != null) {
            runCatching { nsdManager?.stopServiceDiscovery(listener) }
        }
    }

    private fun createDiscoveryListener(manager: NsdManager): NsdManager.DiscoveryListener =
        object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(
                serviceType: String,
                errorCode: Int,
            ) {
                Log.status(TAG, "NSD start failed: $errorCode")
                _isRefreshing.value = false
                stopDiscoveryInternal(clearWanted = false)
            }

            override fun onStopDiscoveryFailed(
                serviceType: String,
                errorCode: Int,
            ) = Unit

            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                val instance = serviceInfo.serviceName ?: return
                if (!resolveGate.claim(instance, SystemClock.elapsedRealtime())) return
                resolveService(manager, serviceInfo, instance)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val instance = serviceInfo.serviceName ?: return
                resolveGate.release(instance)
                _discoveredTvs.update { list -> list.filterNot { it.instanceName == instance } }
            }
        }

    @Suppress("DEPRECATION")
    private fun resolveService(
        manager: NsdManager,
        serviceInfo: NsdServiceInfo,
        instance: String,
    ) {
        try {
            manager.resolveService(
                serviceInfo,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(
                        info: NsdServiceInfo,
                        errorCode: Int,
                    ) {
                        resolveGate.release(instance)
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        resolveGate.release(instance)
                        val host = info.host?.hostAddress ?: return
                        val port = info.port.takeIf { it > 0 } ?: RemoteProtocol.DEFAULT_REMOTE_PORT
                        val resolved =
                            DiscoveredTv(
                                instanceName = instance,
                                displayName = instance,
                                host = host,
                                port = port,
                            )
                        _discoveredTvs.update { list ->
                            (list.filterNot { it.instanceName == instance } + resolved)
                                .sortedBy { it.displayName.lowercase() }
                        }
                        _isRefreshing.value = false
                    }
                },
            )
        } catch (e: IllegalArgumentException) {
            resolveGate.release(instance)
            Log.status(TAG, "NSD resolve threw for $instance", e)
        } catch (e: SecurityException) {
            resolveGate.release(instance)
            _localNetworkBlocked.value = true
            Log.status(TAG, "NSD resolve refused for $instance", e)
        }
    }

    private fun watchNetwork() {
        val cm = connectivityManager ?: return
        synchronized(nsdLock) {
            if (networkCallback != null) return
            val callback =
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        val shouldRestart = synchronized(nsdLock) { discoveryWanted }
                        if (shouldRestart) restartDiscovery()
                    }
                }
            networkCallback = callback
            runCatching { cm.registerDefaultNetworkCallback(callback) }
        }
    }

    private fun unwatchNetwork() {
        val callback =
            synchronized(nsdLock) {
                networkCallback.also { networkCallback = null }
            } ?: return
        runCatching { connectivityManager?.unregisterNetworkCallback(callback) }
    }
}
