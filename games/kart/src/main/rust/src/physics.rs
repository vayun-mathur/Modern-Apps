//! Arcade kart physics: 5 speed classes, 3-tier drift, coins, ramps, gliders,
//! mag-track spin boosts, slipstream drafting, brake-drifting, and driving assists.
//!
//! Coordinates: +X right, +Z toward viewer, Y up. Yaw `y` faces `(sin y, -cos y)`.

use crate::build_parts::KartStats;
use crate::track::{self, Track};

/// Top speed in m/s at full throttle on asphalt in 100cc.
pub const TOP_SPEED: f32 = 40.0;
/// Seconds 0 -> top speed at full throttle (linear drag time constant).
pub const ACCEL_TIME: f32 = 2.2;
/// Seconds top speed -> standstill at full brake.
pub const BRAKE_TIME: f32 = 1.1;
/// Yaw rate in rad/s at full steering lock and full speed.
pub const TURN_RATE: f32 = 2.4;
/// Fraction of speed kept through full lock while drifting.
pub const DRIFT_KEEP: f32 = 0.88;
/// Fraction lost through full lock without drifting.
pub const GRIP_SCRUB: f32 = 0.18;
/// Seconds of continuous drift to reach Tier 1 (Blue Mini-Turbo).
pub const DRIFT_TIER1_TIME: f32 = 0.70;
/// Seconds of continuous drift to reach Tier 2 (Orange Super Mini-Turbo).
pub const DRIFT_TIER2_TIME: f32 = 1.50;
/// Seconds of continuous drift to reach Tier 3 (Purple Ultra Mini-Turbo).
pub const DRIFT_TIER3_TIME: f32 = 2.45;
/// Standard boost multiplier (Turbo Mushroom / Boost Pad).
pub const BOOST_MULT: f32 = 1.35;
/// Standard boost burn duration in seconds.
pub const BOOST_TIME: f32 = 1.6;
/// Tier 1 Blue Mini-Turbo multiplier & duration.
pub const MINI_BOOST_MULT: f32 = 1.28;
/// Tier 1 Blue Mini-Turbo duration in seconds.
pub const MINI_BOOST_TIME: f32 = 0.95;
/// Tier 2 Orange Super Mini-Turbo multiplier & duration.
pub const SUPER_BOOST_MULT: f32 = 1.40;
/// Tier 2 Orange Super Mini-Turbo duration in seconds.
pub const SUPER_BOOST_TIME: f32 = 1.75;
/// Tier 3 Purple Ultra Mini-Turbo multiplier & duration.
pub const ULTRA_BOOST_MULT: f32 = 1.52;
/// Tier 3 Purple Ultra Mini-Turbo duration in seconds.
pub const ULTRA_BOOST_TIME: f32 = 2.50;
/// Boost-pad burn duration in seconds.
pub const PAD_BOOST_TIME: f32 = 1.25;
/// Invincibility Star speed multiplier & duration.
pub const STAR_MULT: f32 = 1.30;
/// Invincibility Star duration in seconds.
pub const STAR_TIME: f32 = 6.5;
/// Turbo Missile (Bullet) speed multiplier & duration.
pub const BULLET_MULT: f32 = 1.65;
/// Turbo Missile duration in seconds.
pub const BULLET_TIME: f32 = 4.5;
/// Storm Zap (Lightning) shrink duration in seconds.
pub const SHRUNK_TIME: f32 = 5.0;
/// Phantom Cloak duration in seconds.
pub const PHANTOM_TIME: f32 = 5.0;
/// Golden Turbo active window in seconds.
pub const GOLDEN_BOOST_WINDOW: f32 = 6.0;
/// Slipstream seconds required behind a rival for surge boost.
pub const DRAFT_CHARGE_TIME: f32 = 1.5;
/// Max coins counted toward race top speed (+1% per coin = +10%).
pub const MAX_RACE_COINS: u8 = 10;
/// World-space radius that counts as an item hit.
pub const HIT_RADIUS: f32 = 2.2;
/// Minimum centre-to-centre kart separation in metres.
pub const KART_BUMP_DIST: f32 = 1.95;

pub use crate::physics_pack::{
    resolve_kart_collisions, tick_slipstream, DriveAssists, DriveInput, RocketStart, SpeedClass,
};
pub use crate::physics_transform::{KartTransform, KartTransformState};

