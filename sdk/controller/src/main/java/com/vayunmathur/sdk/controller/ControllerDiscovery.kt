package com.vayunmathur.sdk.controller

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "ControllerDiscovery"

/** The protocol version the host speaks. The remaining TXT keys live on [LanGameBeacon]. */
private const val TXT_PROTOCOL_VERSION = "pv"

/** How often the browse prunes games whose beacons have stopped. */
private const val PRUNE_INTERVAL_MS = 5_000L

/** One TV hosting a controller lobby, as resolved from mDNS. */
data class ControllerHostInfo(
    val id: String,
    val instanceName: String,
    val friendlyName: String,
    val host: String,
    val port: Int,
    val protocolVersion: Int,
    val gameId: String,
    /** Drivers already seated, from the host's beacon. 0 when the host does not broadcast it. */
    val playerCount: Int = 0,
    /** Seats the host offers, from the host's beacon. 0 when the host does not broadcast it. */
    val capacity: Int = 0,
    /** Track/mode being played, from the host's beacon, when the game labels it. */
    val track: String = "",
    /**
     * True when this host takes unilateral joins: tapping it connects and
     * seats the phone with no pairing code and no host approval. Only hosts
     * that broadcast `open = 1` (open LAN games) set it; coded hosts keep
     * the pairing flow.
     */
    val openJoin: Boolean = false,
) {
    /** True when every seat is taken. An unknown capacity (0) is never "full". */
    val isFull: Boolean get() = capacity > 0 && playerCount >= capacity

    /** This host as the [LanGameBeacon] its advertisement decodes to. */
    fun toBeacon(): LanGameBeacon = LanGameBeacon(
        hostId = id,
        hostName = friendlyName,
        gameId = gameId,
        hostAddress = host,
        port = port,
        playerCount = playerCount,
        capacity = capacity,
        track = track,
        open = openJoin,
    )
}

/**
 * mDNS discovery of controller hosts on the LAN.
 *
 * Browse-only - nothing is advertised, because a phone is not itself a host. The shape is
 * `:cast`'s `CastDiscoveryManager` retargeted at [ControllerContract.GAMEPAD_SERVICE_TYPE]:
 * the `callbackFlow` + `DiscoveryListener` pairing, `_hosts.update {}` because resolve callbacks
 * land on several threads, and [localNetworkBlocked] - on Android 16 a missing
 * `ACCESS_LOCAL_NETWORK` grant makes `discoverServices` throw `SecurityException`, and that is
 * otherwise indistinguishable from an empty network.
 */
class ControllerDiscovery(context: Context) {

    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private val _hosts = MutableStateFlow<List<ControllerHostInfo>>(emptyList())
    val hosts: StateFlow<List<ControllerHostInfo>> = _hosts.asStateFlow()

    /**
     * Last-seen bookkeeping behind [hosts]. NSD's service-lost only fires
     * for a clean unregistration; a host that leaves Wi-Fi range just goes
     * silent, so sightings feed the tracker and a prune tick drops games
     * whose beacons stopped (see [LanBeaconTracker]).
     */
    private val tracker = LanBeaconTracker()

    private fun nowMs(): Long = android.os.SystemClock.uptimeMillis()

    /** Drop hosts the tracker has aged out. Called on the browse's prune tick. */
    private fun pruneExpired() {
        val liveIds = tracker.live(nowMs()).map { it.hostId }.toSet()
        _hosts.update { hosts -> hosts.filter { it.id in liveIds } }
    }

    /** True when the platform refused the browse, not when the network is simply empty. */
    private val _localNetworkBlocked = MutableStateFlow(false)
    val localNetworkBlocked: StateFlow<Boolean> = _localNetworkBlocked.asStateFlow()

