package com.vayunmathur.watch.platform.bootstrap

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** One wireless-debugging service found by mDNS, ready to fill the Bootstrap form. */
data class DiscoveredAdbService(
    val name: String,
    val host: String,
    val port: Int,
    val pairing: Boolean,
) {
    val label: String get() = "$name ($host:$port)"
}

/**
 * Button-triggered mDNS discovery for wireless-debugging watches:
 * - [startPairingScan] browses `_adb-tls-pairing._tcp` to populate the watch
 *   picker dropdown and simultaneously caches `_adb-tls-connect._tcp` ports by
 *   host so [cachedConnectPort] answers in 0 ms right after pairing finishes.
 * - [findConnectPort] is the one-shot fallback if the connect port was not
 *   already cached during the pairing scan.
 *
 * Requires `ACCESS_LOCAL_NETWORK` on Android 17+ so NSD browses in-app rather
 * than launching the system NSD picker.
 */
class AdbDiscovery(
    context: Context,
    private val onPairingServices: (List<DiscoveredAdbService>) -> Unit,
) {
    private val nsdManager = context.getSystemService(NsdManager::class.java)
    private val multicastLock =
        (context.applicationContext.getSystemService(WifiManager::class.java))
            ?.createMulticastLock("watch-bootstrap")
            ?.apply { setReferenceCounted(false) }
    private val pairingFound = linkedMapOf<String, DiscoveredAdbService>()
    private val connectPortsByHost = linkedMapOf<String, Int>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var activePairingListener: NsdManager.DiscoveryListener? = null
    private var activeConnectListener: NsdManager.DiscoveryListener? = null
    private var scanGeneration = 0

    /** Returns the already-resolved `_adb-tls-connect._tcp` port for [host], or null if not cached yet. */
    fun cachedConnectPort(host: String): Int? = synchronized(this) { connectPortsByHost[host] }

    fun startPairingScan() {
        val manager = nsdManager ?: return
        stop()
        val generation =
            synchronized(this) {
                scanGeneration += 1
                pairingFound.clear()
                connectPortsByHost.clear()
                onPairingServices(emptyList())
                scanGeneration
            }
        // Allocate fresh listeners per scan: stopServiceDiscovery() unregisters
        // asynchronously, so reusing a listener instance throws "listener already in use".
        val pairingListener = createDiscoveryListener(generation, isPairing = true)
        val connectListener = createDiscoveryListener(generation, isPairing = false)
        activePairingListener = pairingListener
        activeConnectListener = connectListener
        runCatching { multicastLock?.acquire() }
        runCatching {
            manager.discoverServices(PAIRING_TYPE, NsdManager.PROTOCOL_DNS_SD, pairingListener)
        }.onFailure { err ->
            if (activePairingListener === pairingListener) activePairingListener = null
            Log.error(TAG, "pairing mDNS scan failed", err)
        }
        runCatching {
            manager.discoverServices(CONNECT_TYPE, NsdManager.PROTOCOL_DNS_SD, connectListener)
        }.onFailure { err ->
            if (activeConnectListener === connectListener) activeConnectListener = null
            Log.error(TAG, "connect mDNS cache scan failed", err)
        }
    }

    fun stop() {
        val pairingListener = activePairingListener
        val connectListener = activeConnectListener
        if (pairingListener == null && connectListener == null) return
        activePairingListener = null
        activeConnectListener = null
        nsdManager?.let { manager ->
            pairingListener?.let { runCatching { manager.stopServiceDiscovery(it) } }
            connectListener?.let { runCatching { manager.stopServiceDiscovery(it) } }
        }
        runCatching { multicastLock?.release() }
        synchronized(this) {
            scanGeneration += 1
            resolveQueue.clear()
            resolving = false
        }
    }

    private fun createDiscoveryListener(
        generation: Int,
        isPairing: Boolean,
    ): NsdManager.DiscoveryListener =
        object : NsdManager.DiscoveryListener {
            override fun onServiceFound(service: NsdServiceInfo) {
                synchronized(this@AdbDiscovery) {
                    if (generation != scanGeneration) return
                    resolveQueue.addLast(service)
                    resolveNext(generation)
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                synchronized(this@AdbDiscovery) {
                    if (generation != scanGeneration) return
                    if (isPairing) {
                        pairingFound.keys.removeAll { key -> key.startsWith("${service.serviceName}:") }
                        onPairingServices(pairingFound.values.toList())
                    }
                }
            }

            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(
                serviceType: String,
                errorCode: Int,
            ) {
                synchronized(this@AdbDiscovery) {
                    if (generation == scanGeneration) {
                        if (isPairing) activePairingListener = null else activeConnectListener = null
                    }
                }
            }

            override fun onStopDiscoveryFailed(
                serviceType: String,
                errorCode: Int,
            ) = Unit
        }

    private fun resolveNext(generation: Int) {
        if (resolving || resolveQueue.isEmpty() || generation != scanGeneration) return
        val manager = nsdManager ?: return
        resolving = true
        val candidate = resolveQueue.removeFirst()
        @Suppress("DEPRECATION")
        manager.resolveService(
            candidate,
            object : NsdManager.ResolveListener {
                override fun onServiceResolved(service: NsdServiceInfo) {
                    synchronized(this@AdbDiscovery) {
                        if (generation == scanGeneration) {
                            val host = service.host?.hostAddress.orEmpty()
                            if (host.isNotEmpty() && service.port > 0) {
                                if (service.serviceType.contains("pairing")) {
                                    pairingFound["${service.serviceName}:${service.port}"] =
                                        DiscoveredAdbService(service.serviceName, host, service.port, pairing = true)
                                    onPairingServices(pairingFound.values.toList())
                                } else {
                                    connectPortsByHost[host] = service.port
                                }
                            }
                        }
                        resolving = false
                        resolveNext(generation)
                    }
                }

                override fun onResolveFailed(
                    service: NsdServiceInfo,
                    errorCode: Int,
                ) {
                    synchronized(this@AdbDiscovery) {
                        resolving = false
                        resolveNext(generation)
                    }
                }
            },
        )
    }

    /** mDNS service types and one-shot connect-port lookup. */
    companion object {
        private const val TAG = "Bootstrap"
        const val PAIRING_TYPE = "_adb-tls-pairing._tcp"
        const val CONNECT_TYPE = "_adb-tls-connect._tcp"
        private const val CONNECT_SCAN_TIMEOUT_MS = 15_000L

        /**
         * Browses `_adb-tls-connect._tcp` until a wireless-debugging ADB port
         * resolves for [host], or returns null on timeout/error.
         */
        suspend fun findConnectPort(
            context: Context,
            host: String,
            timeoutMs: Long = CONNECT_SCAN_TIMEOUT_MS,
        ): Int? =
            withTimeoutOrNull(timeoutMs) {
                val manager = context.getSystemService(NsdManager::class.java) ?: return@withTimeoutOrNull null
                val lock =
                    context.applicationContext
                        .getSystemService(WifiManager::class.java)
                        ?.createMulticastLock("watch-bootstrap-connect")
                        ?.apply { setReferenceCounted(false) }
                suspendCancellableCoroutine { continuation ->
                    val queue = ArrayDeque<NsdServiceInfo>()
                    val sync = Any()
                    var resolving = false
                    var finished = false
                    lateinit var discoveryListener: NsdManager.DiscoveryListener

                    fun cleanup() {
                        runCatching { manager.stopServiceDiscovery(discoveryListener) }
                        runCatching { lock?.release() }
                    }

                    fun finish(port: Int?) {
                        val shouldResume =
                            synchronized(sync) {
                                if (finished) {
                                    false
                                } else {
                                    finished = true
                                    true
                                }
                            }
                        if (shouldResume) {
                            cleanup()
                            if (continuation.isActive) continuation.resume(port)
                        }
                    }

                    fun resolveNext() {
                        val candidate =
                            synchronized(sync) {
                                if (finished || resolving || queue.isEmpty()) return
                                resolving = true
                                queue.removeFirst()
                            }
                        @Suppress("DEPRECATION")
                        manager.resolveService(
                            candidate,
                            object : NsdManager.ResolveListener {
                                override fun onServiceResolved(service: NsdServiceInfo) {
                                    val resolvedHost = service.host?.hostAddress.orEmpty()
                                    if (resolvedHost == host && service.port > 0) {
                                        finish(service.port)
                                    } else {
                                        synchronized(sync) { resolving = false }
                                        resolveNext()
                                    }
                                }

                                override fun onResolveFailed(
                                    service: NsdServiceInfo,
                                    errorCode: Int,
                                ) {
                                    synchronized(sync) { resolving = false }
                                    resolveNext()
                                }
                            },
                        )
                    }

                    discoveryListener =
                        object : NsdManager.DiscoveryListener {
                            override fun onServiceFound(service: NsdServiceInfo) {
                                synchronized(sync) { queue.addLast(service) }
                                resolveNext()
                            }

                            override fun onServiceLost(service: NsdServiceInfo) = Unit

                            override fun onDiscoveryStarted(serviceType: String) = Unit

                            override fun onDiscoveryStopped(serviceType: String) = Unit

                            override fun onStartDiscoveryFailed(
                                serviceType: String,
                                errorCode: Int,
                            ) = finish(null)

                            override fun onStopDiscoveryFailed(
                                serviceType: String,
                                errorCode: Int,
                            ) = Unit
                        }

                    continuation.invokeOnCancellation {
                        synchronized(sync) { finished = true }
                        cleanup()
                    }
                    runCatching { lock?.acquire() }
                    runCatching {
                        manager.discoverServices(CONNECT_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
                    }.onFailure { err ->
                        Log.error(TAG, "connect mDNS scan failed", err)
                        finish(null)
                    }
                }
            }
    }
}
