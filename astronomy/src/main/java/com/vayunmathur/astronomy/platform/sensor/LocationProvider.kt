package com.vayunmathur.astronomy.platform.sensor

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import com.vayunmathur.library.log.Log as MaLog

/** Reads the device's last-known or freshly requested location for the observer position. */
object LocationProvider {
    private const val TAG = "LocationProvider"

    fun hasPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    suspend fun currentLocation(context: Context): Location? {
        if (!hasPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers =
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { lm.isProviderEnabled(it) }
        if (providers.isEmpty()) return null
        providers
            .mapNotNull { provider ->
                runCatching { lm.getLastKnownLocation(provider) }
                    .onFailure { MaLog.debug(TAG, "getLastKnownLocation failed for $provider", it) }
                    .getOrNull()
            }.maxByOrNull { it.time }
            ?.let { return it }
        return suspendCancellableCoroutine { cont ->
            val listeners = mutableListOf<LocationListener>()
            val resumed = AtomicBoolean(false)
            var registered = 0
            providers.forEach { provider ->
                val listener =
                    object : LocationListener {
                        override fun onLocationChanged(location: Location) {
                            if (resumed.compareAndSet(false, true)) {
                                listeners.forEach {
                                    runCatching { lm.removeUpdates(it) }
                                        .onFailure { err -> MaLog.debug(TAG, "removeUpdates failed", err) }
                                }
                                cont.resume(location)
                            }
                        }

                        override fun onProviderDisabled(provider: String) {}

                        override fun onProviderEnabled(provider: String) {}

                        @Deprecated("Deprecated")
                        override fun onStatusChanged(
                            provider: String?,
                            status: Int,
                            extras: Bundle?,
                        ) {
                        }
                    }
                listeners += listener
                if (runCatching {
                        lm.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                    }.onFailure { err ->
                        MaLog.debug(TAG, "requestLocationUpdates failed for $provider", err)
                    }.isSuccess
                ) {
                    registered++
                }
            }
            if (registered == 0 && resumed.compareAndSet(false, true)) {
                cont.resume(null)
            }
            cont.invokeOnCancellation {
                listeners.forEach {
                    runCatching { lm.removeUpdates(it) }
                        .onFailure { err -> MaLog.debug(TAG, "removeUpdates on cancel failed", err) }
                }
            }
        }
    }
}
