package com.vayunmathur.home.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import com.vayunmathur.home.domain.ResolveGate
import com.vayunmathur.home.protocol.HomeCodec
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HomeFraming
import com.vayunmathur.home.protocol.HomeMessage
import com.vayunmathur.home.protocol.HubProvisionStatus
import com.vayunmathur.home.protocol.HubWifiProvision
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "HomeNetworking"

/** One hardware Matter hub found on the LAN, as resolved from its NSD advertisement. */
data class DiscoveredHub(
    val hubId: String,
    val name: String,
    val host: String,
    val port: Int,
    /** The mDNS instance name (defaults to [name] for a remembered hub). */
    val instanceName: String = name,
    /** Hub type from TXT `ht` (`hw` for dedicated hardware Matter hubs). */
    val hubType: String = HomeContract.HUB_TYPE_HARDWARE,
    /** Advertised protocol version from TXT `pv`. */
    val protocolVersion: Int = HomeContract.PROTOCOL_VERSION,
)

/** A resolve that has not answered in this long is abandoned and may be retried. */
private const val RESOLVE_TIMEOUT_MS = 10_000L

/**
 * The single networking entry point for :home.
 *
 * Every NSD browse, LAN hub socket, and BLE hub-provisioning session goes
 * through this class. Both phones and TVs are pure clients of the dedicated
 * Wi-Fi Matter hub (`firmware/matter-hub/`).
 *
 * Threading: every blocking socket operation (connect, read loop, framed
 * writes) runs on [ioDispatcher], never on the caller's thread.
 */
