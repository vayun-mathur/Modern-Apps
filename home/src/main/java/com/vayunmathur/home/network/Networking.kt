package com.vayunmathur.home.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.vayunmathur.home.protocol.HomeCodec
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HomeFraming
import com.vayunmathur.home.protocol.HomeMessage
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
)

/**
 * The single networking entry point for :home.
 *
 * Every NSD registration/browse and every hub socket (server and client)
 * goes through this class. The LAN hub channel is plain TCP on the local
 * network with the `:home:protocol` framing; it never uses the pinned-TLS
 * `NetworkClient`, which exists for internet HTTPS and has no LAN role.
 * Open join: any phone on the same Wi-Fi can connect (the Kart model), so
 * no pairing code or credential is handled here.
 */
class Networking(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** True when the platform refused NSD, not when the network is empty. */
    @Volatile
    var localNetworkBlocked: Boolean = false
        private set

    // --- NSD advertisement (TV hub role) ---

    private var registrationListener: NsdManager.RegistrationListener? = null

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
        val info =
            NsdServiceInfo().apply {
                serviceName = hubName
                serviceType = HomeContract.SERVICE_TYPE
                setPort(port)
                setAttribute(HomeContract.TXT_NAME, hubName)
                setAttribute(HomeContract.TXT_VERSION, HomeContract.PROTOCOL_VERSION.toString())
                setAttribute(HomeContract.TXT_HUB_ID, hubId)
            }
        val listener =
            object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                    Log.status(TAG, "hub advertised as ${serviceInfo.serviceName}")
                }

                override fun onRegistrationFailed(
                    serviceInfo: NsdServiceInfo,
                    errorCode: Int,
                ) {
                    Log.status(TAG, "hub advertise failed: $errorCode")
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
            localNetworkBlocked = true
            Log.status(TAG, "local network access refused for advertise", e)
        }
    }

    fun stopAdvertise() {
        val listener = registrationListener ?: return
        registrationListener = null
        runCatching { nsdManager?.unregisterService(listener) }
    }

    // --- NSD discovery (phone role) ---

    private val _hubs = MutableStateFlow<List<DiscoveredHub>>(emptyList())
    val hubs: StateFlow<List<DiscoveredHub>> = _hubs.asStateFlow()

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val resolvedNames = mutableSetOf<String>()

    fun startDiscovery() {
        val manager =
            nsdManager ?: run {
                Log.status(TAG, "NsdManager unavailable; cannot discover hubs")
                return
            }
        if (discoveryListener != null) return
        val listener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    resolve(manager, serviceInfo)
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    _hubs.update { hubs -> hubs.filter { it.name != serviceInfo.serviceName } }
                }

                override fun onDiscoveryStopped(serviceType: String) = Unit

                override fun onStartDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int,
                ) {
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
            localNetworkBlocked = true
            discoveryListener = null
            Log.status(TAG, "local network access refused for discovery", e)
        }
    }

    fun stopDiscovery() {
        val listener = discoveryListener ?: return
        discoveryListener = null
        runCatching { nsdManager?.stopServiceDiscovery(listener) }
    }

    private fun resolve(
        manager: NsdManager,
        found: NsdServiceInfo,
    ) {
        if (!resolvedNames.add(found.serviceName)) return
        @Suppress("DEPRECATION")
        manager.resolveService(
            found,
            object : NsdManager.ResolveListener {
                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    val host = resolved.host?.hostAddress ?: return
                    val attrs = resolved.attributes
                    val hubId = attrs[HomeContract.TXT_HUB_ID]?.decodeToString() ?: resolved.serviceName
                    val name = attrs[HomeContract.TXT_NAME]?.decodeToString() ?: resolved.serviceName
                    val hub = DiscoveredHub(hubId, name, host, resolved.port)
                    _hubs.update { hubs -> (hubs.filter { it.hubId != hubId } + hub).sortedBy { it.name } }
                }

                override fun onResolveFailed(
                    serviceInfo: NsdServiceInfo,
                    errorCode: Int,
                ) {
                    resolvedNames.remove(serviceInfo.serviceName)
                }
            },
        )
    }

    // --- Sockets ---

    /** Starts the hub TCP server. Sessions arrive on [HubServer.sessions]. */
    fun startServer(): HubServer {
        val server = HubServer(scope)
        serverPort = server.port
        return server
    }

    /** Connects to a hub. Throws when unreachable; the caller reports it. */
    suspend fun connect(hub: DiscoveredHub): HubConnection {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(hub.host, hub.port), HomeContract.CONNECT_TIMEOUT_MS)
        } catch (e: java.io.IOException) {
            runCatching { socket.close() }
            throw e
        }
        return HubConnection(socket, scope)
    }

    fun close() {
        stopDiscovery()
        stopAdvertise()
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
) {
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val output = DataOutputStream(socket.getOutputStream().buffered())
    private val sendLock = Any()

    private val _incoming = MutableSharedFlow<HomeMessage>(extraBufferCapacity = 64)
    val incoming: SharedFlow<HomeMessage> = _incoming.asSharedFlow()

    private var readerJob: Job? = null

    val isClosed: Boolean get() = socket.isClosed

    fun startReading(onClosed: () -> Unit = {}) {
        socket.tcpNoDelay = true
        socket.soTimeout = HomeContract.READ_TIMEOUT_MS
        readerJob =
            scope.launch {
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

    fun send(message: HomeMessage) {
        synchronized(sendLock) {
            if (socket.isClosed) return
            runCatching {
                output.write(HomeFraming.encode(HomeCodec.encode(message)))
                output.flush()
            }
        }
    }

    fun close() {
        readerJob?.cancel()
        runCatching { socket.close() }
    }
}

/** The hub's listening socket: accepted phones arrive as [sessions]. */
class HubServer internal constructor(
    private val scope: CoroutineScope,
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
                        val connection = HubConnection(accepted, scope)
                        synchronized(connections) { connections.add(connection) }
                        _sessions.emit(connection)
                    }
                } catch (e: java.io.IOException) {
                    if (!serverSocket.isClosed) Log.status(TAG, "hub accept loop ended: ${e.message}")
                }
            }
    }

    /** Sends [message] to every connected phone. */
    fun broadcast(message: HomeMessage) {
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
