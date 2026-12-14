package com.vayunmathur.camera.domain

import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.tan

/** One photo-sphere capture target: yaw (0..360) and pitch (-90..90), degrees. */
data class SphereWaypoint(val yawDeg: Float, val pitchDeg: Float)

/**
 * Photo-sphere waypoint layout derived from the capturing lens's field of view.
 *
 * The old layout used fixed angular steps (30°/40°/72°) chosen for one nominal
 * lens: on a narrower lens the steps exceed the frame, leaving unmatchable
 * gaps; on a wider lens they waste frames; and the ±60° ring plus missing
 * poles left the sphere's caps uncovered. Here every step is
 * `FOV * (1 - overlap)` — the standard 30–50% stitch overlap band — with the
 * per-row yaw step widened by `1 / cos(pitch)` (rings shrink toward the
 * poles), and explicit zenith/nadir shots at ±90°: a cap row alone only
 * touches the pole with its frame edge, which stitch seams and blend
 * borders discard, so the caps end up hollow without a shot pointed
 * straight up and straight down. An intermediate cap row is laid out
 * only for lenses whose pole shot cannot bridge from the top regular
 * row (see [MAX_POLE_ROW_GAP_DEG]).
 */
object SphereWaypoints {

    /** Fraction of each frame that must overlap its neighbour (stitch band 0.3–0.5). */
    const val OVERLAP_FRACTION = 0.4f

    /** Fallback frame FOV (portrait-held 1x wide lens) when the HAL reports none. */
    const val DEFAULT_H_FOV_DEG = 50f
    const val DEFAULT_V_FOV_DEG = 66f

    private const val FULL_CIRCLE_DEG = 360f
    private const val HALF_CIRCLE_DEG = 180f
    private const val POLE_DEG = 90f
    private const val MIN_STEP_DEG = 10f
    private const val MAX_YAW_STEP_DEG = 120f
    private const val MIN_ROW_DOTS = 3
    /** Frame edge must reach within this of the pole, else a cap row is added. */
    private const val POLE_COVERAGE_TOLERANCE_DEG = 1f

    /**
     * Largest pitch gap between the top regular row and a pole shot that
     * still stitches without an intermediate cap row: the pole frame must
     * stay inside the stitcher's gyro matching window (55°) of the top row
     * with margin, and the two frames must actually overlap (checked at the
     * call site against the pole frame's worst-direction reach).
     */
    private const val MAX_POLE_ROW_GAP_DEG = 52f
    /** Full-frame (35mm) sensor dimensions: width x height in mm. */
    private const val FULL_FRAME_WIDTH_MM = 36f
    private const val FULL_FRAME_HEIGHT_MM = 24f
    private const val RAD_TO_DEG = 57.29577951308232f

    /**
     * Sphere waypoints for a frame with horizontal/vertical FOV [hFovDeg] /
     * [vFovDeg] (the upright capture frame's own axes). Row order is equator,
     * then alternating negative/positive pitch rows — the order the user is
     * guided through. Alternate rows are staggered by half a yaw step so each
     * frame has diagonal neighbours, not just ring neighbours.
     */
    fun generate(
        hFovDeg: Float,
        vFovDeg: Float,
        overlap: Float = OVERLAP_FRACTION,
    ): List<SphereWaypoint> {
        val h = hFovDeg.coerceIn(MIN_STEP_DEG, FULL_CIRCLE_DEG)
        val v = vFovDeg.coerceIn(MIN_STEP_DEG, HALF_CIRCLE_DEG)
        val ov = overlap.coerceIn(0f, 0.9f)
        val stepPitch = (v * (1f - ov)).coerceAtLeast(MIN_STEP_DEG)
        val equatorYawStep = (h * (1f - ov)).coerceAtLeast(MIN_STEP_DEG)

        // Pitch rows: multiples of stepPitch whose frame edge can still be
        // guided, plus a cap row at (pole - half vertical FOV) when the last
        // regular row leaves the pole uncovered.
        val pitches = mutableListOf(0f)
        var k = 1
        while (true) {
            val p = k * stepPitch
            if (p > POLE_DEG - v / 2f + POLE_COVERAGE_TOLERANCE_DEG) break
            pitches.add(p)
            pitches.add(-p)
            k++
        }
        val maxRow = pitches.maxOf { kotlin.math.abs(it) }
        // Cap row at (pole - half vertical FOV), added only when the pole
        // shots below cannot bridge from the top regular row on their own:
        // either the pitch gap to the pole exceeds the stitch matching
        // window, or the pole frame (which reaches half its smaller FOV
        // from the pole in its worst direction) would not overlap the top
        // row's frame at all. When the pole shot does bridge — the common
        // wide/main-lens case — the cap row is dropped, so the sweep no
        // longer demands a ring of shots at an odd angle like 57° whose
        // only job was touching the pole with a frame edge.
        val cap = POLE_DEG - v / 2f
        val poleBridgesAlone = POLE_DEG - maxRow <= MAX_POLE_ROW_GAP_DEG &&
            maxRow + v / 2f >= POLE_DEG - minOf(h, v) / 2f
        if (!poleBridgesAlone && cap > maxRow + POLE_COVERAGE_TOLERANCE_DEG) {
            pitches.add(cap)
            pitches.add(-cap)
        }
        // Equator first, then rows by increasing |pitch|, negative before positive.
        val orderedPitches = pitches.sortedWith(compareBy({ kotlin.math.abs(it) }, { it }))

        val out = ArrayList<SphereWaypoint>()
        for ((rowIndex, pitch) in orderedPitches.withIndex()) {
            val cosPitch = cos(Math.toRadians(pitch.toDouble())).toFloat().coerceAtLeast(0.05f)
            val yawStep = (equatorYawStep / cosPitch).coerceAtMost(MAX_YAW_STEP_DEG)
            val count = ceil(FULL_CIRCLE_DEG / yawStep).toInt().coerceAtLeast(MIN_ROW_DOTS)
            val step = FULL_CIRCLE_DEG / count
            val offset = if (rowIndex % 2 == 1) step / 2f else 0f
            for (i in 0 until count) {
                out.add(SphereWaypoint((offset + i * step) % FULL_CIRCLE_DEG, pitch))
            }
        }
        // Zenith and nadir, last: one shot pointed straight up and one
        // straight down. Yaw is meaningless at a pole (every yaw is the same
        // direction), so consumers must match these on pitch alone. A pole
        // frame covers the cap out to half its smaller FOV in every
        // direction, overlapping the cap row with real margin instead of
        // the cap row's edge-only touch of the pole.
        out.add(SphereWaypoint(0f, POLE_DEG))
        out.add(SphereWaypoint(0f, -POLE_DEG))
        return out
    }

