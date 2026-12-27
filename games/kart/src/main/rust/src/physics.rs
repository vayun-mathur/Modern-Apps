//! Arcade kart physics: one rigid body per seat, integrated on the race tick.
//!
//! Features speed classes (50cc / 100cc / 150cc), multi-tier drift charging
//! with release-to-boost mini-turbos (Blue → Orange), track boost pads,
//! invincibility stars (speed boost + off-road immunity + ramming), 3D track
//! elevation following, outer wall containment, wrong-way detection, and
//! elastic kart-to-kart bumping.
//!
//! Coordinates: +X right, +Z toward the viewer on the top straight, Y up.
//! A kart with yaw `y` faces `(sin y, -cos y)` in `(x, z)`.

use crate::track::{self, Track};

/// Top speed in m/s at full throttle on asphalt in 100cc.
pub const TOP_SPEED: f32 = 40.0;
/// Seconds 0 → top speed at full throttle (also the linear drag time constant).
pub const ACCEL_TIME: f32 = 2.2;
/// Seconds top speed → standstill at full brake.
pub const BRAKE_TIME: f32 = 1.1;
/// Yaw rate in rad/s at full steering lock and full speed.
pub const TURN_RATE: f32 = 2.4;
/// Fraction of speed kept through full lock while drifting.
pub const DRIFT_KEEP: f32 = 0.88;
/// Fraction lost through full lock without drifting (~18% scrub).
pub const GRIP_SCRUB: f32 = 0.18;
/// Seconds of continuous drift to reach Tier 1 (Blue Mini-Turbo).
pub const DRIFT_TIER1_TIME: f32 = 0.75;
/// Seconds of continuous drift to reach Tier 2 (Orange Super Mini-Turbo).
pub const DRIFT_TIER2_TIME: f32 = 1.55;
/// Standard boost multiplier (Mushroom / Boost Pad).
pub const BOOST_MULT: f32 = 1.35;
/// Standard boost burn duration in seconds.
pub const BOOST_TIME: f32 = 1.6;
/// Tier 1 Blue Mini-Turbo multiplier.
pub const MINI_BOOST_MULT: f32 = 1.28;
/// Tier 1 Blue Mini-Turbo duration in seconds.
pub const MINI_BOOST_TIME: f32 = 0.95;
/// Tier 2 Orange Super Mini-Turbo multiplier.
pub const SUPER_BOOST_MULT: f32 = 1.42;
/// Tier 2 Orange Super Mini-Turbo duration in seconds.
pub const SUPER_BOOST_TIME: f32 = 1.75;
/// Boost-pad burn duration in seconds.
pub const PAD_BOOST_TIME: f32 = 1.25;
/// Invincibility Star speed multiplier.
pub const STAR_MULT: f32 = 1.30;
/// Invincibility Star duration in seconds.
pub const STAR_TIME: f32 = 6.5;
/// World-space radius that counts as an item hit.
pub const HIT_RADIUS: f32 = 2.2;
/// Minimum centre-to-centre kart separation in metres.
pub const KART_BUMP_DIST: f32 = 1.95;

/// Engine speed class: scales top speed and AI competitiveness.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum SpeedClass {
    /// 50cc: approachable pace for learning circuits.
    Cc50,
    /// 100cc: balanced arcade standard.
    #[default]
    Cc100,
    /// 150cc: high-speed competitive class.
    Cc150,
}

impl SpeedClass {
    /// Decode from JNI/DataStore integer (`0 = 50cc`, `1 = 100cc`, `2 = 150cc`).
    pub fn from_id(id: i32) -> Self {
        match id {
            0 => Self::Cc50,
            2 => Self::Cc150,
            _ => Self::Cc100,
        }
    }

    /// Top-speed multiplier relative to [`TOP_SPEED`].
    pub fn speed_mult(self) -> f32 {
        match self {
            Self::Cc50 => 0.82,
            Self::Cc100 => 1.00,
            Self::Cc150 => 1.22,
        }
    }