/// A kart body: 3D position, velocity, drift/boost/glider/mag/item states, and coins.
#[derive(Debug, Clone)]
pub struct KartBody {
    /// World X position.
    pub x: f32,
    /// World Y elevation (track surface + airborne height).
    pub y: f32,
    /// World Z position.
    pub z: f32,
    /// Heading; forward is `(sin yaw, -cos yaw)`.
    pub yaw: f32,
    /// Forward speed in m/s, never negative.
    pub speed: f32,
    /// Arc distance along the centerline; source of laps and progress.
    pub track_s: f32,
    /// Completed laps.
    pub lap: u32,
    /// Halfway checkpoint latch.
    pub passed_half: bool,
    /// Seconds of continuous drift this corner.
    pub drift_charge: f32,
    /// Current mini-turbo tier: `0 = none`, `1 = Blue`, `2 = Orange`, `3 = Purple Ultra`.
    pub drift_tier: u8,
    /// Seconds of boost burn remaining.
    pub boost_left: f32,
    /// Active boost multiplier.
    pub boost_mult: f32,
    /// Cooldown preventing rapid re-trigger on a boost pad or ramp.
    pub pad_cooldown: f32,
    /// Seconds of Invincibility Star remaining.
    pub star_left: f32,
    /// Seconds of spin-out remaining.
    pub spin_left: f32,
    /// Seconds of Storm Zap shrink remaining.
    pub shrunk_left: f32,
    /// Seconds of Turbo Missile (Bullet) autopilot remaining.
    pub bullet_left: f32,
    /// Seconds of Phantom Cloak intangibility remaining.
    pub phantom_left: f32,
    /// Seconds of Golden Turbo unlimited boost window remaining.
    pub golden_boost_left: f32,
    /// Seconds of Rocket Start stall remaining.
    pub stall_left: f32,
    /// Expanding Sonic Horn visual ring timer (`0..=0.55`).
    pub horn_pulse: f32,
    /// Height above track surface in metres (`> 0` when jumping/gliding).
    pub air_height: f32,
    /// Vertical launch velocity in m/s.
    pub air_vy: f32,
    /// True while glider wings are deployed mid-air.
    pub gliding: bool,
    /// Whether a mid-air jump trick was performed on the current jump.
    pub trick_done: bool,
    /// Visual trick barrel-roll animation timer (`0..=0.6`).
    pub trick_anim: f32,
    /// True while inside a banked Mag-Track section.
    pub in_mag_zone: bool,
    /// Current Mag-Track visual bank tilt in radians.
    pub mag_bank: f32,
    /// Cooldown between Mag-Track Spin Boosts.
    pub spin_boost_cd: f32,
    /// Slipstream draft charge (`0..=DRAFT_CHARGE_TIME`).
    pub draft_charge: f32,
    /// Held coins (`0..=10` in races; uncapped in Coin Runners).
    pub coins: u8,
    /// True when driving opposite the track direction at speed.
    pub wrong_way: bool,
    /// Visual smoothed steering angle `-1..1`.
    pub steer_visual: f32,
    /// Pre-drift vertical hop height above road surface in metres (`0..~0.30 m`).
    pub hop_z: f32,
    /// Inward visual chassis slip angle in radians relative to velocity heading `yaw` during drifts.
    pub drift_slip_angle: f32,
    /// Damped nose-up wheelie pitch in radians on Mini-Turbo / Mushroom / Boost Pad launches.
    pub boost_pitch: f32,
    /// Physics stats derived from driver + chassis + tires + glider.
    pub stats: KartStats,
    /// Vehicle transformation (Underwater, 90° Anti-Grav, Rail-Grind) & suspension animation state.
    pub xform: KartTransformState,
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
        let surf = track::sample_road_surface(track, s, lane, 0);
        Self {
            x: p.x + p.nx * lane,
            y: surf.surface_y,
            z: p.z + p.nz * lane,
            yaw: track::tangent_yaw(&p),
            speed: 0.0,
            track_s: s,
            lap: 0,
            passed_half: !track.is_point_to_point() && s >= track.length * 0.5,
            drift_charge: 0.0,
            drift_tier: 0,
            boost_left: 0.0,
            boost_mult: BOOST_MULT,
            pad_cooldown: 0.0,
            star_left: 0.0,
            spin_left: 0.0,
            shrunk_left: 0.0,
            bullet_left: 0.0,
            phantom_left: 0.0,
            golden_boost_left: 0.0,
            stall_left: 0.0,
            horn_pulse: 0.0,
            air_height: 0.0,
            air_vy: 0.0,
            gliding: false,
            trick_done: false,
            trick_anim: 0.0,
            in_mag_zone: false,
            mag_bank: 0.0,
            spin_boost_cd: 0.0,
            draft_charge: 0.0,
            coins: 0,
            wrong_way: false,
            steer_visual: 0.0,
            hop_z: 0.0,
            drift_slip_angle: 0.0,
            boost_pitch: 0.0,
            stats: KartStats::default(),
            xform: KartTransformState::default(),
        }
    }

    /// Advance one tick on Sunset Oval at 100cc (compatibility helper).
    pub fn tick(&mut self, input: &DriveInput, dt: f32) {
        let track = track::track_by_id(0);
        self.tick_with_assists(&track, SpeedClass::Cc100, input, DriveAssists::default(), dt);
    }

    /// Advance one tick on `track` at `speed_class` with default assists.
    pub fn tick_on(&mut self, track: &Track, speed_class: SpeedClass, input: &DriveInput, dt: f32) {
        self.tick_with_assists(track, speed_class, input, DriveAssists::default(), dt);
    }

    /// Full physics tick including assists, 3-tier drift, brake-drifting, ramps,
    /// gliders, coins, mag-track, and item status effects.
    pub fn tick_with_assists(
        &mut self,
        track: &Track,
        speed_class: SpeedClass,
        input: &DriveInput,
        assists: DriveAssists,
        dt: f32,
    ) {
        if !dt.is_finite() {
            return;
        }
        let dt = dt.clamp(0.0, 1.0);
        if dt <= 0.0 {
            return;
        }
        let raw_throttle =
            if input.throttle.is_finite() { input.throttle.clamp(0.0, 1.0) } else { 0.0 };
        let brake = if input.brake.is_finite() { input.brake.clamp(0.0, 1.0) } else { 0.0 };
        let throttle = if assists.auto_accel && raw_throttle <= 0.01 && brake <= 0.01 {
            1.0
        } else {
            raw_throttle
        };
        let mut steering =
            if input.steering.is_finite() { input.steering.clamp(-1.0, 1.0) } else { 0.0 };

        // Tick status timers.
        self.pad_cooldown = (self.pad_cooldown - dt).max(0.0);
        self.spin_boost_cd = (self.spin_boost_cd - dt).max(0.0);
        self.horn_pulse = (self.horn_pulse - dt).max(0.0);
        self.trick_anim = (self.trick_anim - dt).max(0.0);
        let star_active = self.star_left > 0.0;
        self.star_left = (self.star_left - dt).max(0.0);
        let shrunk_active = self.shrunk_left > 0.0;
        self.shrunk_left = (self.shrunk_left - dt).max(0.0);
        let bullet_active = self.bullet_left > 0.0;
        self.bullet_left = (self.bullet_left - dt).max(0.0);
        let phantom_active = self.phantom_left > 0.0;
        self.phantom_left = (self.phantom_left - dt).max(0.0);
        self.golden_boost_left = (self.golden_boost_left - dt).max(0.0);

        let coin_bonus = 1.0 + 0.01 * (self.coins.min(MAX_RACE_COINS) as f32);
        let base_top =
            TOP_SPEED * speed_class.speed_mult() * self.stats.top_speed_mult() * coin_bonus;

        if self.stall_left > 0.0 {
            self.stall_left = (self.stall_left - dt).max(0.0);
            self.speed = (self.speed - base_top * dt).max(0.0);
            return;
        }

        // Smart steering gently guides players back onto the active road deck near edges.
        if assists.smart_steer && !track.is_arena && !bullet_active && self.spin_left <= 0.0 {
            let p = track.point_at(self.track_s);
            let lat = track::lateral(self.x, self.z, &p);
            let surf = track::sample_road_surface(track, self.track_s, lat, self.lap);
            if (lat - surf.active_center_lat).abs() > surf.active_half_width * 0.72 {
                let ahead_s = track.advance(self.track_s, 14.0);
                let ahead = track.point_at(ahead_s);
                let target_lat = surf
                    .branch_index
                    .and_then(|bi| track.splits.get(bi))
                    .and_then(|b| b.lateral_at(ahead_s))
                    .unwrap_or(0.0);
                let tx = ahead.x + ahead.nx * target_lat;
                let tz = ahead.z + ahead.nz * target_lat;
                let desired = (tx - self.x).atan2(-(tz - self.z));
                let err = track::wrap_angle(desired - self.yaw);
                steering = (steering * 0.4 + (err * 1.6).clamp(-1.0, 1.0) * 0.6).clamp(-1.0, 1.0);
            }
        }
        self.steer_visual += (steering - self.steer_visual) * (12.0 * dt).min(1.0);

        if bullet_active {
            // Autopilot high-speed Rocket Pod surge along centerline.
            let ahead = track.point_at(track.advance(self.track_s, 14.0));
            let desired = (ahead.x - self.x).atan2(-(ahead.z - self.z));
            let err = track::wrap_angle(desired - self.yaw);
            self.yaw += err.clamp(-6.0 * dt, 6.0 * dt);
            self.speed = (self.speed + base_top * 2.5 * dt).min(base_top * BULLET_MULT);
            self.drift_charge = 0.0;
            self.drift_tier = 0;
            self.xform.drift_lock_dir = 0;
        } else if self.spin_left > 0.0 {
            self.spin_left = (self.spin_left - dt).max(0.0);
            self.speed = (self.speed - base_top * 1.5 * dt).max(0.0);
            self.yaw += 7.0 * dt;
            self.drift_charge = 0.0;
            self.drift_tier = 0;
            self.xform.drift_lock_dir = 0;
        } else {
            let grip_loss =
                steering.abs() * if input.drift { 1.0 - DRIFT_KEEP } else { GRIP_SCRUB };
            let mut top = base_top * (1.0 - grip_loss);
            if shrunk_active && !star_active {
                top *= 0.72;
            }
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
            let surface = if track.is_arena {
                None
            } else {
                Some(track::sample_road_surface(track, self.track_s, lat, self.lap))
            };
            let on_asphalt =
                surface.map_or_else(|| track.on_track(self.x, self.z, &p), |s| s.on_asphalt);
            if !star_active && !phantom_active && self.air_height <= 0.1 && !on_asphalt {
                let off_keep = (track::OFF_TRACK_KEEP + self.stats.offroad_bonus()).min(0.82);
                top *= off_keep;
            }
            let hit_boost = track.on_boost_pad_for_lap(self.track_s, lat, self.lap)
                || surface.is_some_and(|s| s.on_branch_boost);
            if self.pad_cooldown <= 0.0 && hit_boost {
                self.apply_boost(PAD_BOOST_TIME, BOOST_MULT);
                self.pad_cooldown = 0.65;
            }
            if self.pad_cooldown <= 0.0 && self.air_height <= 0.1 {
                if let Some(ramp) = track.on_ramp(self.track_s, lat) {
                    self.air_vy = if ramp.is_glider { 13.5 } else { 10.5 };
                    self.air_height = 0.15;
                    self.gliding = ramp.is_glider;
                    self.trick_done = false;
                    self.pad_cooldown = 0.85;
                }
            }
            self.tick_transform_triggers(track, input, lat, dt);
            if self.xform.underwater {
                top *= 0.96;
            }

            let accel_time = ACCEL_TIME / self.stats.accel_mult();
            let accel = base_top / accel_time * throttle * active_mult;
            // Brake-drifting (especially vital in 200cc): light controlled decel + tighter turn.
            let brake_drifting = input.drift && brake > 0.05 && steering.abs() > 0.2;
            let braking = if brake_drifting {
                base_top / BRAKE_TIME * brake * 0.42
            } else {
                base_top / BRAKE_TIME * brake
            };
            self.speed += (accel - braking) * dt;
            self.speed -= self.speed * dt / accel_time;
            self.speed = self.speed.clamp(0.0, top.max(0.0));

            // Real MK8D drift lock: once committed to a turn side, holding Drift keeps the drift
            // alive across steer-in (tight apex carve), neutral, and counter-steer (wide straighten)!
            let drift_speed_ok = self.speed > base_top * 0.35;
            if self.air_height <= 0.1 {
                if input.drift && drift_speed_ok {
                    if self.xform.drift_lock_dir == 0 && steering.abs() > 0.35 {
                        self.xform.drift_lock_dir = if steering > 0.0 { 1 } else { -1 };
                    }
                } else {
                    self.xform.drift_lock_dir = 0;
                }
            }

            let authority = (self.speed / base_top.max(1.0)).clamp(0.15, 1.0);
            let glide_turn = if self.gliding { 0.85 } else { 1.0 };
            let base_rate = TURN_RATE * self.stats.handling_mult() * authority * glide_turn;
            if self.xform.drift_lock_dir != 0 && self.air_height <= 0.1 {
                let d_sign = self.xform.drift_lock_dir as f32;
                let align = (steering * d_sign).clamp(-1.0, 1.0);
                // Dramatic MK8D steer-in vs counter-steer authority contrast:
                // steer IN (+1) -> 1.35x (1.65x brake-drift); neutral (0) -> 0.78x;
                // counter-steer OUT (-1) -> 0.16x (straightens travel path while holding drift!).
                let max_in = if brake_drifting { 1.65 } else { 1.35 };
                let turn_factor = if align >= 0.0 {
                    0.78 + (max_in - 0.78) * align
                } else {
                    0.78 + (0.78 - 0.16) * align
                };
                self.yaw += d_sign * turn_factor * base_rate * dt;
            } else {
                let drift_turn = if brake_drifting {
                    1.65
                } else if input.drift {
                    1.35
                } else {
                    1.0
                };
                self.yaw += steering * base_rate * drift_turn * dt;
            }

            // Mid-air jump trick detection!
            if self.air_height > 0.15 && !self.trick_done && (input.drift || input.trick) {
                self.trick_done = true;
                self.trick_anim = 0.60;
            }

            // 3-Tier drift charging (Cyan -> Orange -> Purple Ultra Mini-Turbo), alive during counter-steer!
            let active_drift = self.air_height <= 0.1
                && input.drift
                && drift_speed_ok
                && self.xform.drift_lock_dir != 0;
            if active_drift {
                let align = (steering * self.xform.drift_lock_dir as f32).clamp(-1.0, 1.0);
                let charge_rate = (0.65 + 0.45 * ((align + 1.0) * 0.5)).min(1.05);
                self.drift_charge += dt * charge_rate;
                self.drift_tier = if self.drift_charge >= DRIFT_TIER3_TIME {
                    3
                } else if self.drift_charge >= DRIFT_TIER2_TIME {
                    2
                } else if self.drift_charge >= DRIFT_TIER1_TIME {
                    1
                } else {
                    0
                };
            } else if self.air_height <= 0.1 {
                match self.drift_tier {
                    3 => self.apply_boost(ULTRA_BOOST_TIME, ULTRA_BOOST_MULT),
                    2 => self.apply_boost(SUPER_BOOST_TIME, SUPER_BOOST_MULT),
                    1 => self.apply_boost(MINI_BOOST_TIME, MINI_BOOST_MULT),
                    _ => {}
                }
                self.drift_charge = 0.0;
                self.drift_tier = 0;
                self.xform.drift_lock_dir = 0;
            }
        }

        // Integrate horizontal motion.
        let (fx, fz) = (self.yaw.sin(), -self.yaw.cos());
        self.x += fx * self.speed * dt;
        self.z += fz * self.speed * dt;

        // Integrate jump / glider / underwater vertical physics (suspended while locked to a rail).
        if !self.xform.grinding_rail && (self.air_height > 0.0 || self.air_vy > 0.0) {
            let gravity = self.effective_gravity();
            self.air_vy -= gravity * dt;
            self.air_height += self.air_vy * dt;
            if self.air_height <= 0.0 {
                self.air_height = 0.0;
                self.air_vy = 0.0;
                self.gliding = false;
                if self.trick_done {
                    self.apply_boost(1.05, 1.32);
                    self.trick_done = false;
                }
            }
        }

        // Arena containment vs circuit/point-to-point spline projection & split-branch clamping.
        self.project_and_contain(track, dt);
        self.tick_transform_post(track, dt);
    }
}

#[cfg(test)]
mod physics_tests;
