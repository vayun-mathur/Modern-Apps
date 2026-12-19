package com.vayunmathur.findfamily.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlin.coroutines.resume

/**
 * Watch-companion location acquisition (watch form factor only). Uses the
 * platform [LocationManager] (GPS/network providers — Wear OS watches may
 * expose either; no Play services assumed). Falls back to publishing
 * nothing when no provider/fix/permission exists: the phone's own position
 * remains the member location, exactly as before.
 *
 * Cadence/battery: publishes on app open, on conduit connect, on boot/wake,
 * and from the periodic worker, gated by [WatchLocationCadence] (min 5 min /
 * significant move 100 m / max 15 min). The fix crosses only the conduit to
 * the paired phone as own-device awareness; it is never published to other
 * members.
 */
object WatchLocationPublisher {
    private const val TAG = "WatchLocationPublisher"
    private const val DEFAULT_ACTIVE_FIX_TIMEOUT_MS = 15_000L
    private const val DEFAULT_AWAIT_BOUND_TIMEOUT_MS = 5_000L
    private const val FRESH_LAST_KNOWN_MS = 30_000L
    private const val FORCED_DEDUPE_WINDOW_MS = 3_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val publishMutex = Mutex()

    @Volatile
    private var lastPublished: WearWatchLocation? = null

    @Volatile
    private var lastForcedPublishAtMillis: Long = 0L

    internal var activeFixTimeoutMs: Long = DEFAULT_ACTIVE_FIX_TIMEOUT_MS
    internal var clock: () -> Long = { System.currentTimeMillis() }
    internal var putDataOverride: (suspend (WearWatchLocation) -> Boolean)? = null
    internal var singleFixOverride: (suspend (Context, LocationManager, String) -> Location?)? = null

    internal fun resetForTest() {
        lastPublished = null
        lastForcedPublishAtMillis = 0L
        activeFixTimeoutMs = DEFAULT_ACTIVE_FIX_TIMEOUT_MS
        clock = { System.currentTimeMillis() }
        putDataOverride = null
        singleFixOverride = null
    }

    internal fun hasLocationPermission(context: Context): Boolean {
        val appContext = context.applicationContext
        val hasFine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return hasFine || hasCoarse
    }

    fun publishNow(context: Context, force: Boolean = false, dedupeRecentForce: Boolean = false) {
        scope.launch { publishNowSuspend(context, force = force, dedupeRecentForce = dedupeRecentForce) }
    }