    /// AI throttle pace multiplier.
    pub fn ai_mult(self) -> f32 {
        match self {
            Self::Cc50 => 0.88,
            Self::Cc100 => 1.00,
            Self::Cc150 => 1.07,
        }
    }
}

/// One frame of control for one kart, normalized by the input fan-in.
#[derive(Debug, Clone, Copy, Default)]
pub struct DriveInput {
    /// 0..1 forward pedal.
    pub throttle: f32,
    /// -1..1, left negative.
    pub steering: f32,
    /// 0..1 brake pedal.
    pub brake: f32,
    /// Right/left shoulder held.
    pub drift: bool,
    /// Item button, edge-triggered by the caller.
    pub item: bool,
}

/// A kart body: where it is in 3D, where it points, how fast it goes, and active effects.
#[derive(Debug, Clone)]
pub struct KartBody {
    /// World X position.
    pub x: f32,
    /// World Y elevation (sampled from the active track).
    pub y: f32,
    /// World Z position.
    pub z: f32,
    /// Heading; forward is `(sin yaw, -cos yaw)`.
    pub yaw: f32,
    /// Forward speed in m/s, never negative.
    pub speed: f32,
    /// Arc distance along the centerline; source of laps and progress.
    pub track_s: f32,
    /// Completed laps (forward line crossings past the halfway checkpoint).
    pub lap: u32,
    /// Halfway checkpoint latch to prevent reverse-oscillation lap exploits.
    pub passed_half: bool,
    /// Seconds of continuous drift this corner.
    pub drift_charge: f32,
    /// Current mini-turbo tier: 0 = none, 1 = Blue, 2 = Orange.
    pub drift_tier: u8,
    /// Seconds of boost burn remaining.
    pub boost_left: f32,
    /// Active boost multiplier (`MINI_BOOST_MULT`, `BOOST_MULT`, or `SUPER_BOOST_MULT`).
    pub boost_mult: f32,
    /// Cooldown preventing rapid re-trigger while crossing a single boost pad.
    pub pad_cooldown: f32,
    /// Seconds of Invincibility Star remaining.
    pub star_left: f32,
    /// Seconds of spin (item hit) remaining; steering is locked while > 0.
    pub spin_left: f32,
    /// True when driving opposite the track direction at speed.
    pub wrong_way: bool,
    /// Visual smoothed steering angle `-1..1` for front-wheel animation.
    pub steer_visual: f32,
}

impl KartBody {
    /// Spawn on Sunset Oval (compatibility helper for unit tests).
    pub fn spawn(track_s: f32, lane: f32) -> Self {
        let track = track::track_by_id(0);
        Self::spawn_on(&track, track_s, lane)
    }

    /// Spawn on `track` at arc distance `track_s` and lateral offset `lane`.
    pub fn spawn_on(track: &Track, track_s: f32, lane: f32) -> Self {
        let s = track.wrap_s(track_s);
        let p = track.point_at(s);
        Self {
            x: p.x + p.nx * lane,
            y: p.y,
            z: p.z + p.nz * lane,
            yaw: track::tangent_yaw(&p),
            speed: 0.0,
            track_s: s,
            lap: 0,
            passed_half: s >= track.length * 0.5,
            drift_charge: 0.0,
            drift_tier: 0,
            boost_left: 0.0,
            boost_mult: BOOST_MULT,
            pad_cooldown: 0.0,
            star_left: 0.0,
            spin_left: 0.0,
            wrong_way: false,
            steer_visual: 0.0,
        }
    }

    /// Advance one tick on Sunset Oval at 100cc (compatibility helper for unit tests).
    pub fn tick(&mut self, input: &DriveInput, dt: f32) {
        let track = track::track_by_id(0);
        self.tick_on(&track, SpeedClass::Cc100, input, dt);
    }

