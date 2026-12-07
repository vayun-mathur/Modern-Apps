package com.vayunmathur.home.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import com.vayunmathur.home.domain.CommissionableNode
import com.vayunmathur.home.domain.MatterService
import com.vayunmathur.home.domain.OperationalNode
import com.vayunmathur.home.domain.ResolveGate
import com.vayunmathur.home.domain.parseCommissionable
import com.vayunmathur.home.domain.parseOperational
import com.vayunmathur.home.protocol.HomeCodec
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HomeFraming
import com.vayunmathur.home.protocol.HomeMessage
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

private const val TAG = "HomeNetworking"

/** One hub found on the LAN, as resolved from its NSD advertisement. */
data class DiscoveredHub(
    val hubId: String,
    val name: String,
    val host: String,
    val port: Int,
    /** The mDNS instance name (defaults to [name] for a remembered hub). */
    val instanceName: String = name,
)

/** A resolve that has not answered in this long is abandoned and may be retried. */
private const val RESOLVE_TIMEOUT_MS = 10_000L

/** One Matter node found on the LAN: parsed discovery plus where it was heard. */
sealed interface DiscoveredMatterNode {
    val instanceName: String
    val host: String
    val port: Int

    data class Commissionable(
        val node: CommissionableNode,
        override val host: String,
        override val port: Int,
    ) : DiscoveredMatterNode {
        override val instanceName: String get() = node.instanceName
    }

    data class Operational(
        val node: OperationalNode,
        override val host: String,
        override val port: Int,
    ) : DiscoveredMatterNode {
        override val instanceName: String get() = node.instanceName
    }
}

/**
 * The single networking entry point for :home.
 *
 * Every NSD registration/browse and every hub socket (server and client)
 * goes through this class. The LAN hub channel is plain TCP on the local
 * network with the `:home:protocol` framing; it never uses the pinned-TLS
 * `NetworkClient`, which exists for internet HTTPS and has no LAN role.
 * Open join: any phone on the same Wi-Fi can connect (the Kart model), so
 * no pairing code or credential is handled here.
 *
 * Threading: every blocking socket operation (bind, connect, read loop and
 * framed writes) runs on [ioDispatcher], never on the caller's thread.
 * [connect], [startServer], [HubConnection.send] and [HubServer.broadcast]
 * are suspending for that reason; callers keep UI state on their own scope
 * and read it back through flows. NSD registration/browse/resolve are
 * binder calls issued by the platform, not socket I/O.
 */
