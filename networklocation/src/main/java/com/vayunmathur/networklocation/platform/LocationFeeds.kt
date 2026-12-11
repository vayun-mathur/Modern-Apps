package com.vayunmathur.networklocation.platform

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import com.vayunmathur.library.log.Log
import com.vayunmathur.networklocation.intents.ProviderIntentContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

private const val TAG = "LocationFeeds"

// 1s is deliberate and scoped to the foreground: the sole caller is the
// visible LiveLocationSection live check, which compares GPS vs network
// fixes and re-renders fix ages every second. There is no background
// caller of this flow, so the >=5s background floor (LocationReportingTask)
// does not apply here; do not reuse this flow for background polling.
private const val UPDATE_INTERVAL_MS = 1_000L

fun hasFineLocation(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

/**
 * Fixes from one system provider, starting with its last known fix. Emits nothing if the
 * provider does not exist on this device or location permission is missing.
 */
@SuppressLint("MissingPermission")
fun locationUpdates(
    context: Context,
    provider: String,
): Flow<Location> =
    callbackFlow {
        val lm = context.getSystemService(LocationManager::class.java)
        if (lm == null || !lm.hasProvider(provider) || !hasFineLocation(context)) {
            awaitClose { }
            return@callbackFlow
        }
        readLastKnownLocation(lm, provider)?.let { trySend(it) }
        val listener = LocationListener { trySend(it) }
        val registered = registerProviderListener(lm, provider, listener)
        awaitClose {
            if (registered) unregisterProviderListener(lm, provider, listener)
        }
    }

@SuppressLint("MissingPermission")
private fun readLastKnownLocation(
    lm: LocationManager,
    provider: String,
): Location? =
    try {
        lm.getLastKnownLocation(provider)
    } catch (e: SecurityException) {
        Log.status(TAG, "Last known location unavailable for $provider", e)
        null
    } catch (e: IllegalArgumentException) {
        Log.status(TAG, "Last known location rejected for $provider", e)
        null
    }

@SuppressLint("MissingPermission")
private fun registerProviderListener(
    lm: LocationManager,
    provider: String,
    listener: LocationListener,
): Boolean =
    try {
        lm.requestLocationUpdates(provider, UPDATE_INTERVAL_MS, 0f, listener, Looper.getMainLooper())
        true
    } catch (e: SecurityException) {
        Log.status(TAG, "Location updates denied for $provider", e)
        false
    } catch (e: IllegalArgumentException) {
        Log.status(TAG, "Location updates rejected for $provider", e)
        false
    } catch (e: IllegalStateException) {
        Log.status(TAG, "Location updates unavailable for $provider", e)
        false
    }

private fun unregisterProviderListener(
    lm: LocationManager,
    provider: String,
    listener: LocationListener,
) {
    try {
        lm.removeUpdates(listener)
    } catch (e: SecurityException) {
        Log.status(TAG, "Failed to remove location updates for $provider", e)
    } catch (e: IllegalArgumentException) {
        Log.status(TAG, "Failed to remove location updates for $provider", e)
    }
}

/**
 * Reverse-geocode through the system [Geocoder], i.e. through this app's own
 * `GeocodeService` exactly as any other app would reach it. Calling the native reader directly
 * would open a second copy of the multi-gigabyte database in this process.
 */
suspend fun reverseGeocode(
    context: Context,
    lat: Double,
    lon: Double,
): Result<Address?> {
    if (!ProviderIntentContract.isValidCoordinate(lat, lon)) {
        return Result.failure(IllegalArgumentException("Coordinates out of range"))
    }
    val geocoder = Geocoder(context, Locale.getDefault())
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        reverseGeocodeAsync(geocoder, lat, lon)
    } else {
        reverseGeocodeLegacy(geocoder, lat, lon)
    }
}

@SuppressLint("NewApi")
private suspend fun reverseGeocodeAsync(
    geocoder: Geocoder,
    lat: Double,
    lon: Double,
): Result<Address?> =
    suspendCancellableCoroutine { cont ->
        val resumed = AtomicBoolean(false)

        fun finish(result: Result<Address?>) {
            if (resumed.compareAndSet(false, true) && cont.isActive) cont.resume(result)
        }
        try {
            geocoder.getFromLocation(
                lat,
                lon,
                1,
                object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        finish(Result.success(addresses.firstOrNull()))
                    }

                    override fun onError(errorMessage: String?) {
                        finish(Result.failure(IllegalStateException(errorMessage ?: "geocoder error")))
                    }
                },
            )
        } catch (e: IllegalArgumentException) {
            finish(Result.failure(e))
        } catch (e: SecurityException) {
            Log.status(TAG, "Reverse geocode permission failure", e)
            finish(Result.failure(e))
        } catch (e: IllegalStateException) {
            Log.status(TAG, "Reverse geocode service unavailable", e)
            finish(Result.failure(e))
        } catch (e: IOException) {
            Log.status(TAG, "Reverse geocode I/O failure", e)
            finish(Result.failure(e))
        }
    }

private suspend fun reverseGeocodeLegacy(
    geocoder: Geocoder,
    lat: Double,
    lon: Double,
): Result<Address?> =
    withContext(Dispatchers.IO) {
        try {
            @Suppress("DEPRECATION")
            Result.success(geocoder.getFromLocation(lat, lon, 1)?.firstOrNull())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: IOException) {
            Log.status(TAG, "Reverse geocode I/O failure", e)
            Result.failure(e)
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        } catch (e: SecurityException) {
            Log.status(TAG, "Reverse geocode permission failure", e)
            Result.failure(e)
        } catch (e: IllegalStateException) {
            Log.status(TAG, "Reverse geocode service unavailable", e)
            Result.failure(e)
        }
    }
