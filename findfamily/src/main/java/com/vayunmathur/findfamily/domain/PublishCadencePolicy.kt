package com.vayunmathur.findfamily.domain

import kotlin.math.abs

/** Record of the last outbound publish, used to deduplicate idle ticks. */
data class PublishedSnapshot(
    val fixElapsedNanos: Long,
    val battery: Float,
    val targetIds: Set<Long>,
    val publishedAtElapsedMs: Long,
)

/** Inputs to [PublishCadencePolicy.shouldPublish]. */
data class PublishCheckInput(
    val fixElapsedNanos: Long,
    val battery: Float,
    val targetIds: Set<Long>,
    val nowElapsedMs: Long,
    val last: PublishedSnapshot?,
    val isMoving: Boolean,
    val force: Boolean,
)

/**
 * Pure outbound publish deduplication and cadence policy.
 *
 * Avoids writing duplicate Room rows and running PQC encryptions every 30 s
 * when the phone is stationary with an unchanged fix, while publishing
 * immediately on:
 * - any forced check (forced-fix ceiling, direct sync),
 * - the first publish after service start,
 * - a fresh location fix (throttled to [MOVING_MIN_PUBLISH_GAP_MS] while
 *   moving so rapid GPS callbacks don't flood the relay),
 * - a newly added recipient or resumed sharing (`targetIds` grew),
 * - a meaningful battery change (>= [BATTERY_DELTA_THRESHOLD] % or crossing
 *   the low-battery alert threshold),
 * - periodic keepalive ([HEARTBEAT_INTERVAL_MS] moving,
 *   [STATIONARY_REPUBLISH_INTERVAL_MS] stationary).
 */
object PublishCadencePolicy {
    /** Main heartbeat loop cadence (ms) for timers, ceiling checks, and moving keepalive. */
    const val HEARTBEAT_INTERVAL_MS: Long = 30_000L

    /** Minimum gap (ms) between consecutive moving publishes when fixes stream rapidly. */
    const val MOVING_MIN_PUBLISH_GAP_MS: Long = 10_000L

    /** Maximum gap (ms) before republishing an unchanged fix while stationary. */
    const val STATIONARY_REPUBLISH_INTERVAL_MS: Long = 5 * 60_000L

    /** Minimum battery percentage change that triggers an immediate republish. */
    const val BATTERY_DELTA_THRESHOLD: Float = 2f

    private const val MIN_VALID_BATTERY: Float = 0f
    private const val MAX_VALID_BATTERY: Float = 100f

    /** True iff an outbound publish + self Room record should happen now. */
    fun shouldPublish(input: PublishCheckInput): Boolean {
        val last = input.last
        if (input.force || last == null) return true
        val elapsedSincePublish = input.nowElapsedMs - last.publishedAtElapsedMs
        if (input.fixElapsedNanos != last.fixElapsedNanos) {
            return !input.isMoving || elapsedSincePublish >= MOVING_MIN_PUBLISH_GAP_MS
        }
        if ((input.targetIds - last.targetIds).isNotEmpty()) return true
        if (batteryChangedSignificantly(last.battery, input.battery)) return true
        val maxGap = if (input.isMoving) HEARTBEAT_INTERVAL_MS else STATIONARY_REPUBLISH_INTERVAL_MS
        return elapsedSincePublish >= maxGap
    }

    private fun batteryChangedSignificantly(
        previous: Float,
        current: Float,
    ): Boolean {
        val prevValid = previous.isFinite() && previous in MIN_VALID_BATTERY..MAX_VALID_BATTERY
        val currValid = current.isFinite() && current in MIN_VALID_BATTERY..MAX_VALID_BATTERY
        if (!prevValid || !currValid) return false
        val crossedLow =
            (previous > WaypointMembershipPolicy.LOW_BATTERY_THRESHOLD) !=
                (current > WaypointMembershipPolicy.LOW_BATTERY_THRESHOLD)
        return crossedLow || abs(current - previous) >= BATTERY_DELTA_THRESHOLD
    }
}
