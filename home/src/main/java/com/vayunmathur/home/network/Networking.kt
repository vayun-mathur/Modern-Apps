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
import java.net.InetSocketAddress
import java.net.Socket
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

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val resolveGate = ResolveGate(RESOLVE_TIMEOUT_MS)

    fun startDiscovery() {
        val manager =
            nsdManager ?: run {
                Log.status(TAG, "NsdManager unavailable; cannot discover hubs")
                return
            }
        if (discoveryListener != null) return
        watchNetwork()
        val listener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {
                    _localNetworkBlocked.value = false
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    resolve(manager, serviceInfo)
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    resolveGate.release(serviceInfo.serviceName)
                    _hubs.update { hubs -> hubs.filter { it.instanceName != serviceInfo.serviceName } }
                }

                override fun onDiscoveryStopped(serviceType: String) = Unit

                override fun onStartDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int,
                ) {
                    if (discoveryListener === this) discoveryListener = null
                    Log.status(TAG, "hub discovery start failed: $errorCode")
                }

                override fun onStopDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int,
                ) = Unit
            }
        discoveryListener = listener
        try {
            manager.discoverServices(HomeContract.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: SecurityException) {
            _localNetworkBlocked.value = true
            discoveryListener = null
            Log.status(TAG, "local network access refused for discovery", e)
        } catch (e: IllegalArgumentException) {
            discoveryListener = null
            Log.status(TAG, "discoverServices threw", e)
        }
    }

    fun stopDiscovery() {
        resolveGate.clear()
        val listener = discoveryListener ?: return
        discoveryListener = null
        runCatching { nsdManager?.stopServiceDiscovery(listener) }
    }

    private fun resolve(
        manager: NsdManager,
        found: NsdServiceInfo,
    ) {
        val instance = found.serviceName ?: return
        if (!resolveGate.claim(instance, SystemClock.elapsedRealtime())) return
        try {
            @Suppress("DEPRECATION")
            manager.resolveService(
                found,
                object : NsdManager.ResolveListener {
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        resolveGate.release(resolved.serviceName)
                        val host = resolved.host?.hostAddress ?: return
                        val port = resolved.port.takeIf { it > 0 } ?: return
                        val attrs = resolved.attributes
                        val hubId = attrs[HomeContract.TXT_HUB_ID]?.decodeToString() ?: resolved.serviceName
                        val name = attrs[HomeContract.TXT_NAME]?.decodeToString() ?: resolved.serviceName
                        val hubType =
                            attrs[HomeContract.TXT_HUB_TYPE]?.decodeToString()
                                ?: HomeContract.HUB_TYPE_HARDWARE
                        val version =
                            attrs[HomeContract.TXT_VERSION]?.decodeToString()?.toIntOrNull()
                                ?: HomeContract.PROTOCOL_VERSION
                        val hub =
                            DiscoveredHub(
                                hubId = hubId,
                                name = name,
                                host = host,
                                port = port,
                                instanceName = resolved.serviceName ?: instance,
                                hubType = hubType,
                                protocolVersion = version,
                            )
                        _hubs.update { hubs -> (hubs.filter { it.hubId != hubId } + hub).sortedBy { it.name } }
                    }

                    override fun onResolveFailed(
                        serviceInfo: NsdServiceInfo,
                        errorCode: Int,
                    ) {
                        resolveGate.release(serviceInfo.serviceName)
                        Log.status(TAG, "hub resolve failed for ${serviceInfo.serviceName}: $errorCode")
                    }
                },
            )
        } catch (e: SecurityException) {
            resolveGate.release(instance)
            _localNetworkBlocked.value = true
            Log.status(TAG, "local network access refused for resolve", e)
        } catch (e: IllegalArgumentException) {
            resolveGate.release(instance)
            Log.status(TAG, "resolveService threw for $instance", e)
        }
    }

    // --- BLE Wi-Fi provisioning (first-boot setup of a Wi-Fi-only hub) ---

    val bleHubs: StateFlow<List<BleHubCandidate>> get() = bleProvisioner.candidates
    val bleScanning: StateFlow<Boolean> get() = bleProvisioner.scanning
    val bleProvisionStatus: StateFlow<HubProvisionStatus?> get() = bleProvisioner.provisionStatus

    fun isBluetoothReady(): Boolean = bleProvisioner.isBluetoothReady()

    fun startBleHubScan() = bleProvisioner.startScan()

    fun stopBleHubScan() = bleProvisioner.stopScan()

    fun provisionHubWifi(
        address: String,
        request: HubWifiProvision,
    ) = bleProvisioner.provision(address, request)

    fun clearBleProvisionStatus() = bleProvisioner.clearStatus()

    // --- Network-change restart ---

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private fun watchNetwork() {
        if (networkCallback != null) return
        val connectivity =
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = restartOnNewNetwork()

                override fun onLost(network: Network) = restartOnNewNetwork()
            }
        networkCallback = callback
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
            .onFailure {
                networkCallback = null
                Log.status(TAG, "could not watch for network changes", it)
            }
    }

    private fun restartOnNewNetwork() {
        if (discoveryListener != null) {
            Log.status(TAG, "network changed; restarting hub discovery")
            stopDiscovery()
            _hubs.value = emptyList()
            startDiscovery()
        }
    }

    private fun unwatchNetwork() {
        val callback = networkCallback ?: return
        networkCallback = null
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
    suspend fun connect(hub: DiscoveredHub): HubConnection =
        suspendCancellableCoroutine { cont ->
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
                    } catch (e: java.io.IOException) {
                        runCatching { socket.close() }
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                }
            cont.invokeOnCancellation {
                runCatching { socket.close() }
                job.cancel()
            }
        }

    fun close() {
        stopDiscovery()
        bleProvisioner.close()
        unwatchNetwork()
        scope.cancel()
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

    private val _incoming = MutableSharedFlow<HomeMessage>(extraBufferCapacity = 64)
    val incoming: SharedFlow<HomeMessage> = _incoming.asSharedFlow()

    private var readerJob: Job? = null
    private var pingJob: Job? = null

    val isClosed: Boolean get() = socket.isClosed

    fun startReading(onClosed: () -> Unit = {}) {
        pingJob =
            scope.launch {
                var nonce = 0L
                while (isActive && !socket.isClosed) {
                    delay(HomeContract.PING_INTERVAL_MS)
                    if (socket.isClosed) break
                    send(HomeMessage.Ping(++nonce))
                }
            }
        readerJob =
            scope.launch {
                socket.tcpNoDelay = true
                socket.soTimeout = HomeContract.READ_TIMEOUT_MS
                try {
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
                } catch (e: java.io.IOException) {
                    Log.status(TAG, "hub connection closed: ${e.message}")
                } finally {
                    close()
                    onClosed()
                }
            }
    }

    /** Writes one framed message on [ioDispatcher]; frames never interleave. */
    suspend fun send(message: HomeMessage) {
        if (socket.isClosed) return
        withContext(ioDispatcher) {
            sendMutex.withLock {
                if (socket.isClosed) return@withLock
                runCatching {
                    output.write(HomeFraming.encode(HomeCodec.encode(message)))
                    output.flush()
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
