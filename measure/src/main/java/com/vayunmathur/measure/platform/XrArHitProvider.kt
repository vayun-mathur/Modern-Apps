package com.vayunmathur.measure.platform

import com.vayunmathur.library.xr.domain.XrHitSnapshot
import com.vayunmathur.library.xr.domain.XrPerceptionSnapshot
import com.vayunmathur.library.xr.platform.XrPerception
import com.vayunmathur.measure.domain.HitCandidate
import com.vayunmathur.measure.domain.HitKind
import com.vayunmathur.measure.domain.Vec3

/**
 * XR provider behind the same [ArHitProvider] seam as the phone's Rust
 * VIO provider: Jetpack XR perception (via `:library:xr`, the only
 * module naming `androidx.xr.*`) supplies detected planes, the device
 * pose and a centre-ray raycast, and this provider maps the nearest
 * hit onto the shared [HitCandidate]/[HitSelector] policy. The phone
 * path ([VioArHitProvider] over `measure_cv`) is untouched; this
 * provider is only installed when XR spatial capabilities are present
 * and a perception session exists, so the arm64-only native library
 * never enters the XR path.
 */
class XrArHitProvider(
    private val perception: () -> XrPerception?,
) : ArHitProvider, ArAnchorSink {

    override fun centreHit(sessionHandle: Long): HitCandidate? {
        val candidate = perception()?.centreHit()?.toHitCandidate() ?: return null
        // Same sanity policy as the phone path: distance range and
        // plane-orientation checks live in the shared selector.
        return com.vayunmathur.measure.domain.HitSelector.select(listOf(candidate))
    }

    override fun anchor(hit: HitCandidate): Boolean =
        perception()?.createAnchor(
            com.vayunmathur.library.xr.domain.XrVec3(hit.position.x, hit.position.y, hit.position.z),
        ) ?: false

    /** Latest perception frame (device pose, planes, tracking) for the page's tracking feed. */
    fun snapshot(): XrPerceptionSnapshot = perception()?.snapshot() ?: XrPerceptionSnapshot.None
}

/** Optional seam extension: providers that can fix a placed point in the world with a real anchor. */
interface ArAnchorSink {
    /** Create a world anchor at [hit]'s position; false when the provider cannot. */
    fun anchor(hit: HitCandidate): Boolean
}

/** Map an XR raycast hit onto the shared candidate type; the centre ray is on-axis by construction. */
fun XrHitSnapshot.toHitCandidate(): HitCandidate = HitCandidate(
    kind = if (onPlane) HitKind.Plane else HitKind.FeaturePoint,
    position = Vec3(position.x, position.y, position.z),
    distanceM = distanceM,
    angularErrorDeg = 0.0,
    normalDotUp = normalDotUp,
)
