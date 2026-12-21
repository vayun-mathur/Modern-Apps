package com.vayunmathur.findfamily.domain

/** Desired request parameters for a single Android location provider. */
data class ProviderRequest(
    val intervalMs: Long,
    val minDistanceMeters: Float,
)

/**
 * Declarative snapshot of which location providers should be registered right
 * now. Reconciling against this plan guarantees at most one listener per
 * provider (never overlapping active + low-power network requests) and instant
 * adaptation to motion, power-save, and provider availability changes.
 */
data class LocationProviderPlan(
    val network: ProviderRequest?,
    val gps: ProviderRequest?,
    val passive: ProviderRequest?,
    val usingGpsFallback: Boolean,
)

/** Inputs for deciding whether GPS should assist an active network request. */
data class GpsAssistState(
    val isMoving: Boolean,
    val hasNetwork: Boolean,
    val lastNetworkFixElapsedMs: Long,
    val networkRequestElapsedMs: Long,
    val lastNetworkFixAccuracyMeters: Double?,
    val nowElapsedMs: Long,
)

/** Inputs for computing the desired [LocationProviderPlan]. */
data class ProviderPlanInput(
    val isMoving: Boolean,
    val powerSave: Boolean,
    val hasNetwork: Boolean,
    val hasGps: Boolean,
    val gpsAssistRequested: Boolean,
)

/**
 * Pure radio-scheduling policy for FindFamily's background location engine.
 *
 * - **Moving + network available:** active network request (10 s normal, 30 s
 *   power-save, 0 m displacement). GPS stays off unless network delivers
 *   unusable accuracy (> 100 m) or goes silent for [NETWORK_NO_LOCK_TIMEOUT_MS].
 * - **Moving + no network provider:** GPS-only fallback (60 s normal, 180 s
 *   power-save) with [LocationProviderPlan.usingGpsFallback] = true so the UI
 *   surfaces the battery warning.
 * - **Still:** GPS off; one low-power displacement-filtered network request
 *   (3 min normal, 5 min power-save, 75 m displacement) catches departures
 *   without spinning the GPS radio.
 * - **Always:** one PASSIVE request (30 s min interval) harvests fixes other
 *   apps already paid for at zero radio cost.
 */
object LocationProviderPolicy {
    /** Active NETWORK interval while moving on normal power. */
    const val ACTIVE_NETWORK_INTERVAL_MS: Long = 10_000L

    /** Active NETWORK interval while moving in power-save mode. */
    const val ACTIVE_NETWORK_INTERVAL_POWER_SAVE_MS: Long = 30_000L

    /** Low-power NETWORK interval while stationary on normal power. */
    const val STILL_NETWORK_INTERVAL_MS: Long = 3 * 60_000L

    /** Low-power NETWORK interval while stationary in power-save mode. */
    const val STILL_NETWORK_INTERVAL_POWER_SAVE_MS: Long = 5 * 60_000L

    /** Displacement filter (meters) on the stationary low-power NETWORK request. */
    const val STILL_NETWORK_MIN_DISTANCE_METERS: Float = 75f

    /** Active GPS interval on normal power. */
    const val GPS_INTERVAL_MS: Long = 60_000L

    /** Active GPS interval in power-save mode. */
    const val GPS_INTERVAL_POWER_SAVE_MS: Long = 180_000L

    /** Minimum callback spacing for PASSIVE_PROVIDER (zero radio cost). */
    const val PASSIVE_INTERVAL_MS: Long = 30_000L

    /**
     * How long NETWORK_PROVIDER may stay silent while moving before GPS assist
     * starts in parallel. Exceeds both normal (10 s) and power-save (30 s)
     * network cadences with margin for radio stalls.
     */
    const val NETWORK_NO_LOCK_TIMEOUT_MS: Long = 60_000L

    /**
     * True iff GPS should run alongside NETWORK_PROVIDER because network is
     * either silent past [NETWORK_NO_LOCK_TIMEOUT_MS] or delivering fixes too
     * coarse for display. Evaluated on every network fix and heartbeat tick so
     * no separate watchdog coroutine is needed.
     */
    fun shouldAssistWithGps(state: GpsAssistState): Boolean {
        if (!state.isMoving || !state.hasNetwork) return false
        val referenceMs =
            if (state.lastNetworkFixElapsedMs > 0L) {
                state.lastNetworkFixElapsedMs
            } else {
                state.networkRequestElapsedMs
            }
        if (referenceMs > 0L && state.nowElapsedMs - referenceMs >= NETWORK_NO_LOCK_TIMEOUT_MS) {
            return true
        }
        if (state.lastNetworkFixElapsedMs > 0L) {
            return !FixPolicy.isUsableAccuracy(state.lastNetworkFixAccuracyMeters)
        }
        return false
    }

    /** Computes the desired provider requests for the current motion and power state. */
    fun plan(input: ProviderPlanInput): LocationProviderPlan {
        val network =
            if (!input.hasNetwork) {
                null
            } else if (input.isMoving) {
                ProviderRequest(
                    intervalMs =
                        if (input.powerSave) {
                            ACTIVE_NETWORK_INTERVAL_POWER_SAVE_MS
                        } else {
                            ACTIVE_NETWORK_INTERVAL_MS
                        },
                    minDistanceMeters = 0f,
                )
            } else {
                ProviderRequest(
                    intervalMs =
                        if (input.powerSave) {
                            STILL_NETWORK_INTERVAL_POWER_SAVE_MS
                        } else {
                            STILL_NETWORK_INTERVAL_MS
                        },
                    minDistanceMeters = STILL_NETWORK_MIN_DISTANCE_METERS,
                )
            }

        val needsGps = input.isMoving && input.hasGps && (!input.hasNetwork || input.gpsAssistRequested)
        val gps =
            if (needsGps) {
                ProviderRequest(
                    intervalMs = if (input.powerSave) GPS_INTERVAL_POWER_SAVE_MS else GPS_INTERVAL_MS,
                    minDistanceMeters = 0f,
                )
            } else {
                null
            }

        val passive = ProviderRequest(intervalMs = PASSIVE_INTERVAL_MS, minDistanceMeters = 0f)
        return LocationProviderPlan(
            network = network,
            gps = gps,
            passive = passive,
            usingGpsFallback = !input.hasNetwork,
        )
    }
}
