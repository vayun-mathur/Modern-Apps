package com.vayunmathur.cast.platform.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import com.vayunmathur.library.log.Log
import com.vayunmathur.cast.domain.CastDevice
import com.vayunmathur.cast.protocol.MACAST_SERVICE_TYPE
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.update

private const val TAG = "CastDiscovery"

/** Friendly name, e.g. "Living Room TV". */
private const val TXT_FRIENDLY_NAME = "fn"

/** The protocol version the receiver speaks. */
private const val TXT_PROTOCOL_VERSION = "pv"

/** The receiver's own stable id. Stable across renames, unlike the instance name. */
private const val TXT_ID = "id"

/** A resolve that has not answered in this long is abandoned and may be retried. */
internal const val RESOLVE_TIMEOUT_MS = 10_000L

/** A device not re-resolved in this long is stale (TV slept, left, or changed IP silently). */
internal const val DEVICE_STALE_MS = 45_000L

/**
 * mDNS discovery of MA Cast receivers on the LAN.
 *
 * Browse-only - nothing is advertised, because a phone is not itself castable. Retargeted from
 * `_googlecast._tcp` to [MACAST_SERVICE_TYPE] rather than rewritten, because the shape was the part
 * that was hard: the `callbackFlow` + `DiscoveryListener` pairing, `devicesMutable.update {}` because resolve
 * callbacks land on several threads, and above all [localNetworkBlocked] - on Android 16 a missing
 * `ACCESS_LOCAL_NETWORK` grant makes `discoverServices` throw `SecurityException`, and that is
 * otherwise indistinguishable from an empty network.
 *
 * Reliability bounds: resolves are de-duplicated while one is in flight for the same
 * instance (a receiver re-announces often, and each duplicate resolve leaked a listener),
 * a pending resolve expires after [RESOLVE_TIMEOUT_MS] so it can be retried, devices not
 * re-resolved within [DEVICE_STALE_MS] are evicted (a TV that sleeps or changes IP without
 * a clean `onServiceLost` otherwise lingers forever), and a default-network change clears
 * the list and restarts the browse on the new network.
 */
class CastDiscoveryManager(context: Context) {

    private val appContext: Context = context.applicationContext

    private val nsdManager: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    /** Monotonic clock for stale/resolve bookkeeping; replaced in tests. */
    internal var clock: () -> Long = { SystemClock.elapsedRealtime() }

    internal val devicesMutable = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = devicesMutable.asStateFlow()

    /** True when the platform refused the browse, not when the network is simply empty. */
    internal val localNetworkBlockedMutable = MutableStateFlow(false)
    val localNetworkBlocked: StateFlow<Boolean> = localNetworkBlockedMutable.asStateFlow()

    private val resolveLock = Any()
    private val pendingResolves = HashMap<String, Long>()
    private val lastSeen = HashMap<String, Long>()

    internal val pendingResolveCount: Int get() = synchronized(resolveLock) { pendingResolves.size }