class Networking(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val bleProvisioner = HubBleProvisioner(appContext)

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /**
     * True when the platform refused local-network access (API 37+ missing
     * `ACCESS_LOCAL_NETWORK`), not when the network is empty.
     */
    private val _localNetworkBlocked = MutableStateFlow(false)
    val localNetworkBlocked: StateFlow<Boolean> = _localNetworkBlocked.asStateFlow()

    // --- NSD discovery (LAN Matter hubs) ---

    private val _hubs = MutableStateFlow<List<DiscoveredHub>>(emptyList())
    val hubs: StateFlow<List<DiscoveredHub>> = _hubs.asStateFlow()

    private val nsdLock = Any()
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var discoveryWanted: Boolean = false
    private val resolveQueue = NsdResolveQueue<NsdServiceInfo>(RESOLVE_TIMEOUT_MS)
    private var resolveWatchdog: Job? = null

    fun startDiscovery() {
        val manager =
            nsdManager ?: run {
                Log.status(TAG, "NsdManager unavailable; cannot discover hubs")
                return
            }
        var shouldWatch = false
        synchronized(nsdLock) {
            if (discoveryListener != null) return
            discoveryWanted = true
            val generation = resolveQueue.nextGeneration()
            val listener = createDiscoveryListener(manager, generation)
            discoveryListener = listener
            try {
                manager.discoverServices(HomeContract.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
                shouldWatch = true
            } catch (e: SecurityException) {
                _localNetworkBlocked.value = true
                discoveryListener = null
                discoveryWanted = false
                Log.status(TAG, "local network access refused for discovery", e)
            } catch (e: IllegalArgumentException) {
                discoveryListener = null
                shouldWatch = true
                Log.status(TAG, "discoverServices threw", e)
            }
        }
        if (shouldWatch) watchNetwork()
    }

    fun stopDiscovery() {
        stopDiscoveryInternal(clearWanted = true)
    }

    private fun stopDiscoveryInternal(clearWanted: Boolean) {
        val listener =
            synchronized(nsdLock) {
                if (clearWanted) discoveryWanted = false
                resolveQueue.nextGeneration()
                resolveWatchdog?.cancel()
                resolveWatchdog = null
                val current = discoveryListener
                discoveryListener = null
                current
            } ?: return
        runCatching { nsdManager?.stopServiceDiscovery(listener) }
    }

    /** Stops NSD discovery, drops stale hub entries, and starts a fresh browse. */
    fun restartDiscovery() {
        stopDiscoveryInternal(clearWanted = false)
        _hubs.value = emptyList()
        startDiscovery()
    }

    private fun createDiscoveryListener(
        manager: NsdManager,
        generation: Long,
    ): NsdManager.DiscoveryListener =
        object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                if (isCurrentGeneration(generation)) _localNetworkBlocked.value = false
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                enqueueResolve(manager, serviceInfo, generation)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val instance = serviceInfo.serviceName ?: return
                val removed = synchronized(nsdLock) { resolveQueue.remove(generation, instance) }
                if (!removed) return
                _hubs.update { hubs -> hubs.filter { it.instanceName != instance } }
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(
                serviceType: String,
                errorCode: Int,
            ) {
                synchronized(nsdLock) {
                    if (discoveryListener === this) discoveryListener = null
                }
                Log.status(TAG, "hub discovery start failed: $errorCode")
            }

            override fun onStopDiscoveryFailed(
                serviceType: String,
                errorCode: Int,
            ) = Unit
        }

    private fun isCurrentGeneration(generation: Long): Boolean =
        synchronized(nsdLock) { resolveQueue.isCurrentGeneration(generation) }

    private fun enqueueResolve(
        manager: NsdManager,
        found: NsdServiceInfo,
        generation: Long,
    ) {
        val instance = found.serviceName ?: return
        val next =
            synchronized(nsdLock) {
                resolveQueue.enqueue(generation, instance, found, SystemClock.elapsedRealtime())
            }
        if (next != null) startResolve(manager, next)
    }

    private fun startResolve(
        manager: NsdManager,
        active: NsdResolveQueue.ActiveResolve<NsdServiceInfo>,
    ) {
        armResolveWatchdog(manager, active)
        try {
            @Suppress("DEPRECATION")
            manager.resolveService(active.item, createResolveListener(manager, active))
        } catch (e: SecurityException) {
            _localNetworkBlocked.value = true
            Log.status(TAG, "local network access refused for resolve", e)
            finishResolve(manager, active, null)
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "resolveService threw for ${active.instance}", e)
            finishResolve(manager, active, null)
        }
    }

    private fun armResolveWatchdog(
        manager: NsdManager,
        active: NsdResolveQueue.ActiveResolve<NsdServiceInfo>,
    ) {
        val watchdog =
            scope.launch {
                delay(RESOLVE_TIMEOUT_MS)
                finishResolve(manager, active, null)
            }
        synchronized(nsdLock) {
            if (resolveQueue.isCurrentResolve(active.generation, active.id)) {
                resolveWatchdog?.cancel()
                resolveWatchdog = watchdog
            } else {
                watchdog.cancel()
            }
        }
    }

    private fun createResolveListener(
        manager: NsdManager,
        active: NsdResolveQueue.ActiveResolve<NsdServiceInfo>,
    ): NsdManager.ResolveListener =
        object : NsdManager.ResolveListener {
            override fun onServiceResolved(resolved: NsdServiceInfo) {
                finishResolve(manager, active, resolved.serviceName)
                if (!isCurrentGeneration(active.generation)) return
                val hub = parseResolvedHub(resolved, active.instance) ?: return
                _hubs.update { hubs -> (hubs.filter { it.hubId != hub.hubId } + hub).sortedBy { it.name } }
            }

            override fun onResolveFailed(
                serviceInfo: NsdServiceInfo,
                errorCode: Int,
            ) {
                finishResolve(manager, active, serviceInfo.serviceName)
                Log.status(TAG, "hub resolve failed for ${serviceInfo.serviceName}: $errorCode")
            }
        }

    private fun finishResolve(
        manager: NsdManager,
        active: NsdResolveQueue.ActiveResolve<NsdServiceInfo>,
        resolvedInstance: String?,
    ) {
        val next =
            synchronized(nsdLock) {
                val (wasActive, polled) =
                    resolveQueue.finish(
                        gen = active.generation,
                        resolveId = active.id,
                        claimedInstance = active.instance,
                        resolvedInstance = resolvedInstance,
                    )
                if (wasActive) {
                    resolveWatchdog?.cancel()
                    resolveWatchdog = null
                }
                polled
            }
        if (next != null) startResolve(manager, next)
    }

    private fun parseResolvedHub(
        resolved: NsdServiceInfo,
        fallbackInstance: String,
    ): DiscoveredHub? {
        @Suppress("DEPRECATION")
        val host = resolved.host?.hostAddress ?: return null
        val port = resolved.port.takeIf { it in MIN_PORT..MAX_PORT } ?: return null
        val attrs = resolved.attributes.orEmpty()
        val resolvedName = resolved.serviceName ?: fallbackInstance
        val hubId = attrs[HomeContract.TXT_HUB_ID]?.decodeToString()?.takeIf { it.isNotBlank() } ?: resolvedName
        val name = attrs[HomeContract.TXT_NAME]?.decodeToString()?.takeIf { it.isNotBlank() } ?: resolvedName
        val hubType =
            attrs[HomeContract.TXT_HUB_TYPE]?.decodeToString()?.takeIf { it.isNotBlank() }
                ?: HomeContract.HUB_TYPE_HARDWARE
        val version =
            attrs[HomeContract.TXT_VERSION]?.decodeToString()?.toIntOrNull()
                ?: HomeContract.PROTOCOL_VERSION
        return DiscoveredHub(
            hubId = hubId,
            name = name,
            host = host,
            port = port,
            instanceName = resolvedName,
            hubType = hubType,
            protocolVersion = version,
        )
    }

    // --- BLE Wi-Fi provisioning (first-boot setup of a Wi-Fi-only hub) ---

    val bleHubs: StateFlow<List<BleHubCandidate>> get() = bleProvisioner.candidates
    val bleScanning: StateFlow<Boolean> get() = bleProvisioner.scanning
    val bleProvisionStatus: StateFlow<HubProvisionStatus?> get() = bleProvisioner.provisionStatus

    fun isBluetoothReady(): Boolean = bleProvisioner.isBluetoothReady()

    fun startBleHubScan() = bleProvisioner.startScan()

    fun stopBleHubScan() = bleProvisioner.stopScan()

    fun stopBleHubSetup() = bleProvisioner.stopSetup()

    fun provisionHubWifi(
        address: String,
        request: HubWifiProvision,
    ) = bleProvisioner.provision(address, request)

    fun clearBleProvisionStatus() = bleProvisioner.clearStatus()

    // --- Network-change restart ---

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var activeNetwork: Network? = null

    private fun watchNetwork() {
        val connectivity =
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback =
            synchronized(nsdLock) {
                if (networkCallback != null) return
                activeNetwork = runCatching { connectivity.activeNetwork }.getOrNull()
                val created =
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) = onNetworkAvailable(network)

                        override fun onLost(network: Network) = onNetworkLost(network)
                    }
                networkCallback = created
                created
            }
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
            .onFailure {
                synchronized(nsdLock) {
                    if (networkCallback === callback) {
                        networkCallback = null
                        activeNetwork = null
                    }
                }
                Log.status(TAG, "could not watch for network changes", it)
            }
    }

    private fun onNetworkAvailable(network: Network) {
        val shouldRestart =
            synchronized(nsdLock) {
                val previous = activeNetwork
                activeNetwork = network
                previous != network && discoveryWanted
            }
        if (shouldRestart) {
            Log.status(TAG, "network changed; restarting hub discovery")
            restartDiscovery()
        }
    }

    private fun onNetworkLost(network: Network) {
        val wasWanted =
            synchronized(nsdLock) {
                if (activeNetwork != network) return@synchronized false
                activeNetwork = null
                discoveryWanted
            }
        if (wasWanted) {
            Log.status(TAG, "active network lost; pausing hub discovery until network returns")
            stopDiscoveryInternal(clearWanted = false)
            _hubs.value = emptyList()
        }
    }

    private fun unwatchNetwork() {
        val callback =
            synchronized(nsdLock) {
                activeNetwork = null
                val current = networkCallback
                networkCallback = null
                current
            } ?: return
        val connectivity =
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { connectivity.unregisterNetworkCallback(callback) }
    }

    // --- Client socket ---

    /**
     * Connects to a hub on [ioDispatcher], never on the caller's thread.
     * Cancelling the calling coroutine closes the socket so a blocked connect
     * does not outlive it.
     */
    suspend fun connect(hub: DiscoveredHub): HubConnection {
        if (hub.host.isBlank() || hub.port !in MIN_PORT..MAX_PORT) {
            throw IOException("Invalid hub address ${hub.host}:${hub.port}")
        }
        return suspendCancellableCoroutine { cont ->
            val socket = Socket()
            val job =
                scope.launch(ioDispatcher) {
                    try {
                        socket.connect(InetSocketAddress(hub.host, hub.port), HomeContract.CONNECT_TIMEOUT_MS)
                        if (cont.isActive) {
                            cont.resume(HubConnection(socket, scope, ioDispatcher))
                        } else {
                            runCatching { socket.close() }
                        }
                    } catch (e: SecurityException) {
                        _localNetworkBlocked.value = true
                        runCatching { socket.close() }
                        if (cont.isActive) cont.resumeWithException(e)
                    } catch (e: IOException) {
                        runCatching { socket.close() }
                        if (cont.isActive) cont.resumeWithException(e)
                    } catch (e: IllegalArgumentException) {
                        runCatching { socket.close() }
                        if (cont.isActive) {
                            cont.resumeWithException(IOException("Invalid hub address ${hub.host}:${hub.port}", e))
                        }
                    } catch (e: Throwable) {
                        runCatching { socket.close() }
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                }
            job.invokeOnCompletion { cause ->
                if (cont.isActive) {
                    runCatching { socket.close() }
                    cont.resumeWithException(IOException("Networking closed", cause))
                }
            }
            cont.invokeOnCancellation {
                runCatching { socket.close() }
                job.cancel()
            }
        }
    }

    fun close() {
        stopDiscovery()
        bleProvisioner.close()
        unwatchNetwork()
        scope.cancel()
    }

    private companion object {
        const val MIN_PORT = 1
        const val MAX_PORT = 65_535
    }
}

