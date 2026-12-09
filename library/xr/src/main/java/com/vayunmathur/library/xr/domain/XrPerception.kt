package com.vayunmathur.library.xr.domain

/**
 * Pure snapshots of Jetpack XR perception (planes, device pose, raycast
 * hits), decoupled from the XR runtime so consumers such as a measuring
 * app can map them onto their own domain types and unit-test that mapping
 * on the JVM without a headset. All positions are metres in the XR world
 * frame (gravity-aligned, +Y up), matching the runtime's Pose units.
 */

/** A metric 3D point/vector in the XR world frame. */
data class XrVec3(val x: Double, val y: Double, val z: Double) {
    fun isFinite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()
}

/** Orientation class of a detected plane. */
enum class XrPlaneKind { HorizontalUp, HorizontalDown, Vertical, Unknown }

/** One detected plane: centre, orientation class and extents in metres. */
data class XrPlaneSnapshot(
    val centre: XrVec3,
    val kind: XrPlaneKind,
    val widthM: Double,
    val heightM: Double,
    val isTracking: Boolean,
) {
    /** Absolute dot of the plane normal with gravity-up (1 horizontal, 0 vertical), null if unknown. */
    val normalDotUp: Double?
        get() = when (kind) {
            XrPlaneKind.HorizontalUp, XrPlaneKind.HorizontalDown -> 1.0
            XrPlaneKind.Vertical -> 0.0
            XrPlaneKind.Unknown -> null
        }
}

/** One raycast hit against a tracked plane (or another trackable). */
data class XrHitSnapshot(
    val position: XrVec3,
    val distanceM: Double,
    val onPlane: Boolean,
    val normalDotUp: Double?,
)

/**
 * One perception frame: where the device (head) is and what planes exist.
 * The all-empty value is the honest fallback off XR or before tracking.
 */
data class XrPerceptionSnapshot(
    val devicePosition: XrVec3? = null,
    val deviceForward: XrVec3? = null,
    val deviceTracking: Boolean = false,
    val planes: List<XrPlaneSnapshot> = emptyList(),
) {
    val hasPlane: Boolean get() = planes.any { it.isTracking }
    val isTracking: Boolean get() = deviceTracking

    companion object {
        /** No perception: the fallback on phones, watches and TVs. */
        val None = XrPerceptionSnapshot()
    }
}