    /**
     * Browse [ControllerContract.GAMEPAD_SERVICE_TYPE] and emit each resolved host.
     *
     * Cancelling the collection stops the browse. Hosts also accumulate in [hosts], which is what
     * the list observes, so a caller that only wants the state can collect and drop.
     */
    fun discover(): Flow<ControllerHostInfo> = callbackFlow {
        val manager = nsdManager ?: run {
            Log.status(TAG, "NsdManager unavailable - cannot browse for hosts")
            close()
            return@callbackFlow
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                _localNetworkBlocked.value = false
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                try {
                    manager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            Log.status(TAG, "resolve failed for ${info.serviceName}: $errorCode")
                        }

                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = toHostInfo(info) ?: return
                            tracker.observe(host.toBeacon(), nowMs())
                            trySend(host)
                            // update, not value =: resolve callbacks arrive on several threads
                            // and a read-modify-write would drop hosts found at once.
                            _hosts.update { merge(it, host) }
                        }
                    })
                } catch (e: SecurityException) {
                    Log.status(TAG, "resolveService threw for ${service.serviceName}", e)
                } catch (e: IllegalArgumentException) {
                    Log.status(TAG, "resolveService threw for ${service.serviceName}", e)
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                // Only the instance name is available here, so match on it rather than on the
                // UUID; the two are one-to-one for the lifetime of a registration.
                val name = service.serviceName ?: return
                val lostIds = _hosts.value.filter { it.instanceName == name }.map { it.id }
                lostIds.forEach { tracker.forget(it) }
                _hosts.update { hosts -> hosts.filterNot { it.instanceName == name } }
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.status(TAG, "startDiscovery failed: $errorCode")
                // The NSD daemon refused the browse (not a SecurityException from
                // our call). On Android 16+ this is the Local Network denial
                // surfacing as a callback instead of a throw — treat it as
                // blocked so the UI names the cause instead of spinning.
                _localNetworkBlocked.value = true
                close()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.status(TAG, "stopDiscovery failed: $errorCode")
            }
        }
        discoveryListener = listener
        try {
            manager.discoverServices(
                ControllerContract.GAMEPAD_SERVICE_TYPE,
                NsdManager.PROTOCOL_DNS_SD,
                listener,
            )
        } catch (e: SecurityException) {
            // Android 16+ Local Network Protections. Nothing is wrong with the request; the
            // OS blocks mDNS outright until ACCESS_LOCAL_NETWORK is granted.
            Log.error(TAG, "mDNS browse blocked - ACCESS_LOCAL_NETWORK not granted", e)
            _localNetworkBlocked.value = true
            discoveryListener = null
            close()
            return@callbackFlow
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "discoverServices threw", e)
            discoveryListener = null
            close(e)
            return@callbackFlow
        }
        // Games whose beacons stopped age out even when nothing else happens
        // on the browse: without this tick a dead host would only be pruned
        // when the next unrelated sighting arrived.
        launch {
            while (true) {
                kotlinx.coroutines.delay(PRUNE_INTERVAL_MS)
                pruneExpired()
            }
        }
        awaitClose {
            try {
                discoveryListener?.let { manager.stopServiceDiscovery(it) }
            } catch (_: IllegalArgumentException) {
            } catch (_: SecurityException) {
            }
            discoveryListener = null
        }
    }

    fun clear() {
        tracker.clear()
        _hosts.value = emptyList()
    }

    private fun textAttribute(info: NsdServiceInfo, key: String): String? =
        runCatching { info.attributes[key]?.toString(Charsets.UTF_8) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }

    /**
     * Turn a resolved record into a [ControllerHostInfo], or null when it is not usable.
     *
     * A host and a port are both mandatory - the TV binds an ephemeral control port, so there is no
     * sensible default to fall back to. The name has one, because a TV with an odd TXT record is
     * still joinable.
     */
    private fun toHostInfo(info: NsdServiceInfo): ControllerHostInfo? {
        val host = info.host?.hostAddress ?: return null
        val instance = info.serviceName ?: return null
        val port = info.port.takeIf { it > 0 } ?: return null
        val beacon = LanGameBeacon.fromTxtAttributes(
            attributes = LanGameBeacon.run {
                listOf(
                    TXT_FRIENDLY_NAME, TXT_PROTOCOL_VERSION, TXT_ID, TXT_GAME_ID,
                    TXT_PLAYERS, TXT_CAPACITY, TXT_TRACK, TXT_OPEN,
                ).associateWith { textAttribute(info, it) }
            },
            hostAddress = host,
            port = port,
            instanceName = instance,
        ) ?: return null
        return ControllerHostInfo(
            id = beacon.hostId,
            instanceName = instance,
            friendlyName = beacon.hostName,
            host = host,
            port = port,
            protocolVersion = textAttribute(info, TXT_PROTOCOL_VERSION)?.toIntOrNull() ?: 0,
            gameId = beacon.gameId,
            playerCount = beacon.playerCount,
            capacity = beacon.capacity,
            track = beacon.track,
            openJoin = beacon.open,
        )
    }

    /**
     * Replace by [ControllerHostInfo.id] rather than append.
     *
     * A host re-announces itself whenever its record changes, and every announcement resolves, so
     * appending would show the same TV three times.
     */
    private fun merge(current: List<ControllerHostInfo>, host: ControllerHostInfo): List<ControllerHostInfo> {
        val index = current.indexOfFirst { it.id == host.id }
        if (index < 0) return current + host
        return current.toMutableList().apply { this[index] = host }
    }
}
