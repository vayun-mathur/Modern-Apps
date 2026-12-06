package com.vayunmathur.findfamily.domain

import com.vayunmathur.library.wearlink.findfamily.WearWatchLocation
import com.vayunmathur.library.wearlink.findfamily.wearDistanceMeters

/** Battery-aware cadence for watch-companion location publishing over the conduit. */
object WatchLocationCadence {
    const val MIN_INTERVAL_MS = 5 * 60_000L
    const val MAX_INTERVAL_MS = 15 * 60_000L
    const val SIGNIFICANT_MOVE_METERS = 100.0

    /**
     * Whether a new watch fix should be published now: first fix always;
     * then at most every [MIN_INTERVAL_MS] unless moved significantly, and
     * at least every [MAX_INTERVAL_MS] while publishing keeps running.
     * This signal is own-device awareness only (phone <-> watch conduit);
     * it never enters the member location published to other members.
     */
    fun shouldPublish(
        lastPublishedAtMillis: Long,
        lastLatE7: Int?,
        lastLonE7: Int?,
        candidate: WearWatchLocation,
    ): Boolean {
        if (lastPublishedAtMillis <= 0L) return true
        val elapsed = candidate.updatedAtMillis - lastPublishedAtMillis
        if (elapsed >= MAX_INTERVAL_MS) return true
        if (elapsed < MIN_INTERVAL_MS) return false
        if (lastLatE7 == null || lastLonE7 == null) return true
        return wearDistanceMeters(lastLatE7, lastLonE7, candidate.latE7, candidate.lonE7) >= SIGNIFICANT_MOVE_METERS
    }
}