/**
 * One framed message connection to a Matter hub. Incoming messages land on
 * [incoming]; [send] writes one framed message on [ioDispatcher].
 */
class HubConnection internal constructor(
    private val socket: Socket,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val output = DataOutputStream(socket.getOutputStream().buffered())
    private val sendMutex = Mutex()
    private val readingStarted = AtomicBoolean(false)
    private val closedNotified = AtomicBoolean(false)

    private val _incoming = MutableSharedFlow<HomeMessage>(extraBufferCapacity = 64)
    val incoming: SharedFlow<HomeMessage> = _incoming.asSharedFlow()

    private var readerJob: Job? = null
    private var pingJob: Job? = null

    val isClosed: Boolean get() = socket.isClosed

    fun startReading(onClosed: () -> Unit = {}) {
        if (!readingStarted.compareAndSet(false, true)) return
        val reader =
            scope.launch {
                try {
                    socket.tcpNoDelay = true
                    socket.soTimeout = HomeContract.READ_TIMEOUT_MS
                    var open = true
                    while (open && isActive && !socket.isClosed) {
                        val body = HomeFraming.read({ input.readInt() }, { input.readFully(it) })
                        if (body == null) {
                            open = false
                        } else {
                            val message = HomeCodec.decode(body)
                            if (message != null) _incoming.emit(message)
                            if (message is HomeMessage.Bye) open = false
                        }
                    }
                } catch (e: IOException) {
                    Log.status(TAG, "hub connection closed: ${e.message}")
                } catch (e: IllegalArgumentException) {
                    Log.status(TAG, "invalid frame from hub: ${e.message}")
                } finally {
                    close()
                }
            }
        readerJob = reader
        reader.invokeOnCompletion {
            close()
            if (closedNotified.compareAndSet(false, true)) {
                onClosed()
            }
        }
        if (reader.isActive && !socket.isClosed) {
            pingJob =
                scope.launch {
                    var nonce = 0L
                    while (isActive && !socket.isClosed) {
                        delay(HomeContract.PING_INTERVAL_MS)
                        if (socket.isClosed) break
                        send(HomeMessage.Ping(++nonce))
                    }
                }
        }
    }

    /** Writes one framed message on [ioDispatcher]; frames never interleave. */
    suspend fun send(message: HomeMessage): Boolean {
        if (socket.isClosed) return false
        return withContext(ioDispatcher) {
            sendMutex.withLock {
                if (socket.isClosed) return@withLock false
                try {
                    output.write(HomeFraming.encode(HomeCodec.encode(message)))
                    output.flush()
                    true
                } catch (e: IOException) {
                    Log.status(TAG, "hub send failed: ${e.message}")
                    close()
                    false
                } catch (e: IllegalArgumentException) {
                    Log.status(TAG, "refusing to send invalid frame: ${e.message}")
                    false
                }
            }
        }
    }

    fun close() {
        pingJob?.cancel()
        readerJob?.cancel()
        runCatching { socket.close() }
    }
}

