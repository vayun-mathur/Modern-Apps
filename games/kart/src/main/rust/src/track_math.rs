//! Analytical Sunset Oval geometry and angle/lateral helpers for [`crate::track`].

use crate::track::{TrackPoint, HALF_WIDTH, RADIUS, STRAIGHT, TRACK_LENGTH};

const CAP_CX: f32 = STRAIGHT / 2.0;
const CAP_CX_LEFT: f32 = -STRAIGHT / 2.0;

pub(crate) fn wrap(s: f32) -> f32 {
    s.rem_euclid(TRACK_LENGTH)
}

/// Mirror a centerline point horizontally across X = 0 while preserving valid right-handed normals.
pub(crate) fn mirror_point(p: TrackPoint) -> TrackPoint {
    let tx = -p.tx;
    let tz = p.tz;
    TrackPoint { x: -p.x, y: p.y, z: p.z, tx, ty: p.ty, tz, nx: -tz, nz: tx }
}

/// Centerline sample for Sunset Oval at arc distance `s` metres.
pub fn point_at(s: f32) -> TrackPoint {
    let s = wrap(s);
    let cap_len = std::f32::consts::PI * RADIUS;
    if s < STRAIGHT {
        TrackPoint {
            x: CAP_CX - s,
            y: 0.0,
            z: -RADIUS,
            tx: -1.0,
            ty: 0.0,
            tz: 0.0,
            nx: 0.0,
            nz: -1.0,
        }
    } else if s < STRAIGHT + cap_len {
        let (sin, cos) = ((s - STRAIGHT) / RADIUS).sin_cos();
        TrackPoint {
            x: CAP_CX_LEFT - RADIUS * sin,
            y: 0.0,
            z: -RADIUS * cos,
            tx: -cos,
            ty: 0.0,
            tz: sin,
            nx: -sin,
            nz: -cos,
        }
    } else if s < 2.0 * STRAIGHT + cap_len {
        let t = s - STRAIGHT - cap_len;
        TrackPoint {
            x: CAP_CX_LEFT + t,
            y: 0.0,
            z: RADIUS,
            tx: 1.0,
            ty: 0.0,
            tz: 0.0,
            nx: 0.0,
            nz: 1.0,
        }
    } else {
        let (sin, cos) = ((s - 2.0 * STRAIGHT - cap_len) / RADIUS).sin_cos();
        TrackPoint {
            x: CAP_CX + RADIUS * sin,
            y: 0.0,
            z: RADIUS * cos,
            tx: cos,
            ty: 0.0,
            tz: -sin,
            nx: sin,
            nz: cos,
        }
    }
}

/// Signed lateral offset in metres: positive is left of centre (`(-tz, tx)`).
pub fn lateral(x: f32, z: f32, p: &TrackPoint) -> f32 {
    (x - p.x) * p.nx + (z - p.z) * p.nz
}

/// True when the point is on Sunset Oval asphalt (with 0.5 m curb forgiveness).
pub fn on_track(x: f32, z: f32, p: &TrackPoint) -> bool {
    lateral(x, z, p).abs() <= HALF_WIDTH + 0.5 + 1e-4
}

/// Advance `s` by `ds` metres on Sunset Oval.
pub fn advance(s: f32, ds: f32) -> f32 {
    wrap(s + ds)
}

/// Yaw whose forward (`(sin y, -cos y)`) equals the horizontal tangent.
pub fn tangent_yaw(p: &TrackPoint) -> f32 {
    p.tx.atan2(-p.tz)
}

/// Signed heading error in radians between kart yaw and track tangent.
pub fn heading_error(yaw: f32, p: &TrackPoint) -> f32 {
    wrap_angle(tangent_yaw(p) - yaw)
}

/// Wrap to `[-PI, PI]`.
pub fn wrap_angle(a: f32) -> f32 {
    let two_pi = 2.0 * std::f32::consts::PI;
    let mut v = a.rem_euclid(two_pi);
    if v > std::f32::consts::PI {
        v -= two_pi;
    }
    v
}