    /// Advance one tick of `dt` seconds on `track` at `speed_class`.
    pub fn tick_on(&mut self, track: &Track, speed_class: SpeedClass, input: &DriveInput, dt: f32) {
        if !dt.is_finite() {
            return;
        }
        let dt = dt.clamp(0.0, 1.0);
        if dt <= 0.0 {
            return;
        }
        let throttle =
            if input.throttle.is_finite() { input.throttle.clamp(0.0, 1.0) } else { 0.0 };
        let brake = if input.brake.is_finite() { input.brake.clamp(0.0, 1.0) } else { 0.0 };
        let steering =
            if input.steering.is_finite() { input.steering.clamp(-1.0, 1.0) } else { 0.0 };
        let base_top = TOP_SPEED * speed_class.speed_mult();

        self.steer_visual += (steering - self.steer_visual) * (12.0 * dt).min(1.0);
        if self.pad_cooldown > 0.0 {
            self.pad_cooldown = (self.pad_cooldown - dt).max(0.0);
        }
        let star_active = self.star_left > 0.0;
        if star_active {
            self.star_left = (self.star_left - dt).max(0.0);
        }

        if self.spin_left > 0.0 {
            self.spin_left = (self.spin_left - dt).max(0.0);
            self.speed = (self.speed - base_top * 1.5 * dt).max(0.0);
            self.yaw += 7.0 * dt;
            self.drift_charge = 0.0;
            self.drift_tier = 0;
        } else {
            let grip_loss =
                steering.abs() * if input.drift { 1.0 - DRIFT_KEEP } else { GRIP_SCRUB };
            let mut top = base_top * (1.0 - grip_loss);
            let boosting = self.boost_left > 0.0;
            let active_mult = if boosting {
                self.boost_left = (self.boost_left - dt).max(0.0);
                self.boost_mult.max(if star_active { STAR_MULT } else { 1.0 })
            } else if star_active {
                STAR_MULT
            } else {
                1.0
            };
            top *= active_mult;

            let p = track.point_at(self.track_s);
            let lat = track::lateral(self.x, self.z, &p);
            if !star_active && !track.on_track(self.x, self.z, &p) {
                top *= track::OFF_TRACK_KEEP;
            }
            // Check track boost pads.
            if self.pad_cooldown <= 0.0 && track.on_boost_pad(self.track_s, lat) {
                self.apply_boost(PAD_BOOST_TIME, BOOST_MULT);
                self.pad_cooldown = 0.65;
            }

            let accel = base_top / ACCEL_TIME * throttle * active_mult;
            let braking = base_top / BRAKE_TIME * brake;
            self.speed += (accel - braking) * dt;
            self.speed -= self.speed * dt / ACCEL_TIME;
            self.speed = self.speed.clamp(0.0, top.max(0.0));

            let authority = (self.speed / base_top.max(1.0)).clamp(0.15, 1.0);
            let rate = TURN_RATE * authority * if input.drift { 1.35 } else { 1.0 };
            self.yaw += steering * rate * dt;

            // Multi-tier drift charging & release-to-boost mini-turbo.
            if input.drift && steering.abs() > 0.35 && self.speed > base_top * 0.4 {
                self.drift_charge += dt;
                self.drift_tier = if self.drift_charge >= DRIFT_TIER2_TIME {
                    2
                } else if self.drift_charge >= DRIFT_TIER1_TIME {
                    1
                } else {
                    0
                };
            } else {
                if self.drift_tier == 2 {
                    self.apply_boost(SUPER_BOOST_TIME, SUPER_BOOST_MULT);
                } else if self.drift_tier == 1 {
                    self.apply_boost(MINI_BOOST_TIME, MINI_BOOST_MULT);
                }
                self.drift_charge = 0.0;
                self.drift_tier = 0;
            }
        }

        let (fx, fz) = (self.yaw.sin(), -self.yaw.cos());
        self.x += fx * self.speed * dt;
        self.z += fz * self.speed * dt;

        // Project onto centerline (two refinement passes handle tight hairpins accurately).
        let old_s = self.track_s;
        let mut s_proj = old_s;
        let mut total_along = 0.0f32;
        for _ in 0..2 {
            let p = track.point_at(s_proj);
            let along = (self.x - p.x) * p.tx + (self.z - p.z) * p.tz;
            total_along += along;
            s_proj = track.advance(s_proj, along);
        }
        let advanced = s_proj;
        let raw = old_s + total_along;
        let half = track.length * 0.5;
        if raw >= track.length {
            if self.passed_half {
                self.lap += 1;
            }
            self.passed_half = false;
        } else if raw < 0.0 {
            self.passed_half = false;
        } else if total_along > 0.0 && old_s < half && advanced >= half {
            self.passed_half = true;
        } else if total_along < 0.0 && old_s >= half && advanced < half {
            self.passed_half = false;
        }
        self.track_s = advanced;

        // Outer guard-wall containment & 3D elevation sample.
        let p_new = track.point_at(self.track_s);
        let lat_new = track::lateral(self.x, self.z, &p_new);
        let max_lat = track.half_width + track::OUTER_WALL_MARGIN;
        if lat_new.abs() > max_lat {
            let clamped = lat_new.clamp(-max_lat, max_lat);
            let excess = lat_new - clamped;
            self.x -= p_new.nx * excess;
            self.z -= p_new.nz * excess;
            self.speed *= (1.0 - 0.8 * dt).max(0.5);
        }
        self.y = p_new.y;
        self.wrong_way = self.speed > 3.0 && track::heading_error(self.yaw, &p_new).abs() > 2.0;
    }

