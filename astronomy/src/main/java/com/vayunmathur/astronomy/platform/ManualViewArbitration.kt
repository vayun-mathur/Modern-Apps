package com.vayunmathur.astronomy.platform

import com.vayunmathur.library.sensor.DeviceOrientation
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/**
 * How far the phone must rotate, in degrees, from the orientation at which
 * the user took manual control of the sky view before orientation tracking
 * re-engages and the manual pan is dropped.
 */
const val REENGAGE_ROTATION_DEG = 45.0

/**
 * True when sensor tracking should drive the view again: the phone has
 * rotated at least [REENGAGE_ROTATION_DEG] from [anchor] (the orientation
 * when manual control took over) to [current]. When manual control was
 * taken with no sensor sample available ([anchor] is null) there is no
 * reference to measure a rotation from, so the first sample that does
 * arrive re-engages tracking instead of leaving the manual view locked
 * forever. A missing [current] sample never re-engages.
 */
fun shouldReengageTracking(
    anchor: DeviceOrientation?,
    current: DeviceOrientation?,
): Boolean {
    if (current == null) return false
    if (anchor == null) return true
    // The epsilon only absorbs floating-point noise in the acos at the
    // boundary; a rotation of exactly 45 degrees re-engages.
    return orientationRotationDeg(anchor, current) >= REENGAGE_ROTATION_DEG - ROTATION_EPSILON_DEG
}

/**
 * The rotation angle, in degrees, between two device orientations as the
 * code represents them: the angle between the two pointing frames, where a
 * frame is the pointing direction (azimuth/altitude of the phone's back)
 * plus the device-up direction implied by the view rotation about that
 * pointing axis. Pure pointing changes, pure rolls about the viewing axis,
 * and any composition of the two all contribute to the one angle.
 */
fun orientationRotationDeg(
    from: DeviceOrientation,
    to: DeviceOrientation,
): Double {
    val (f1, u1) = orientationFrame(from)
    val (f2, u2) = orientationFrame(to)
    val r1 = cross(f1, u1)
    val r2 = cross(f2, u2)
    val trace = dot(f1, f2) + dot(u1, u2) + dot(r1, r2)
    val cosAngle = ((trace - 1.0) / 2.0).coerceIn(-1.0, 1.0)
    return Math.toDegrees(acos(cosAngle))
}

/** A minimal 3D vector for the frame math above, in east/north/up axes. */
private data class Vec3(
    val x: Double,
    val y: Double,
    val z: Double,
)

/** The pointing direction and device-up direction of one orientation sample. */
private fun orientationFrame(orientation: DeviceOrientation): Pair<Vec3, Vec3> {
    val az = orientation.pointingAzRad
    val alt = orientation.pointingAltRad
    // Pointing (the phone's back) in east/north/up: azimuth runs from north
    // toward east, altitude above the horizon.
    val forward =
        Vec3(
            x = cos(alt) * sin(az),
            y = cos(alt) * cos(az),
            z = sin(alt),
        )
    // Celestial up (the zenith) projected into the plane facing the viewer,
    // which is the direction of increasing altitude; it stays well defined
    // even at the zenith/nadir, where the unprojected zenith would vanish.
    val celestialUp =
        Vec3(
            x = -sin(alt) * sin(az),
            y = -sin(alt) * cos(az),
            z = cos(alt),
        )
    // Device up is celestial up rotated about the pointing axis by the roll
    // the orientation carries: viewRotationDeg is the negative of that roll
    // (see OrientationManager.viewRotationFromDeviceToWorld).
    val roll = -orientation.viewRotationRad
    val across = cross(forward, celestialUp)
    val up =
        Vec3(
            x = celestialUp.x * cos(roll) + across.x * sin(roll),
            y = celestialUp.y * cos(roll) + across.y * sin(roll),
            z = celestialUp.z * cos(roll) + across.z * sin(roll),
        )
    return forward to up
}

private fun cross(
    a: Vec3,
    b: Vec3,
): Vec3 =
    Vec3(
        x = a.y * b.z - a.z * b.y,
        y = a.z * b.x - a.x * b.z,
        z = a.x * b.y - a.y * b.x,
    )

private fun dot(
    a: Vec3,
    b: Vec3,
): Double = a.x * b.x + a.y * b.y + a.z * b.z

private const val ROTATION_EPSILON_DEG = 1e-6
