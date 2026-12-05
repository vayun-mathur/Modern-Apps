package com.vayunmathur.astronomy.domain.projection

import androidx.compose.ui.geometry.Offset
import com.vayunmathur.astronomy.domain.engine.AltAz
import kotlin.math.abs

/**
 * Returns this view zoomed by [zoomFactor] (above 1 zooms in) about the
 * screen [centroid], so the sky point under the centroid stays under it.
 *
 * The sky point at the centroid is unprojected under the current view, the
 * field of view is scaled and clamped, and the center is then refined until
 * that same sky point reprojects onto the centroid under the new field of
 * view: each pass moves the center, through the candidate projection, by
 * half the remaining screen error (a full step overshoots at wide fields of
 * view, where the projection stretches fastest). A zoom already clamped at
 * a field-of-view limit leaves the view untouched, so pinching against the
 * limit never drifts the center.
 */
fun ViewState.zoomedAbout(
    centroid: Offset,
    zoomFactor: Float,
): ViewState {
    if (!zoomFactor.isFinite() || zoomFactor <= 0f) return this
    val newFov = ViewState.clampFov(fovDeg / zoomFactor)
    if (newFov == fovDeg) return this
    val skyAtCentroid = StereographicProjection(this).unproject(centroid) ?: return copy(fovDeg = newFov)
    var candidate = copy(fovDeg = newFov)
    var best = candidate
    var bestError = Float.POSITIVE_INFINITY
    repeat(ZOOM_REFINE_PASSES) {
        val projection = StereographicProjection(candidate)
        val landed = projection.project(skyAtCentroid)
        if (landed == null) {
            // The centroid's sky point fell outside the candidate's cull
            // disk (a large zoom step from a screen corner): center on it
            // and refine from there, where it is visible by construction.
            candidate = candidate.copy(centerAzRad = skyAtCentroid.azRad, centerAltRad = skyAtCentroid.altRad)
            return@repeat
        }
        val errorX = landed.x - centroid.x
        val errorY = landed.y - centroid.y
        val error = abs(errorX) + abs(errorY)
        if (error < bestError) {
            bestError = error
            best = candidate
        }
        if (abs(errorX) < ZOOM_TOLERANCE_PX && abs(errorY) < ZOOM_TOLERANCE_PX) return candidate
        val newCenter =
            projection.unproject(
                Offset(
                    screenW / 2 + errorX * ZOOM_STEP_FRACTION,
                    screenH / 2 + errorY * ZOOM_STEP_FRACTION,
                ),
            ) ?: return best
        candidate = candidate.copy(centerAzRad = newCenter.azRad, centerAltRad = newCenter.altRad)
    }
    return best
}

/**
 * Returns this view panned by the screen-space [drag] offset, so the sky
 * moves with the finger: the new center is the sky point that sat at the
 * screen center minus the drag, which is the point that then sits at the
 * center — content follows the finger. Because the conversion goes through
 * the projection, the same pixel drag covers proportionally less sky at a
 * narrower (zoomed-in) field of view.
 */
fun ViewState.pannedBy(drag: Offset): ViewState {
    if (drag == Offset.Zero) return this
    val newCenter: AltAz =
        StereographicProjection(this).unproject(Offset(screenW / 2 - drag.x, screenH / 2 - drag.y))
            ?: return this
    return copy(centerAzRad = newCenter.azRad, centerAltRad = newCenter.altRad)
}

/**
 * Accumulates the pan component of one transform gesture until it is a
 * deliberate pan rather than centroid drift.
 *
 * Pinch gestures report pan and zoom together: spreading or closing the
 * fingers also moves their centroid a little, and that drift must not count
 * as panning (in device-pointing mode a pan takes manual control of the
 * view, while zoom alone must not). Feed each event's pan delta through
 * [consumePan]: deltas are withheld while the accumulated movement stays
 * within [slopPx]; the event that crosses the slop releases the full
 * accumulated pan at once, so the view does not jump when the pan channel
 * opens, and every later delta passes straight through. [beginGesture]
 * resets the accumulation for the next gesture.
 */
class GesturePanGate(
    private val slopPx: Float,
) {
    private var accumulatedPan = Offset.Zero

    /** True once the accumulated pan has crossed the slop for this gesture. */
    var isPanActive: Boolean = false
        private set

    /** Starts a new gesture: pan is withheld again until it crosses the slop. */
    fun beginGesture() {
        accumulatedPan = Offset.Zero
        isPanActive = false
    }

    /**
     * Feeds one event's pan delta and returns the pan to apply for that
     * event: [Offset.Zero] while the gesture has not yet panned beyond the
     * slop, the accumulated pan on the crossing event, and the delta itself
     * once the pan channel is open.
     */
    fun consumePan(pan: Offset): Offset {
        if (pan == Offset.Zero) return Offset.Zero
        if (isPanActive) return pan
        accumulatedPan += pan
        if (accumulatedPan.getDistance() <= slopPx) return Offset.Zero
        isPanActive = true
        val released = accumulatedPan
        accumulatedPan = Offset.Zero
        return released
    }
}

private const val ZOOM_REFINE_PASSES = 24
private const val ZOOM_STEP_FRACTION = 0.5f
private const val ZOOM_TOLERANCE_PX = 0.5f