/**
 * Serializes NSD resolves and binds each in-flight resolve to a monotonic token
 * so a late Android NSD callback from a timed-out resolve can never cancel the
 * next resolve's watchdog or start two resolves concurrently.
 */
internal class NsdResolveQueue<T>(
    timeoutMs: Long,
) {
    data class ActiveResolve<T>(
        val id: Long,
        val generation: Long,
        val instance: String,
        val item: T,
    )

    private val gate = ResolveGate(timeoutMs)
    private val queue = ArrayDeque<Pair<String, T>>()
    private var generation: Long = 0L
    private var nextResolveId: Long = 0L
    private var inFlightId: Long = 0L

    fun nextGeneration(): Long {
        generation++
        inFlightId = 0L
        gate.clear()
        queue.clear()
        return generation
    }

    fun isCurrentGeneration(gen: Long): Boolean = gen == generation

    fun isCurrentResolve(
        gen: Long,
        resolveId: Long,
    ): Boolean = gen == generation && inFlightId == resolveId && resolveId != 0L

    fun enqueue(
        gen: Long,
        instance: String,
        item: T,
        nowMs: Long,
    ): ActiveResolve<T>? {
        if (gen != generation) return null
        if (!gate.claim(instance, nowMs)) return null
        queue.addLast(instance to item)
        return pollNextLocked(gen)
    }

    fun remove(
        gen: Long,
        instance: String,
    ): Boolean {
        if (gen != generation) return false
        gate.release(instance)
        queue.removeAll { it.first == instance }
        return true
    }

    fun finish(
        gen: Long,
        resolveId: Long,
        claimedInstance: String?,
        resolvedInstance: String? = null,
    ): Pair<Boolean, ActiveResolve<T>?> {
        if (gen == generation) {
            gate.release(claimedInstance)
            if (resolvedInstance != null && resolvedInstance != claimedInstance) {
                gate.release(resolvedInstance)
            }
        }
        if (gen != generation || inFlightId != resolveId || resolveId == 0L) {
            return false to null
        }
        inFlightId = 0L
        return true to pollNextLocked(gen)
    }

    private fun pollNextLocked(gen: Long): ActiveResolve<T>? {
        if (gen != generation || inFlightId != 0L) return null
        val (instance, item) = queue.removeFirstOrNull() ?: return null
        val id = ++nextResolveId
        inFlightId = id
        return ActiveResolve(id, gen, instance, item)
    }
}