class Networking(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /**
     * True when the platform refused NSD, not when the network is empty.
     *
     * A flow (not a one-shot flag) so a UI collecting it learns about a refusal
     * that happens after it first read the value: on API 37+ a missing runtime
     * `ACCESS_LOCAL_NETWORK` grant makes NSD throw `SecurityException`, which
     * is otherwise indistinguishable from an empty network.
     */
    private val _localNetworkBlocked = MutableStateFlow(false)
    val localNetworkBlocked: StateFlow<Boolean> = _localNetworkBlocked.asStateFlow()

    /** True when advertising gave up after every instance name (the hub is invisible). */
    private val _advertiseFailed = MutableStateFlow(false)
    val advertiseFailed: StateFlow<Boolean> = _advertiseFailed.asStateFlow()

    // --- NSD advertisement (TV hub role) ---

    private var registrationListener: NsdManager.RegistrationListener? = null

    /** Bumped by [stopAdvertise] so a retry from a torn-down registration cannot resurrect it. */
    private var advertiseGeneration = 0

    private data class AdvertiseArgs(
        val hubId: String,
        val hubName: String,
        val port: Int,
    )

    private var lastAdvertise: AdvertiseArgs? = null

    /** The port the hub server bound, once [startServer] has run. */
    @Volatile
    var serverPort: Int = -1
        private set

    fun advertise(
        hubId: String,
        hubName: String,
        port: Int,
    ) {
        val manager =
            nsdManager ?: run {
                Log.status(TAG, "NsdManager unavailable; hub cannot advertise")
                return
            }
        stopAdvertise()
        val args = AdvertiseArgs(hubId, hubName, port)
        lastAdvertise = args
        watchNetwork()
        register(manager, args, attempt = 1)
    }

    /**
     * Register the [attempt]th candidate instance name, retrying under a
     * numbered variant on failure. Only the mDNS instance name varies: TXT
     * `fn` always carries the friendly name, which is what phones display.
     */
    private fun register(
        manager: NsdManager,
        args: AdvertiseArgs,
        attempt: Int,
    ) {
        val issuedAt = advertiseGeneration
        val info =
            NsdServiceInfo().apply {
                serviceName = HomeContract.hubInstanceName(args.hubName, attempt)
                serviceType = HomeContract.SERVICE_TYPE
                setPort(args.port)
                setAttribute(HomeContract.TXT_NAME, args.hubName)
                setAttribute(HomeContract.TXT_VERSION, HomeContract.PROTOCOL_VERSION.toString())
                setAttribute(HomeContract.TXT_HUB_ID, args.hubId)
            }
        val listener =
            object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                    _localNetworkBlocked.value = false
                    _advertiseFailed.value = false
                    Log.status(TAG, "hub advertised as ${serviceInfo.serviceName} on port ${args.port}")
                }

                override fun onRegistrationFailed(
                    serviceInfo: NsdServiceInfo,
                    errorCode: Int,
                ) {
                    if (issuedAt != advertiseGeneration) return
                    if (attempt >= HomeContract.MAX_INSTANCE_ATTEMPTS) {
                        Log.status(
                            TAG,
                            "hub advertise failed: $errorCode after $attempt names; hub is invisible",
                        )
                        registrationListener = null
                        _advertiseFailed.value = true
                        return
                    }
                    Log.status(TAG, "hub advertise failed: $errorCode; retrying under a new name")
                    register(manager, args, attempt + 1)
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit

                override fun onUnregistrationFailed(
                    serviceInfo: NsdServiceInfo,
                    errorCode: Int,
                ) = Unit
            }
        registrationListener = listener
        try {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: SecurityException) {
            _localNetworkBlocked.value = true
            registrationListener = null
            Log.status(TAG, "local network access refused for advertise", e)
        } catch (e: IllegalArgumentException) {
            registrationListener = null
            Log.status(TAG, "registerService threw", e)
        }
    }

    fun stopAdvertise() {
        advertiseGeneration++
        lastAdvertise = null
        val listener = registrationListener ?: return
        registrationListener = null
        runCatching { nsdManager?.unregisterService(listener) }
    }

    // --- NSD discovery (phone role) ---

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
                    // Clear the listener so a retry starts a fresh browse instead
                    // of no-opping on a listener the platform already refused.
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
                        val hub =
                            DiscoveredHub(hubId, name, host, port, instanceName = resolved.serviceName ?: instance)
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

    // --- Network-change restart (both roles) ---

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /**
     * A Wi-Fi change leaves a browse/registration bound to the old network:
     * restart whichever role is active on the new default network.
     */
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
        val manager = nsdManager ?: return
        if (discoveryListener != null) {
            Log.status(TAG, "network changed; restarting hub discovery")
            stopDiscovery()
            _hubs.value = emptyList()
            startDiscovery()
        }
        val args = lastAdvertise
        if (args != null && registrationListener != null) {
            Log.status(TAG, "network changed; re-advertising hub")
            val current = registrationListener
            registrationListener = null
            if (current != null) runCatching { manager.unregisterService(current) }
            register(manager, args, attempt = 1)
        }
    }

    private fun unwatchNetwork() {
        val callback = networkCallback ?: return
        networkCallback = null
        val connectivity =
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { connectivity.unregisterNetworkCallback(callback) }
    }

    // --- Sockets ---

    /** Starts the hub TCP server. Sessions arrive on [HubServer.sessions]. */
    suspend fun startServer(): HubServer =
        withContext(ioDispatcher) {
            val server = HubServer(scope, ioDispatcher)
            serverPort = server.port
            server
        }

    /**
     * Connects to a hub on [ioDispatcher], never on the caller's thread.
     * Throws when unreachable; the caller reports it. Cancelling the calling
     * coroutine closes the socket, so a blocked connect does not outlive it.
     */
    suspend fun connect(hub: DiscoveredHub): HubConnection =
        withContext(ioDispatcher) {
            val socket = Socket()
            val cancellation =
                currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                    if (cause is CancellationException) runCatching { socket.close() }
                }
            try {
                socket.connect(InetSocketAddress(hub.host, hub.port), HomeContract.CONNECT_TIMEOUT_MS)
            } catch (e: SecurityException) {
                // API 37+ Local Network Protection also gates plain local sockets.
                _localNetworkBlocked.value = true
                runCatching { socket.close() }
                throw e
            } catch (e: java.io.IOException) {
                runCatching { socket.close() }
                throw e
            } finally {
                cancellation?.dispose()
            }
            HubConnection(socket, scope, ioDispatcher)
        }

    // --- Matter mDNS discovery (hub role) ---
    //
    // Real Matter-over-Wi-Fi discovery over the same NSD machinery as the
    // LAN hub browse: commissionable `_matterc._udp` and operational
    // `_matter._tcp` advertisements are resolved, their TXT/instance data
    // is parsed by the pure domain parsers, and the results land on
    // [matterNodes]. No CHIP stack is involved in finding nodes.

    private val _matterNodes = MutableStateFlow<List<DiscoveredMatterNode>>(emptyList())
    val matterNodes: StateFlow<List<DiscoveredMatterNode>> = _matterNodes.asStateFlow()

    private val matterListeners = mutableListOf<NsdManager.DiscoveryListener>()

    fun startMatterDiscovery() {
        val manager =
            nsdManager ?: run {
                Log.status(TAG, "NsdManager unavailable; cannot discover Matter nodes")
                return
            }
        if (matterListeners.isNotEmpty()) return
        watchNetwork()
        listOf(MatterService.COMMISSIONABLE, MatterService.OPERATIONAL).forEach { serviceType ->
            val listener =
                object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(type: String) = Unit

                    override fun onServiceFound(serviceInfo: NsdServiceInfo) =
                        resolveMatter(manager, serviceType, serviceInfo)

                    override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                        _matterNodes.update { nodes ->
                            nodes.filter { it.instanceName != serviceInfo.serviceName }
                        }
                    }

                    override fun onDiscoveryStopped(type: String) = Unit

                    override fun onStartDiscoveryFailed(
                        type: String,
                        errorCode: Int,
                    ) {
                        matterListeners.remove(this)
                        Log.status(TAG, "Matter discovery start failed for $type: $errorCode")
                    }

                    override fun onStopDiscoveryFailed(
                        type: String,
                        errorCode: Int,
                    ) = Unit
                }
            matterListeners += listener
            try {
                manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            } catch (e: SecurityException) {
                _localNetworkBlocked.value = true
                matterListeners.remove(listener)
                Log.status(TAG, "local network access refused for Matter discovery", e)
            } catch (e: IllegalArgumentException) {
                matterListeners.remove(listener)
                Log.status(TAG, "discoverServices threw for $serviceType", e)
            }
        }
    }

    fun stopMatterDiscovery() {
        val listeners = matterListeners.toList()
        matterListeners.clear()
        listeners.forEach { listener -> runCatching { nsdManager?.stopServiceDiscovery(listener) } }
    }

    private fun resolveMatter(
        manager: NsdManager,
        serviceType: String,
        found: NsdServiceInfo,
    ) {
        try {
            @Suppress("DEPRECATION")
            manager.resolveService(
                found,
                object : NsdManager.ResolveListener {
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val host = resolved.host?.hostAddress ?: return
                        val instance = resolved.serviceName ?: return
                        val txt =
                            resolved.attributes.mapValues { (_, value) ->
                                value?.decodeToString() ?: ""
                            }
                        val discovered: DiscoveredMatterNode =
                            if (serviceType == MatterService.OPERATIONAL) {
                                val parsed = parseOperational(instance, txt) ?: return
                                DiscoveredMatterNode.Operational(parsed, host, resolved.port)
                            } else {
                                val parsed = parseCommissionable(instance, txt) ?: return
                                DiscoveredMatterNode.Commissionable(parsed, host, resolved.port)
                            }
                        _matterNodes.update { nodes ->
                            (nodes.filter { it.instanceName != instance } + discovered)
                                .sortedBy { it.instanceName }
                        }
                    }

                    override fun onResolveFailed(
                        serviceInfo: NsdServiceInfo,
                        errorCode: Int,
                    ) {
                        Log.status(TAG, "Matter resolve failed for ${serviceInfo.serviceName}: $errorCode")
                    }
                },
            )
        } catch (e: SecurityException) {
            _localNetworkBlocked.value = true
            Log.status(TAG, "local network access refused for Matter resolve", e)
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "Matter resolveService threw", e)
        }
    }

    fun close() {
        stopDiscovery()
        stopMatterDiscovery()
        stopAdvertise()
        unwatchNetwork()
        scope.cancel()
    }
}

