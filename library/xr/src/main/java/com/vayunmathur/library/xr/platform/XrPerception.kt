package com.vayunmathur.library.xr.platform

import android.content.Context
import androidx.xr.arcore.Anchor
import androidx.xr.arcore.AnchorCreateSuccess
import androidx.xr.arcore.ArDevice
import androidx.xr.arcore.Plane
import androidx.xr.arcore.hitTest
import androidx.xr.arcore.TrackingState
import androidx.xr.runtime.Config
import androidx.xr.runtime.DeviceTrackingMode
import androidx.xr.runtime.PlaneTrackingMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.SessionConfigureSuccess
import androidx.xr.runtime.SessionCreateSuccess
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Ray
import androidx.xr.runtime.math.Vector3
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.xr.domain.XrHitSnapshot
import com.vayunmathur.library.xr.domain.XrPerceptionSnapshot
import com.vayunmathur.library.xr.domain.XrPlaneKind
import com.vayunmathur.library.xr.domain.XrPlaneSnapshot
import com.vayunmathur.library.xr.domain.XrVec3
import kotlinx.coroutines.CancellationException

/**
 * The only code that touches Jetpack XR perception APIs (ARCore train):
 * detected planes, the device (head) pose, centre-ray raycasts and
 * anchors. Everything it returns is a pure snapshot from `domain/`, so
 * consumers never name `androidx.xr.*` types.
 *
 * A session exists only on an XR device; [create] returns null everywhere
 * else (and on XR devices that refuse a session), and callers must fall
 * back to their flat/non-XR path. Reading [snapshot]/[centreHit] is cheap
 * state reads plus one synchronous raycast, safe to poll from a page's
 * reticle loop.
 */
class XrPerception private constructor(private val session: Session) {

    private val device: ArDevice = ArDevice.getInstance(session)
    private val planesFlow = Plane.subscribe(session)

    /** The latest device pose plus every currently detected plane. */
    fun snapshot(): XrPerceptionSnapshot {
        val deviceState = device.state.value
        val pose = deviceState.devicePose
        return XrPerceptionSnapshot(
            devicePosition = pose.translation.toXrVec3(),
            deviceForward = pose.forward.toXrVec3(),
            deviceTracking = deviceState.trackingState == TrackingState.TRACKING,
            planes = planesFlow.value.mapNotNull { it.toSnapshot() },
        )
    }

    /**
     * Raycast from the device pose along its forward (-Z) direction — the
     * headset equivalent of a phone's centre reticle. Nearest hit wins;
     * plane hits report their orientation class so consumers can apply
     * their own plane-sanity policy.
     */
    fun centreHit(): XrHitSnapshot? {
        val deviceState = device.state.value
        if (deviceState.trackingState != TrackingState.TRACKING) return null
        val pose = deviceState.devicePose
        val hits = runCatching { hitTest(session, Ray(pose.translation, pose.forward)) }
            .getOrNull() ?: return null
        val hit = hits.minByOrNull { it.distance } ?: return null
        val plane = hit.trackable as? Plane
        val kind = plane?.type?.toKind() ?: XrPlaneKind.Unknown
        return XrHitSnapshot(
            position = hit.hitPose.translation.toXrVec3(),
            distanceM = hit.distance.toDouble(),
            onPlane = plane != null,
            normalDotUp = XrPlaneSnapshot(
                centre = hit.hitPose.translation.toXrVec3(),
                kind = kind,
                widthM = 0.0,
                heightM = 0.0,
                isTracking = true,
            ).normalDotUp,
        )
    }

    /**
     * Create a world anchor at [position]. Anchors keep a measured point
     * fixed in the world frame as the user moves; returns false when the
     * runtime refuses (tracking unavailable, resources exhausted).
     */
    @Suppress("TooGenericExceptionCaught")
    fun createAnchor(position: XrVec3): Boolean {
        if (!position.isFinite()) return false
        val pose = Pose(
            Vector3(position.x.toFloat(), position.y.toFloat(), position.z.toFloat()),
            Quaternion.Identity,
        )
        return try {
            Anchor.create(session, pose) is AnchorCreateSuccess
        } catch (e: RuntimeException) {
            runCatching { Log.status(TAG, "Anchor.create failed", e) }
            false
        }
    }

    private fun Plane.toSnapshot(): XrPlaneSnapshot? {
        val state = state.value
        return XrPlaneSnapshot(
            centre = state.centerPose.translation.toXrVec3(),
            kind = type.toKind(),
            widthM = state.extents.width.toDouble(),
            heightM = state.extents.height.toDouble(),
            isTracking = state.trackingState == TrackingState.TRACKING,
        )
    }

    /** Factory for [XrPerception] sessions. */
    companion object {
        private const val TAG = "XrPerception"

        // Broad catch at the XR runtime boundary: rethrows CancellationException and maps any
        // unsupported-device or runtime failure to null so flat devices fall back cleanly.
        @Suppress("TooGenericExceptionCaught")
        private inline fun <T> runXrStep(
            step: String,
            block: () -> T,
        ): T? =
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                runCatching { Log.status(TAG, "$step failed", t) }
                null
            }

        /**
         * Create a perception session for [context], or null when this
         * device cannot provide one (every phone/watch/TV, and XR devices
         * that refuse). Never throws for an unsupported device.
         */
        suspend fun create(context: Context): XrPerception? {
            val result = runXrStep("XR Session.create") { Session.create(context) } ?: return null
            val session = (result as? SessionCreateSuccess)?.session ?: return null
            // Perception is opt-in per session: plane and device tracking
            // default to DISABLED, and hitTest throws while plane
            // tracking is off, so enable both before exposing the session.
            val config = Config.Builder()
                .setPlaneTracking(PlaneTrackingMode.HORIZONTAL_AND_VERTICAL)
                .setDeviceTracking(DeviceTrackingMode.SPATIAL)
                .build()
            val configured = runXrStep("XR session.configure") { session.configure(config) }
            if (configured !is SessionConfigureSuccess) {
                return null
            }
            return runXrStep("XrPerception init") { XrPerception(session) }
        }
    }
}

private fun Vector3.toXrVec3(): XrVec3 = XrVec3(x.toDouble(), y.toDouble(), z.toDouble())

private fun androidx.xr.arcore.PlaneType.toKind(): XrPlaneKind = when (this) {
    androidx.xr.arcore.PlaneType.HORIZONTAL_UPWARD_FACING -> XrPlaneKind.HorizontalUp
    androidx.xr.arcore.PlaneType.HORIZONTAL_DOWNWARD_FACING -> XrPlaneKind.HorizontalDown
    androidx.xr.arcore.PlaneType.VERTICAL -> XrPlaneKind.Vertical
    else -> XrPlaneKind.Unknown
}
