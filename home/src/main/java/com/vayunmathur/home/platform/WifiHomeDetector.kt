package com.vayunmathur.home.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.vayunmathur.home.domain.HomeNetworkMatcher
import com.vayunmathur.home.domain.WifiObservation
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "WifiHomeDetector"

/**
 * What this phone can actually read about its Wi-Fi, honestly stated.
 *
 * `ACCESS_NETWORK_STATE` (already declared) is enough to hear Wi-Fi connect
 * and disconnect events. Reading the SSID/BSSID is not: since Android 8.1 the
 * platform redacts both unless the app holds `ACCESS_FINE_LOCATION` with
 * location services on, and Android 12+ redacts them for network callbacks
 * unless the callback was registered with the location-aware flag. This app
 * does not ask for location, so on many phones the SSID arrives as
 * `<unknown ssid>` and the BSSID as `02:00:00:00:00:00`. Setup therefore
 * captures whatever is readable while the user is standing on their home
 * network, and [HomeNetworkMatcher] matches on the BSSID when the SSID is
 * redacted. When neither is readable, matching reports UNKNOWN and no
 * automation fires rather than guessing.
 */
object WifiIdentityAccess {
    /** Permission that would make SSID/BSSID readable; deliberately not requested by Home. */
    const val LOCATION_PERMISSION: String = "android.permission.ACCESS_FINE_LOCATION"
}

/**
 * Phone-local Wi-Fi watcher: registers one [ConnectivityManager.NetworkCallback]
 * for Wi-Fi and reduces every callback to a pure [WifiObservation].
 *
 * The registration lives as long as the owner (the automation runner) keeps
 * it: network callbacks are delivered while the process lives and cost no
 * polling or wake locks, which is the battery-friendly end of Android's
 * options. No foreground service is used.
 */
class WifiHomeDetector(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val connectivity =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val wifiManager =
        appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val _observation = MutableStateFlow<WifiObservation>(WifiObservation.Disconnected)

    /** Latest Wi-Fi sample; Disconnected until the first callback lands. */
    val observation: StateFlow<WifiObservation> = _observation.asStateFlow()

    private var callback: ConnectivityManager.NetworkCallback? = null

    /** Starts watching Wi-Fi. Safe to call twice. */
    fun start() {
        val manager = connectivity ?: return
        if (callback != null) return
        val created =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = publishCurrent()

                override fun onCapabilitiesChanged(
                    network: Network,
                    capabilities: NetworkCapabilities,
                ) = publishCurrent()

                override fun onLost(network: Network) = publishCurrent()
            }
        callback = created
        val request =
            NetworkRequest
                .Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
        runCatching { manager.registerNetworkCallback(request, created) }
            .onFailure {
                callback = null
                Log.status(TAG, "could not register Wi-Fi callback", it)
            }
        publishCurrent()
    }

    /** Stops watching Wi-Fi and forgets the last sample. */
    fun stop() {
        val current = callback ?: return
        callback = null
        runCatching { connectivity?.unregisterNetworkCallback(current) }
        _observation.value = WifiObservation.Disconnected
    }

    /** The identity readable right now, for the "use current Wi-Fi as home" setup action. */
    fun currentHomeNetwork(): com.vayunmathur.home.domain.HomeNetwork? {
        val sample = readCurrent() as? WifiObservation.Connected ?: return null
        val ssid = HomeNetworkMatcher.normalizeSsid(sample.ssid) ?: ""
        val bssid = HomeNetworkMatcher.normalizeBssid(sample.bssid)
        if (ssid.isEmpty() && bssid == null) return null
        return com.vayunmathur.home.domain
            .HomeNetwork(ssid = ssid, bssid = bssid)
    }

    private fun publishCurrent() {
        _observation.value = readCurrent()
    }

    private fun readCurrent(): WifiObservation {
        val manager = connectivity ?: return WifiObservation.Disconnected
        val network =
            runCatching { manager.activeNetwork }.getOrNull()
                ?: return WifiObservation.Disconnected
        val caps =
            runCatching { manager.getNetworkCapabilities(network) }.getOrNull()
                ?: return WifiObservation.Disconnected
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return WifiObservation.Disconnected
        var ssid: String? = null
        var bssid: String? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (caps.transportInfo as? WifiInfo)?.let { info ->
                ssid = info.ssid
                bssid = info.bssid
            }
        }
        if (ssid == null) {
            @Suppress("DEPRECATION")
            wifiManager?.connectionInfo?.let { info ->
                ssid = info.ssid
                bssid = info.bssid
            }
        }
        return WifiObservation.Connected(ssid = ssid, bssid = bssid)
    }
}
