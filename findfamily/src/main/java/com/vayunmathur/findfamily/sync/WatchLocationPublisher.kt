package com.vayunmathur.findfamily.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.vayunmathur.findfamily.domain.WatchLocationCadence
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilyProtocol
import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.encodeToString
import kotlin.coroutines.resume

/**
 * Watch-companion location acquisition (watch form factor only). Uses the
 * platform [LocationManager] (GPS/network providers — Wear OS watches may
 * expose either; no Play services assumed). Falls back to publishing
 * nothing when no provider/fix/permission exists: the phone's own position
 * remains the member location, exactly as before.
 *
 * Cadence/battery: publishes on app open and from the periodic worker,
 * gated by [WatchLocationCadence] (min 5 min / significant move 100 m /
 * max 15 min). The fix crosses only the conduit to the paired phone as
 * own-device awareness; it is never published to other members.
 */
object WatchLocationPublisher {
    private const val TAG = "WatchLocationPublisher"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var lastPublished: WearWatchLocation? = null

    fun publishNow(context: Context, force: Boolean = false) {
        scope.launch { publishNowSuspend(context, force) }
    }

    suspend fun publishNowSuspend(context: Context, force: Boolean = false): Boolean {
        val appContext = context.applicationContext
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.status(TAG, "no location permission on watch; not publishing")
            return false
        }
        val location = currentLocation(appContext) ?: return false
        val candidate = WearWatchLocation(
            latE7 = (location.latitude * 1e7).toInt(),
            lonE7 = (location.longitude * 1e7).toInt(),
            accuracyMeters = if (location.hasAccuracy()) location.accuracy.toInt() else -1,
            updatedAtMillis = if (location.time > 0) location.time else System.currentTimeMillis(),
            batteryPercent = batteryPercent(appContext),
        )
        val last = lastPublished
        if (!force && !WatchLocationCadence.shouldPublish(last?.updatedAtMillis ?: 0L, last?.latE7, last?.lonE7, candidate)) {
            return false
        }
        val sent = WearLinkBridge.get(appContext).putData(
            WearFindFamilyProtocol.WATCH_LOCATION_PATH,
            WearFindFamilyProtocol.json.encodeToString(candidate).encodeToByteArray(),
        )
        if (sent) lastPublished = candidate
        return sent
    }

    private fun batteryPercent(context: Context): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return -1
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
    }

    private suspend fun currentLocation(context: Context): Location? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) return null
        // Prefer a recent last-known fix before paying for an active fix.
        val lastKnown = providers.mapNotNull { provider ->
            runCatching {
                @Suppress("MissingPermission")
                lm.getLastKnownLocation(provider)
            }.getOrNull()
        }.maxByOrNull { it.time }
        if (lastKnown != null && System.currentTimeMillis() - lastKnown.time < WatchLocationCadence.MIN_INTERVAL_MS) {
            return lastKnown
        }
        return suspendCancellableCoroutine { cont ->
            val provider = providers.first()
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    @Suppress("MissingPermission")
                    lm.getCurrentLocation(provider, null, context.mainExecutor) { loc -> if (cont.isActive) cont.resume(loc) }
                } else {
                    @Suppress("MissingPermission", "DEPRECATION")
                    lm.requestSingleUpdate(provider, { loc: Location -> if (cont.isActive) cont.resume(loc) }, null)
                }
            } catch (e: Exception) {
                Log.status(TAG, "current location failed", e)
                if (cont.isActive) cont.resume(null)
            }
        }
    }
}