    /**
     * Browse [MACAST_SERVICE_TYPE] and emit each resolved receiver.
     *
     * Cancelling the collection stops the browse. Devices also accumulate in [devices], which
     * is what the list observes, so a caller that only wants the state can collect and drop.
     */
    fun discover(): Flow<CastDevice> = callbackFlow {
        val manager = nsdManager ?: run {
            Log.status(TAG, "NsdManager unavailable - cannot browse for receivers")
            close()
            return@callbackFlow
        }
        pruneStale()
        // The listener is this collection's own, never a field of the manager: the
        // Cast screen, the Quick Settings tile and the remote-display provider
        // collect this flow concurrently from the one shared manager, so a
        // shared field would let one collection's cancellation stop (and leak)
        // another collection's browse.
        val browseLock = Any()
        var closed = false
        var listener: NsdManager.DiscoveryListener? = null
        fun newListener(): NsdManager.DiscoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                localNetworkBlockedMutable.value = false
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                val instance = service.serviceName ?: return
                if (!claimResolve(instance)) return
                try {
                    manager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            releaseResolve(instance)
                            Log.status(TAG, "resolve failed for $instance: $errorCode")
                        }

                        override fun onServiceResolved(info: NsdServiceInfo) {
                            releaseResolve(instance)
                            val device = toCastDevice(info) ?: return
                            noteSeen(device)
                            trySend(device)
                            devicesMutable.update { merge(prune(it), device) }
                        }
                    })
                } catch (e: SecurityException) {
                    releaseResolve(instance)
                    Log.status(TAG, "resolveService threw for ${service.serviceName}", e)
                } catch (e: IllegalArgumentException) {
                    releaseResolve(instance)
                    Log.status(TAG, "resolveService threw for ${service.serviceName}", e)
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val name = service.serviceName ?: return
                synchronized(resolveLock) {
                    pendingResolves.remove(name)
                    val lost = devicesMutable.value.firstOrNull { it.instanceName == name }
                    if (lost != null) lastSeen.remove(lost.id)
                }
                devicesMutable.update { devices -> devices.filterNot { it.instanceName == name } }
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.status(TAG, "startDiscovery failed: $errorCode")
                synchronized(browseLock) {
                    closed = true
                    listener = null
                }
                close()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.status(TAG, "stopDiscovery failed: $errorCode")
            }
        }
        fun startBrowseLocked(): Boolean {
            if (closed) return false
            val fresh = newListener()
            listener = fresh
            return try {
                manager.discoverServices(MACAST_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, fresh)
                true
            } catch (e: SecurityException) {
                closed = true
                listener = null
                Log.error(TAG, "mDNS browse blocked - ACCESS_LOCAL_NETWORK not granted", e)
                localNetworkBlockedMutable.value = true
                close()
                false
            } catch (e: IllegalArgumentException) {
                closed = true
                listener = null
                Log.status(TAG, "discoverServices threw", e)
                close(e)
                false
            }
        }
        val started = synchronized(browseLock) { startBrowseLocked() }
        if (!started) return@callbackFlow
        // A Wi-Fi change leaves the browse bound to the old network and every entry
        // stale: drop the list and browse again on the new default network.
        val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        var currentNetwork: Network? = connectivity?.activeNetwork
        val networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                synchronized(browseLock) {
                    if (network == currentNetwork) return
                    currentNetwork = network
                    restartLocked()
                }
            }

            override fun onLost(network: Network) {
                synchronized(browseLock) {
                    if (currentNetwork == network) currentNetwork = null
                    restartLocked()
                }
            }

            private fun restartLocked() {
                if (closed) return
                clear()
                val previous = listener
                listener = null
                if (previous != null) {
                    runCatching { manager.stopServiceDiscovery(previous) }
                        .onFailure {
                            Log.dev(TAG, "stopServiceDiscovery failed on restart: ${it.javaClass.simpleName}")
                        }
                }
                startBrowseLocked()
            }
        }
        val registeredNetworkCallback =
            if (connectivity != null) {
                runCatching { connectivity.registerDefaultNetworkCallback(networkCallback) }
                    .onFailure { Log.status(TAG, "could not watch for network changes", it) }
                    .isSuccess
            } else {
                false
            }
        awaitClose {
            val active = synchronized(browseLock) {
                closed = true
                val prev = listener
                listener = null
                prev
            }
            if (registeredNetworkCallback) {
                runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
                    .onFailure { Log.dev(TAG, "unregisterNetworkCallback failed: ${it.javaClass.simpleName}") }
            }
            try {
                active?.let { manager.stopServiceDiscovery(it) }
            } catch (e: IllegalArgumentException) {
                Log.dev(TAG, "stopServiceDiscovery failed: ${e.javaClass.simpleName}")
            } catch (e: SecurityException) {
                Log.dev(TAG, "stopServiceDiscovery failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /** True when this instance has no live resolve and the caller should start one. */
    private fun claimResolve(instance: String): Boolean = synchronized(resolveLock) {
        val now = clock()
        // Expire abandoned resolves so a lost callback cannot block re-resolution forever.
        pendingResolves.entries.removeAll { now - it.value > RESOLVE_TIMEOUT_MS }
        if (instance in pendingResolves) {
            false
        } else {
            pendingResolves[instance] = now
            true
        }
    }

    private fun releaseResolve(instance: String?) {
        if (instance == null) return
        synchronized(resolveLock) { pendingResolves.remove(instance) }
    }

    private fun noteSeen(device: CastDevice) {
        synchronized(resolveLock) { lastSeen[device.id] = clock() }
    }

    /** Drop devices not re-resolved within [DEVICE_STALE_MS]; returns the survivors. */
    internal fun pruneStale(now: Long = clock()): List<CastDevice> {
        var survivors: List<CastDevice> = emptyList()
        devicesMutable.update { current ->
            synchronized(resolveLock) {
                val kept = current.filter { device ->
                    val seen = lastSeen[device.id]
                    seen == null || now - seen <= DEVICE_STALE_MS
                }
                if (kept.size != current.size) {
                    val keptIds = kept.map { it.id }.toSet()
                    lastSeen.keys.removeAll { it !in keptIds }
                }
                survivors = kept
                kept
            }
        }
        return survivors
    }

    private fun prune(current: List<CastDevice>): List<CastDevice> {
        val now = clock()
        return synchronized(resolveLock) {
            current.filter { device ->
                val seen = lastSeen[device.id]
                seen == null || now - seen <= DEVICE_STALE_MS
            }
        }
    }

    fun clear() {
        synchronized(resolveLock) {
            pendingResolves.clear()
            lastSeen.clear()
        }
        devicesMutable.value = emptyList()
    }

    private fun textAttribute(info: NsdServiceInfo, key: String): String? =
        runCatching { info.attributes[key]?.toString(Charsets.UTF_8) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }

    private fun toCastDevice(info: NsdServiceInfo): CastDevice? {
        val host = info.host?.hostAddress ?: return null
        val instance = info.serviceName ?: return null
        val port = info.port.takeIf { it > 0 } ?: return null
        return CastDevice(
            id = textAttribute(info, TXT_ID) ?: instance,
            instanceName = instance,
            friendlyName = textAttribute(info, TXT_FRIENDLY_NAME) ?: instance,
            host = host,
            port = port,
            protocolVersion = textAttribute(info, TXT_PROTOCOL_VERSION)?.toIntOrNull() ?: 0,
        )
    }

    private fun merge(current: List<CastDevice>, device: CastDevice): List<CastDevice> {
        val index = current.indexOfFirst { it.id == device.id }
        if (index < 0) return current + device
        return current.toMutableList().apply { this[index] = device }
    }
}
