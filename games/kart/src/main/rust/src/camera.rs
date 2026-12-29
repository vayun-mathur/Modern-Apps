//! Studied MK8D Elastic Chase Camera: outside drift yaw lag (`~8°-14°` revealing the 3/4 side
//! slide, turned front wheels, and sparking rear tires) + elastic boost forward-pullback (`+1.4m`)
//! and FOV widening (`60° -> 68°-72°`), plus Anti-Grav roll, ramp pitch, and hit micro-shake.

use crate::physics::KartBody;
use crate::race::{CAM_DIST, CAM_HEIGHT, CAM_LOOK_AHEAD};

/// Per-seat dynamic chase-camera juice (drift yaw lag, elastic boost pullback, FOV punch, roll).
#[derive(Debug, Clone, Copy)]
pub struct CameraJuice {
    /// Smoothed vertical FOV in degrees (`60.0°` normal -> `68.0°-72.0°` boost punch).
    pub fov_deg: f32,
    /// Smoothed camera roll in radians (follows banked / 90° Anti-Gravity wall-rides + drift lean).
    pub roll_rad: f32,
    /// Smoothed lateral drift counter-sway in metres.
    pub sway: f32,
    /// Smoothed outside drift yaw lag in radians (`~8°-14°` toward the outside of the corner).
    pub drift_yaw_lag: f32,
    /// Elastic chase-distance stretch on boost onset (`0.0..~1.45 m`) so kart visibly surges ahead.
    pub boost_pull: f32,
    /// Smoothed airborne ramp pitch lift in metres.
    pub air_pitch: f32,
    /// Decaying hit micro-shake amplitude (`0..1`).
    pub shake: f32,
    /// Smoothed underwater caustic/fog factor (`0..1`).
    pub underwater_blend: f32,
}

impl Default for CameraJuice {
    fn default() -> Self {
        Self {
            fov_deg: 60.0,
            roll_rad: 0.0,
            sway: 0.0,
            drift_yaw_lag: 0.0,
            boost_pull: 0.0,
            air_pitch: 0.0,
            shake: 0.0,
            underwater_blend: 0.0,
        }
    }
}

/// Complete camera frame for one viewport pass (position, target, rolled up vector, FOV, underwater).
#[derive(Debug, Clone, Copy)]
pub struct CameraFrame {
    /// Camera world eye position.
    pub pos: [f32; 3],
    /// Camera world look-at point.
    pub look: [f32; 3],
    /// Camera rolled up direction (unit vector).
    pub up: [f32; 3],
    /// Vertical field of view in degrees (`60°..72°`).
    pub fov_deg: f32,
    /// Underwater caustic/fog tint factor (`0.0..1.0`).
    pub underwater: f32,
}

/// Step per-seat elastic chase-camera juice at 60 Hz from live kart physics.
pub(crate) fn tick_camera_juice(cj: &mut CameraJuice, kart: &KartBody, dt: f32) {
    let boosting = kart.boost_left > 0.0
        || kart.star_left > 0.0
        || kart.bullet_left > 0.0
        || kart.xform.grinding_rail;
    let target_fov = if boosting { 72.0 } else { 60.0 };
    let target_pull = if boosting { 1.45 } else { 0.0 };

    // Drift yaw lag: smoothly swings ~8°-14° toward the OUTSIDE of the corner during a drift so
    // the player sees the 3/4 side-rear silhouette, turned front wheels, and sparking rear tires!
    let drift_sign = if kart.xform.drift_lock_dir != 0 {
        kart.xform.drift_lock_dir as f32
    } else if kart.drift_slip_angle.abs() > 0.08 {
        kart.drift_slip_angle.signum()
    } else {
        0.0
    };
    let target_yaw_lag = if drift_sign != 0.0 && kart.air_height <= 0.15 {
        let steer_in = (kart.steer_visual * drift_sign).clamp(-0.6, 1.0);
        // Right drift (+1) -> camera lags left (-yaw), ~9.5°-13.2° (0.165..0.230 rad)
        -drift_sign * (0.185 + 0.045 * steer_in)
    } else {
        0.0
    };

    let target_roll =
        kart.mag_bank * 0.62 + if drift_sign != 0.0 { kart.steer_visual * 0.075 } else { 0.0 };
    let target_sway = if drift_sign != 0.0 { -drift_sign * 0.85 } else { 0.0 };
    let target_air = (kart.air_height * 0.22).clamp(0.0, 2.2);
    let target_uw = if kart.xform.underwater { 1.0 } else { 0.0 };

    let k = (8.0 * dt).min(1.0);
    // Elastic boost spring: surges outward fast on boost onset, reels back smoothly on decay!
    let pull_k =
        if target_pull > cj.boost_pull { (11.5 * dt).min(1.0) } else { (4.8 * dt).min(1.0) };
    let yaw_k = if target_yaw_lag.abs() > cj.drift_yaw_lag.abs() {
        (6.5 * dt).min(1.0)
    } else {
        (5.2 * dt).min(1.0)
    };

    cj.fov_deg += (target_fov - cj.fov_deg) * k;
    cj.boost_pull += (target_pull - cj.boost_pull) * pull_k;
    cj.drift_yaw_lag += (target_yaw_lag - cj.drift_yaw_lag) * yaw_k;
    cj.roll_rad += (target_roll - cj.roll_rad) * (6.5 * dt).min(1.0);
    cj.sway += (target_sway - cj.sway) * k;
    cj.air_pitch += (target_air - cj.air_pitch) * k;
    cj.underwater_blend += (target_uw - cj.underwater_blend) * (5.0 * dt).min(1.0);
    cj.shake = (cj.shake - dt * 2.4).max(0.0);
}

/// Compute the live chase-camera frame with elastic drift yaw lag and boost forward pullback.
pub(crate) fn compute_camera_frame(
    kart: &KartBody,
    cj: CameraJuice,
    look_back: bool,
    ticks: u64,
) -> CameraFrame {
    let dir = if look_back { -1.0 } else { 1.0 };
    let cam_yaw = if look_back { kart.yaw } else { kart.yaw + cj.drift_yaw_lag };
    let (fx, fz) = (cam_yaw.sin(), -cam_yaw.cos());
    let (rx, rz) = (-fz, fx);
    let dist = CAM_DIST + cj.boost_pull;
    let shake_t = ticks as f32 * 1.9;
    let sx = shake_t.sin() * cj.shake * 0.35;
    let sy = (shake_t * 1.37).cos() * cj.shake * 0.28;
    let pos = [
        kart.x - fx * dist * dir + rx * cj.sway + rx * sx,
        kart.y + CAM_HEIGHT + if kart.gliding { 1.2 } else { 0.0 } + cj.air_pitch * 0.45 + sy,
        kart.z - fz * dist * dir + rz * cj.sway + rz * sx,
    ];
    let (lfx, lfz) = (kart.yaw.sin(), -kart.yaw.cos());
    let look = [
        kart.x + (fx * 0.65 + lfx * 0.35) * CAM_LOOK_AHEAD * dir,
        kart.y + 1.0 + cj.air_pitch * 0.25,
        kart.z + (fz * 0.65 + lfz * 0.35) * CAM_LOOK_AHEAD * dir,
    ];
    let roll = cj.roll_rad * dir;
    let (sr, cr) = roll.sin_cos();
    let up = [rx * sr, cr, rz * sr];
    CameraFrame { pos, look, up, fov_deg: cj.fov_deg, underwater: cj.underwater_blend }
}
