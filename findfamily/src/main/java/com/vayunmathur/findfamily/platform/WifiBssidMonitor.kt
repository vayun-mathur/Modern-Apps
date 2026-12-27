package com.vayunmathur.findfamily.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.os.Handler
import android.os.Looper
import com.vayunmathur.library.log.Log

private const val TAG_WIFI_MONITOR = "FF-WifiAnchor"

/**
 * Observes the currently connected Wi-Fi access point's BSSID via
 * [ConnectivityManager.NetworkCallback] with [ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO].
 *
 * Delivers all callbacks on the main thread so [LocationAcquisitionEngine] can
 * feed updates directly into [com.vayunmathur.findfamily.domain.WifiAnchorPolicy]
 * without locks. Requires only `ACCESS_NETWORK_STATE` and `ACCESS_FINE_LOCATION`
 * (already held by FindFamily) and safely reports `null` when Wi-Fi is off,
 * disconnected, or permission is absent.
 */
internal class WifiBssidMonitor(
    private val context: Context,
    private val onBssidChanged: (String?) -> Unit,
) {
    private var connectivityManager: ConnectivityManager? = null
    private var activeWifiNetwork: Network? = null
    private var registered: Boolean = false

    private val callback =
        object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities,
            ) {
                activeWifiNetwork = network
                val wifiInfo = networkCapabilities.transportInfo as? WifiInfo
                onBssidChanged(wifiInfo?.bssid)
            }

            override fun onLost(network: Network) {
                if (activeWifiNetwork == network || activeWifiNetwork == null) {
                    activeWifiNetwork = null
                    onBssidChanged(null)
                }
            }

            override fun onUnavailable() {
                activeWifiNetwork = null
                onBssidChanged(null)
            }
        }

    /** Registers the Wi-Fi network callback on the main looper. Idempotent. */
    @Suppress("TooGenericExceptionCaught")
    fun start() {
        if (registered) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        connectivityManager = cm
        val request =
            NetworkRequest
                .Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
        try {
            cm.registerNetworkCallback(request, callback, Handler(Looper.getMainLooper()))
            registered = true
        } catch (e: SecurityException) {
            Log.status(TAG_WIFI_MONITOR, "Wi-Fi BSSID monitor unavailable (permission)", e)
            onBssidChanged(null)
        } catch (e: RuntimeException) {
            Log.status(TAG_WIFI_MONITOR, "Wi-Fi BSSID monitor registration failed", e)
            onBssidChanged(null)
        }
    }

    /** Unregisters the Wi-Fi network callback and clears active network state. Idempotent. */
    @Suppress("TooGenericExceptionCaught")
    fun stop() {
        if (registered) {
            try {
                connectivityManager?.unregisterNetworkCallback(callback)
            } catch (e: IllegalArgumentException) {
                Log.debug(TAG_WIFI_MONITOR, "Wi-Fi BSSID callback already unregistered: ${e.message}")
            } catch (e: RuntimeException) {
                Log.debug(TAG_WIFI_MONITOR, "Wi-Fi BSSID callback unregister failed: ${e.message}")
            }
            registered = false
        }
        activeWifiNetwork = null
        connectivityManager = null
    }
}