    /**
     * Portrait-held frame FOV (horizontal, vertical) in degrees for a lens of
     * 35mm-equivalent focal length [eq35Mm]. A portrait frame's width spans
     * the sensor's 24mm dimension and its height the 36mm dimension.
     */
    fun fovFromEq35(eq35Mm: Float): Pair<Float, Float> {
        val eq = eq35Mm.coerceAtLeast(1f)
        val h = 2f * atan(FULL_FRAME_HEIGHT_MM / 2f / eq) * RAD_TO_DEG
        val v = 2f * atan(FULL_FRAME_WIDTH_MM / 2f / eq) * RAD_TO_DEG
        return h to v
    }

    /** Focal length in pixels per unit frame width: `f_px / width` for [hFovDeg]. */
    fun focalOverWidth(hFovDeg: Float): Float {
        val halfRad = Math.toRadians(hFovDeg.coerceIn(1f, 179f).toDouble()) / 2.0
        return (0.5 / tan(halfRad)).toFloat()
    }
}

/**
 * Pure orientation math for fused-sensor (rotation-vector / accel+magnetometer)
 * sphere tracking: the relative rotation from the sweep-start orientation to
 * the current one, decomposed into guide yaw/pitch.
 */
object SphereOrientation {

    private const val RAD_TO_DEG = 57.29577951308232f

    /**
     * Relative rotation `refᵀ · cur` of two row-major 3×3 rotation matrices —
     * the current orientation expressed in the sweep-start device frame.
     */
    fun relativeRotation(ref: FloatArray, cur: FloatArray): FloatArray {
        val out = FloatArray(9)
        for (i in 0..2) {
            for (j in 0..2) {
                out[i * 3 + j] = ref[i] * cur[j] + ref[3 + i] * cur[3 + j] + ref[6 + i] * cur[6 + j]
            }
        }
        return out
    }

    /**
     * (yaw, pitch) in degrees of a relative rotation [rel] (row-major 3×3),
     * decomposed as `Ry(yaw) · Rx(pitch)`: yaw about the start-frame up axis,
     * pitch about its right axis. Exact for pure yaw or pure pitch. At the
     * ±90° pole waypoints the extracted yaw is arbitrary (gimbal lock), so
     * pole targets are matched and drawn on pitch alone.
     */
    fun yawPitchDegrees(rel: FloatArray): Pair<Float, Float> {
        val yaw = atan2(rel[2], rel[8]) * RAD_TO_DEG
        val pitch = atan2(-rel[5], rel[4]) * RAD_TO_DEG
        return yaw to pitch
    }

    /** Smallest signed difference of an angle in degrees, normalized to (-180, 180]. */
    fun wrapDegrees(deg: Float): Float {
        var d = deg % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    /**
     * Signed on-screen offset of a waypoint at [targetDeg] from the current
     * heading [currentDeg]. Waypoint yaws live in [0, 360) while the fused
     * heading lives in [-180, 180), so the raw difference is meaningless
     * across the ±180° seam (a waypoint 20° ahead reads as 340° away);
     * every consumer — guide-dot drawing and capture matching alike — must
     * go through this wrap or the dots vanish past the seam.
     */
    fun angleOffsetDegrees(targetDeg: Float, currentDeg: Float): Float =
        wrapDegrees(targetDeg - currentDeg)
}