/**
 * One framed message connection (either end of a hub session). Incoming
 * messages land on [incoming]; [send] writes one framed message.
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
        // Keepalive: both ends read with a 60 s timeout, so an idle session
        // (a phone sitting on a device screen, a TV in its screensaver)
        // would be torn down by the reader itself if nothing flowed. Ping
        // every PING_INTERVAL_MS; each owner answers with Pong (the hub in
        // HubController, the phone in HomeViewModel), which keeps both
        // directions inside the read bound for as long as the session lives.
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

/** The hub's listening socket: accepted phones arrive as [sessions]. */
class HubServer internal constructor(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val serverSocket = ServerSocket(0)

    /** The bound local port (chosen by the OS), advertised over NSD. */
    val port: Int get() = serverSocket.localPort

    private val _sessions = MutableSharedFlow<HubConnection>(extraBufferCapacity = 16)
    val sessions: SharedFlow<HubConnection> = _sessions.asSharedFlow()

    private val connections = mutableListOf<HubConnection>()

    private var acceptJob: Job? = null

    fun start() {
        acceptJob =
            scope.launch {
                try {
                    while (isActive && !serverSocket.isClosed) {
                        val accepted = serverSocket.accept()
                        val connection = HubConnection(accepted, scope, ioDispatcher)
                        synchronized(connections) { connections.add(connection) }
                        _sessions.emit(connection)
                    }
                } catch (e: java.io.IOException) {
                    if (!serverSocket.isClosed) Log.status(TAG, "hub accept loop ended: ${e.message}")
                }
            }
    }

    /** Sends [message] to every connected phone, each write on the IO dispatcher. */
    suspend fun broadcast(message: HomeMessage) {
        val targets = synchronized(connections) { connections.filter { !it.isClosed } }
        targets.forEach { it.send(message) }
    }

    /** How many phones are connected right now. */
    fun clientCount(): Int = synchronized(connections) { connections.count { !it.isClosed } }

    fun close() {
        acceptJob?.cancel()
        synchronized(connections) {
            connections.forEach { it.close() }
            connections.clear()
        }
        runCatching { serverSocket.close() }
    }
}
