package com.vayunmathur.findfamily.platform

import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.PowerManager
import android.os.SystemClock
import com.vayunmathur.findfamily.domain.FixSample
import com.vayunmathur.findfamily.domain.ForcedFixPolicy
import com.vayunmathur.findfamily.domain.ForcedFixReason
import com.vayunmathur.findfamily.domain.NoShowPolicy
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.findfamily.platform.LocationTrackingService
import com.vayunmathur.findfamily.platform.recordFix
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.time.Clock

/*
 * Sender keep-alive for GitHub #895 ("the locations of loved ones aren't updating").
 *
 * The sending phone used to request no location at all once it decided it was "still",
 * and only the one-shot significant-motion sensor could wake it. In a vehicle that sensor
 * often never fires, so the phone kept re-publishing a fix from hours earlier. Three
 * pieces here make sure a "still" phone keeps producing fresh fixes:
 *
 * 1. An always-on low-power NETWORK request (minutes apart, displacement-filtered) and a
 *    PASSIVE request, so leaving by any means delivers a fix that flips the phone back to
 *    moving through [onLocationFix].
 * 2. A periodic forced fix ([ForcedFixPolicy]) when the held fix gets old, plus a 15-minute
 *    ceiling on active current-location requests while sharing, evaluated on every
 *    heartbeat tick of the tracking service. No alarm wakes the CPU for the ceiling:
 *    no exact-alarm permission is declared, so in Doze the check runs on the next
 *    heartbeat after the CPU wakes.
 * 3. A single fix intake that lets every fix, however coarse, reach the movement detector
 *    before the display accuracy gate in [recordFix] decides whether it is held.
 *
 * All of it runs on the main thread except the forced-fix wait itself.
 */

private const val TAG_KEEP_ALIVE = "FF-KeepAlive"
private const val NANOS_PER_MILLI = 1_000_000L

/** Low-power NETWORK interval on battery. Network fixes are cheap (no GPS radio). */
internal const val LOW_POWER_INTERVAL_MS = 3 * 60_000L

/** Low-power NETWORK interval in power-save mode. */
internal const val LOW_POWER_INTERVAL_POWER_SAVE_MS = 5 * 60_000L

/**
 * Displacement filter on the low-power request: a stationary phone gets no deliveries
 * (the forced fix keeps it fresh), a phone that has left gets one within minutes.
 */
internal const val LOW_POWER_MIN_DISTANCE_METERS = 75f

/**
 * Wake-lock bound on one forced fix: the network and GPS timeouts plus time to publish.
 * Released as soon as the fix and the publish finish; the timeout is only a backstop.
 */
internal const val FORCED_FIX_WAKE_LOCK_TIMEOUT_MS =
    ForcedFixPolicy.NETWORK_TIMEOUT_MS + ForcedFixPolicy.GPS_TIMEOUT_MS + 30_000L

/** PASSIVE costs nothing (other apps' fixes); the interval only bounds callback rate. */
internal const val PASSIVE_MIN_INTERVAL_MS = 30_000L

/** Supplies one current fix from a provider, or null on timeout or failure. */
internal fun interface CurrentLocationSource {
    suspend fun current(provider: String, timeoutMs: Long): Location?
}

/** [CurrentLocationSource] over LocationManager.getCurrentLocation (API 30+). */
internal class PlatformCurrentLocationSource(
    private val locationManager: LocationManager,
    private val executor: Executor,
) : CurrentLocationSource {
    // Permission revoked or provider missing: no fix, never a crash.
    override suspend fun current(provider: String, timeoutMs: Long): Location? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                try {
                    locationManager.getCurrentLocation(provider, signal, executor) { location ->
                        if (continuation.isActive) continuation.resume(location)
                    }
                } catch (_: SecurityException) {
                    continuation.resume(null)
                } catch (_: IllegalArgumentException) {
                    continuation.resume(null)
                }
            }
        }
}

/** The platform fix reduced to what [com.vayunmathur.findfamily.domain.MovementDetector] needs. */
internal fun Location.toFixSample(): FixSample = FixSample(
    latitude = latitude,
    longitude = longitude,
    accuracyMeters = if (hasAccuracy()) accuracy.toDouble() else null,
    speedMps = if (hasSpeed()) speed.toDouble() else null,
    speedAccuracyMps = if (hasSpeedAccuracy()) speedAccuracyMetersPerSecond.toDouble() else null,
    elapsedMs = elapsedRealtimeNanos / NANOS_PER_MILLI,
)

/**
 * The one intake for every fix, from every listener and the forced fix.
 *
 * Movement detection sees the fix first, whatever its accuracy: a coarse fix far from
 * where the phone was still proves it left. Only then does [recordFix] apply the
 * display gate (fixes worse than NoShowPolicy's 100 m are never held or published).
 */