    /// Trigger a boost with custom duration and speed multiplier.
    pub fn apply_boost(&mut self, duration: f32, mult: f32) {
        if duration > self.boost_left {
            self.boost_left = duration;
        }
        if mult > self.boost_mult || self.boost_left <= duration {
            self.boost_mult = mult;
        }
    }

    /// Fire a standard mushroom boost.
    pub fn boost_now(&mut self) {
        self.boost_left = BOOST_TIME;
        self.boost_mult = BOOST_MULT;
    }

    /// Activate an Invincibility Star.
    pub fn activate_star(&mut self) {
        self.star_left = STAR_TIME;
        self.spin_left = 0.0;
    }

    /// Spin from a shell or banana hit (ignored while Star is active).
    pub fn spin(&mut self) {
        if self.star_left > 0.0 {
            return;
        }
        self.spin_left = 1.2;
        self.boost_left = 0.0;
        self.drift_charge = 0.0;
        self.drift_tier = 0;
    }

    /// Current speed displayed in arcade km/h (`TOP_SPEED` 40 m/s ≈ 144 km/h).
    pub fn speed_kmh(&self) -> u32 {
        (self.speed * 3.6).round().max(0.0) as u32
    }

    /// Normalized drift charge `0.0..=1.0` toward Tier 2 Super Mini-Turbo.
    pub fn drift_charge_ratio(&self) -> f32 {
        (self.drift_charge / DRIFT_TIER2_TIME).clamp(0.0, 1.0)
    }
}

/// Separate overlapping karts softly and spin rivals rammed by a Star kart.
pub fn resolve_kart_collisions(karts: &mut [KartBody]) {
    let n = karts.len();
    for i in 0..n {
        for j in (i + 1)..n {
            let dx = karts[j].x - karts[i].x;
            let dz = karts[j].z - karts[i].z;
            let dist = dx.hypot(dz);
            if dist < KART_BUMP_DIST {
                let (nx, nz) = if dist > 1e-4 { (dx / dist, dz / dist) } else { (1.0, 0.0) };
                let push = (KART_BUMP_DIST - dist) * 0.5;
                karts[i].x -= nx * push;
                karts[i].z -= nz * push;
                karts[j].x += nx * push;
                karts[j].z += nz * push;
                let i_star = karts[i].star_left > 0.0;
                let j_star = karts[j].star_left > 0.0;
                if i_star && !j_star {
                    karts[j].spin();
                } else if j_star && !i_star {
                    karts[i].spin();
                }
            }
        }
    }
}

#[cfg(test)]
mod physics_tests;