    suspend fun publishNowSuspend(
        context: Context,
        force: Boolean = false,
        activeFixTimeoutOverrideMs: Long? = null,
        awaitBoundTimeoutMs: Long = DEFAULT_AWAIT_BOUND_TIMEOUT_MS,
        dedupeRecentForce: Boolean = false,
    ): Boolean = publishMutex.withLock {
        val appContext = context.applicationContext
        val hasFine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            Log.status(TAG, "no location permission on watch; not publishing")
            return@withLock false
        }
        val now = clock()
        if (force && dedupeRecentForce && lastForcedPublishAtMillis > 0L && now - lastForcedPublishAtMillis < FORCED_DEDUPE_WINDOW_MS) {
            return@withLock true
        }
        val timeoutMs = activeFixTimeoutOverrideMs ?: activeFixTimeoutMs
        val location = currentLocation(appContext, hasFine = hasFine, preferFresh = force, timeoutMs = timeoutMs)
            ?: return@withLock false
        val candidate = WearWatchLocation(
            latE7 = (location.latitude * 1e7).toInt(),
            lonE7 = (location.longitude * 1e7).toInt(),
            accuracyMeters = if (location.hasAccuracy()) location.accuracy.toInt() else -1,
            updatedAtMillis = if (location.time > 0) location.time else clock(),
            batteryPercent = batteryPercent(appContext),
            speedMps = normalizeSpeedMps(location),
        )
        val last = lastPublished
        if (!force && !WatchLocationCadence.shouldPublish(last?.updatedAtMillis ?: 0L, last?.latE7, last?.lonE7, candidate)) {
            return@withLock false
        }
        val override = putDataOverride
        val sent = if (override != null) {
            override(candidate)
        } else {
            val client = WearLinkBridge.get(appContext)
            if (!client.awaitBound(awaitBoundTimeoutMs)) {
                Log.status(TAG, "conduit not bound; cannot publish watch location")
                return@withLock false
            }
            client.putData(
                WearFindFamilyProtocol.WATCH_LOCATION_PATH,
                WearFindFamilyProtocol.json.encodeToString(candidate).encodeToByteArray(),
            )
        }
        if (sent) {
            lastPublished = candidate
            if (force) lastForcedPublishAtMillis = clock()
        }
        sent
    }

    internal fun normalizeSpeedMps(location: Location): Float =
        if (location.hasSpeed() && location.speed.isFinite() && location.speed >= 0f) location.speed else 0f

    internal fun normalizeBatteryPercent(raw: Int): Int = if (raw in 0..100) raw else -1

    private fun batteryPercent(context: Context): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return -1
        return normalizeBatteryPercent(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
    }

    internal fun allowedProviders(lm: LocationManager, hasFine: Boolean): List<String> {
        // Prefer FUSED_PROVIDER (API 31+, combines phone-proxied/Wi-Fi/GPS on Wear OS)
        // and NETWORK_PROVIDER before GPS_PROVIDER so indoor watch fixes do not stall
        // waiting 15 s for a satellite lock before trying fast providers.
        val fused = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(LocationManager.FUSED_PROVIDER)
        } else {
            emptyList()
        }
        val candidates = if (hasFine) {
            fused + listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
        } else {
            fused + listOf(LocationManager.NETWORK_PROVIDER)
        }
        return candidates.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
    }

    internal suspend fun currentLocation(
        context: Context,
        hasFine: Boolean = true,
        preferFresh: Boolean = false,
        timeoutMs: Long = activeFixTimeoutMs,
    ): Location? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = allowedProviders(lm, hasFine)
        val lastKnownProviders = if (hasFine) {
            providers + LocationManager.PASSIVE_PROVIDER
        } else {
            providers
        }.distinct()
        if (lastKnownProviders.isEmpty()) {
            Log.status(TAG, "no enabled location providers on watch")
            return null
        }
        // Prefer a recent last-known fix before paying for an active fix.
        val lastKnown = lastKnownProviders.mapNotNull { provider ->
            runCatching {
                @Suppress("MissingPermission")
                lm.getLastKnownLocation(provider)
            }.getOrNull()
        }.maxByOrNull { it.time }
        val maxLastKnownAgeMs = if (preferFresh) FRESH_LAST_KNOWN_MS else WatchLocationCadence.MIN_INTERVAL_MS
        if (lastKnown != null && clock() - lastKnown.time < maxLastKnownAgeMs) {
            return lastKnown
        }
        for (provider in providers) {
            val active = requestSingleFix(context, lm, provider, timeoutMs)
            if (active != null) return active
        }
        if (lastKnown == null) {
            Log.status(TAG, "no watch location fix from providers=$providers")
        }
        return lastKnown
    }

    // Broad catch is deliberate: vendor LocationManager implementations throw
    // SecurityException/IllegalArgumentException/RuntimeException for disabled/missing providers.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun requestSingleFix(
        context: Context,
        lm: LocationManager,
        provider: String,
        timeoutMs: Long,
    ): Location? {
        singleFixOverride?.let { return withTimeoutOrNull(timeoutMs) { it(context, lm, provider) } }
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val cancellationSignal = CancellationSignal()
                        cont.invokeOnCancellation { cancellationSignal.cancel() }
                        @Suppress("MissingPermission")
                        lm.getCurrentLocation(provider, cancellationSignal, context.mainExecutor) { loc ->
                            if (cont.isActive) cont.resume(loc)
                        }
                    } else {
                        val listener = LocationListener { loc ->
                            if (cont.isActive) cont.resume(loc)
                        }
                        cont.invokeOnCancellation { runCatching { lm.removeUpdates(listener) } }
                        @Suppress("MissingPermission", "DEPRECATION")
                        lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                    }
                } catch (e: Exception) {
                    Log.status(TAG, "current location failed for $provider", e)
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }
}