internal fun LocationTrackingService.onLocationFix(location: Location) {
    val transition = motion.onFix(location.toFixSample(), SystemClock.elapsedRealtime())
    recordFix(location)
    applyMotionTransition(transition)
}

/**
 * Runs on every heartbeat tick (30 s, both the unlocked heartbeat loop and the
 * direct-boot loop), on the main thread: re-checks stillness, keeps the
 * low-power requests registered, and starts a forced fix when one is due
 * (including the 15-minute ceiling while sharing). Returns the forced fix
 * in flight, if any.
 */
internal fun LocationTrackingService.keepAliveTick(): Job? {
    applyMotionTransition(motion.onTick(SystemClock.elapsedRealtime()))
    refreshLowPowerUpdates()
    return maybeRequestForcedFix()
}

/**
 * Registers (or re-registers, when power-save toggles) the low-power NETWORK request,
 * and the PASSIVE request once. Requests survive provider disable/enable, so a provider
 * that is off now is simply retried on a later tick.
 */
internal fun LocationTrackingService.refreshLowPowerUpdates() {
    val wanted = if (powerManager.isPowerSaveMode) LOW_POWER_INTERVAL_POWER_SAVE_MS else LOW_POWER_INTERVAL_MS
    if (lowPowerIntervalMs != wanted &&
        locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    ) {
        lowPowerIntervalMs = try {
            locationManager.removeUpdates(lowPowerListener)
            locationManager.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                wanted,
                LOW_POWER_MIN_DISTANCE_METERS,
                mainExecutor,
                lowPowerListener,
            )
            wanted
        } catch (_: SecurityException) {
            0L
        } catch (_: IllegalArgumentException) {
            0L
        }
    }
    if (!passiveRequested) {
        passiveRequested = try {
            locationManager.requestLocationUpdates(
                LocationManager.PASSIVE_PROVIDER,
                PASSIVE_MIN_INTERVAL_MS,
                0f,
                mainExecutor,
                passiveListener,
            )
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}

/** Drops the low-power and passive requests (service teardown). */
internal fun LocationTrackingService.stopLowPowerUpdates() {
    locationManager.removeUpdates(lowPowerListener)
    locationManager.removeUpdates(passiveListener)
    lowPowerIntervalMs = 0L
    passiveRequested = false
    forcedFixJob?.cancel()
    forcedFixJob = null
}

private fun LocationTrackingService.isCharging(): Boolean = runCatching { bm.isCharging }.getOrDefault(false)

/**
 * Why a forced fix is due now (and the attempt recorded), or null when none is. See
 * [ForcedFixPolicy.dueReason]; never while a previous forced fix is still running.
 */
internal fun LocationTrackingService.forcedFixDue(nowMs: Long): ForcedFixReason? {
    if (forcedFixJob?.isActive == true) return null
    val interval = ForcedFixPolicy.intervalMs(isCharging(), powerManager.isPowerSaveMode)
    val heldMs = lastKnownLocation?.let { it.elapsedRealtimeNanos / NANOS_PER_MILLI }
    val reason = ForcedFixPolicy.dueReason(nowMs, heldMs, lastForcedFixAttemptMs, interval, fixCeilingEnabled)
        ?: return null
    lastForcedFixAttemptMs = nowMs
    return reason
}

/**
 * Starts a forced fix in the background when [forcedFixDue]. The attempt is
 * stamped in [forcedFixDue], so the next ceiling check is due one ceiling
 * after this attempt, evaluated on a later heartbeat tick. Returns the
 * forced fix in flight, if any.
 */
internal fun LocationTrackingService.maybeRequestForcedFix(): Job? {
    val reason = forcedFixDue(SystemClock.elapsedRealtime())
        ?: return forcedFixJob?.takeIf { it.isActive }
    val job = serviceScope.launch { runForcedFix(reason) }
    forcedFixJob = job
    return job
}

/**
 * One forced fix, under a partial wake lock so a screen-off CPU cannot sleep halfway
 * through it. When it produced a fix fine enough to display, that fix is published at
 * once through the normal heartbeat path, even if the phone has not moved: the
 * receivers' "last updated" must reflect the check, not wait for the next heartbeat
 * (which does not run while the CPU sleeps).
 */
internal suspend fun LocationTrackingService.runForcedFix(reason: ForcedFixReason = ForcedFixReason.STALE_HELD_FIX) {
    val wakeLock = forcedFixWakeLock()
    wakeLock?.acquire(FORCED_FIX_WAKE_LOCK_TIMEOUT_MS)
    try {
        if (requestCurrentFix(reason)) publishCheckedFix()
    } finally {
        if (wakeLock?.isHeld == true) wakeLock.release()
    }
}

/**
 * Network first; GPS after it only when network gave nothing fine enough to display
 * ([ForcedFixPolicy.shouldFallBackToGps]). Each result goes through [onLocationFix], so a
 * coarse network answer can still wake movement detection. Always a current-location
 * request, never a last-known read. True when some answer was fine enough to display.
 */
private suspend fun LocationTrackingService.requestCurrentFix(reason: ForcedFixReason): Boolean {
    val source = currentLocationSourceOverride ?: PlatformCurrentLocationSource(locationManager, mainExecutor)
    val hasNetwork = locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    val hasGps = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
    val powerSave = powerManager.isPowerSaveMode
    val ceiling = reason == ForcedFixReason.ACTIVE_CHECK_CEILING
    val network = if (hasNetwork) {
        source.current(LocationManager.NETWORK_PROVIDER, ForcedFixPolicy.NETWORK_TIMEOUT_MS)
    } else {
        null
    }
    network?.let { deliverForcedFix(it) }
    val networkAccuracy = network?.takeIf { it.hasAccuracy() }?.accuracy?.toDouble()
    var displayable = networkAccuracy != null && NoShowPolicy.isAccurateEnough(networkAccuracy)
    if (ForcedFixPolicy.shouldFallBackToGps(hasGps, hasNetwork, networkAccuracy, powerSave, ceiling)) {
        val gps = source.current(LocationManager.GPS_PROVIDER, ForcedFixPolicy.GPS_TIMEOUT_MS)
        gps?.let { deliverForcedFix(it) }
        val gpsAccuracy = gps?.takeIf { it.hasAccuracy() }?.accuracy?.toDouble()
        displayable = displayable || (gpsAccuracy != null && NoShowPolicy.isAccurateEnough(gpsAccuracy))
        val gpsResult = if (gps != null) "acc=$gpsAccuracy" else "none"
        Log.status(TAG_KEEP_ALIVE, "forced fix ($reason): network acc=$networkAccuracy, gps $gpsResult")
    } else {
        Log.status(TAG_KEEP_ALIVE, "forced fix ($reason): network acc=$networkAccuracy")
    }
    return displayable
}

private suspend fun LocationTrackingService.deliverForcedFix(location: Location) {
    withContext(Dispatchers.Main.immediate) { onLocationFix(location) }
}

private const val TAG_FIX_CEILING = "FF-FixCeiling"

/**
 * Re-evaluates whether the phone is sharing and updates [fixCeilingEnabled] to match.
 * Called from every heartbeat tick (and the pre-unlock publish loop): the 15-minute
 * ceiling is only worth active current-location requests while someone would see them.
 */
// Broad catch is deliberate: a DAO failure here must not kill the heartbeat loop.
@Suppress("TooGenericExceptionCaught")
internal suspend fun LocationTrackingService.refreshFixCeiling() {
    val sharing = try {
        isSharingOut()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.status(TAG_FIX_CEILING, "sharing check failed; ceiling left as is", e)
        return
    }
    withContext(Dispatchers.Main.immediate) { updateFixCeiling(sharing) }
}

/**
 * True when a publish right now would reach someone: global sharing on and at least one
 * person with sending enabled or one live temporary link. Before first unlock only the
 * device-protected roster is readable, so that decides.
 */
internal suspend fun LocationTrackingService.isSharingOut(): Boolean {
    if (directBootJob?.isActive == true) return publishRoster.isNotEmpty()
    if (!LocationServiceController.isGlobalSharingEnabled(this)) return false
    val self = Networking.userid
    if (repository.getAllUsers().any { it.id != self && it.sendingEnabled }) return true
    val now = Clock.System.now()
    return repository.temporaryLinkStore.getAll().any { now < it.deleteAt }
}

/** Main thread. Turns the heartbeat-driven ceiling check on or off when sharing changes. */
internal fun LocationTrackingService.updateFixCeiling(sharing: Boolean) {
    if (fixCeilingEnabled == sharing) return
    fixCeilingEnabled = sharing
    Log.status(TAG_FIX_CEILING, if (sharing) "sharing: 15-min check ceiling on" else "not sharing: ceiling off")
}

/** The forced fix's own partial wake lock, created once per service. */
internal fun LocationTrackingService.forcedFixWakeLock(): PowerManager.WakeLock? =
    forcedFixWakeLockHolder ?: getSystemService(PowerManager::class.java)
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "findfamily:forced-fix")
        ?.apply { setReferenceCounted(false) }
        ?.also { forcedFixWakeLockHolder = it }

/**
 * Publishes the held fix now through the normal path: the heartbeat after unlock, the
 * device-protected publish before it. Both stamp the publish with the current time.
 */
internal suspend fun LocationTrackingService.publishCheckedFix() {
    if (directBootJob?.isActive == true) publishDirectBoot(publishRoster) else syncHeartbeat()
}
