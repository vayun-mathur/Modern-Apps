package com.vayunmathur.findfamily.core

import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Pure pair-ID verdicts + future-skew clamp (GHSA-x94x-v6f7-wwpp). Generation stays platform-side. */
object PairAuth {
    const val PAIR_ID_BYTES = 16
    const val MAX_FUTURE_SKEW_SECONDS = 5 * 60L
    enum class InboundVerdict { ACCEPT_PIN, ACCEPT_MATCH, ACCEPT_LEGACY, DROP_MISMATCH, DROP_MISSING }
    fun checkInbound(expected: String?, incoming: String?): InboundVerdict {
        if (expected == null) return if (incoming == null) InboundVerdict.ACCEPT_LEGACY else InboundVerdict.ACCEPT_PIN
        if (incoming == null) return InboundVerdict.DROP_MISSING
        return if (incoming == expected) InboundVerdict.ACCEPT_MATCH else InboundVerdict.DROP_MISMATCH
    }
    fun clampReportedAt(reportedAt: Instant, now: Instant): Instant {
        val latest = now + MAX_FUTURE_SKEW_SECONDS.seconds
        return if (reportedAt > latest) latest else reportedAt
    }
    fun logPreview(pairId: String?): String = pairId?.take(4)?.let { "$it…" } ?: "absent"
}

/** Waypoint membership with 1.2x exit hysteresis (enter < range, stay < range*1.2). */
object WaypointMembership {
    const val EXIT_HYSTERESIS = 1.2
    fun currentWaypointId(coord: Coord, prevId: Long?, waypoints: List<Triple<Long, Coord, Double>>): Long? {
        val inside = waypoints.firstOrNull { haversineMeters(coord, it.second) < it.third }
        if (inside != null) return inside.first
        val prev = waypoints.firstOrNull { it.first == prevId } ?: return null
        return if (haversineMeters(coord, prev.second) < prev.third * EXIT_HYSTERESIS) prevId else null
    }
}
