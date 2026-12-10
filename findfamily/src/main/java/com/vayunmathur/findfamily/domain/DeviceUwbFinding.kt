package com.vayunmathur.findfamily.domain

/** One UWB ranging sample for an own-device find session. */
data class DeviceUwbSample(
    val distanceMeters: Double?,
    val azimuthDeg: Double?,
    val atMillis: Long,
    val peerDisconnected: Boolean = false,
)

/** UI state for finding an own device (phone <-> watch) over UWB. Device-only, never a member feature. */
sealed interface DeviceUwbState {
    data object Unavailable : DeviceUwbState
    data object Searching : DeviceUwbState
    data class Ranging(val distanceMeters: Double, val azimuthDeg: Double?, val stale: Boolean = false) : DeviceUwbState
}

/** Distance smoothing (median of the last samples) and stale handling for the ranging UI. */
object DeviceUwbSmoothing {
    const val STALE_AFTER_MS = 5_000L
    const val WINDOW = 5

    fun smoothedDistance(samples: List<DeviceUwbSample>): Double? {
        val distances = samples.mapNotNull { it.distanceMeters?.takeIf { d -> d.isFinite() && d >= 0.0 } }
            .takeLast(WINDOW)
            .sorted()
        if (distances.isEmpty()) return null
        return distances[distances.size / 2]
    }

    fun state(samples: List<DeviceUwbSample>, nowMillis: Long, available: Boolean): DeviceUwbState {
        if (!available) return DeviceUwbState.Unavailable
        val latest = samples.lastOrNull() ?: return DeviceUwbState.Searching
        val last = samples.lastOrNull { it.distanceMeters?.let { d -> d.isFinite() && d >= 0.0 } == true }
            ?: return DeviceUwbState.Searching
        val distance = smoothedDistance(samples) ?: return DeviceUwbState.Searching
        val azimuth = samples.lastOrNull { it.azimuthDeg?.isFinite() == true }?.azimuthDeg
        val stale = latest.peerDisconnected || nowMillis - last.atMillis > STALE_AFTER_MS
        return DeviceUwbState.Ranging(
            distanceMeters = distance,
            azimuthDeg = azimuth,
            stale = stale,
        )
    }
}
