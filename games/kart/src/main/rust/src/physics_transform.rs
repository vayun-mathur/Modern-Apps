//! Vehicle transformation physics: Underwater buoyancy + propeller, 90° Anti-Gravity
//! wheel folding + steep banking, Bounce-Pad trick launches, Speed-Bump chain tricks,
//! Elevated Rail-Grinds, plus wheel spin, drift-entry hop, and suspension pitch/roll.

use crate::physics::{DriveInput, KartBody};
use crate::track::Track;

/// Active vehicle transformation state driven by track zones and airborne flight.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum KartTransform {
    /// Standard 4-wheel road kart.
    #[default]
    Standard,
    /// Submerged inside an [`crate::track::UnderwaterZone`]: buoyant gravity + rear propeller.
    Underwater,
    /// Inside a banked / 90° [`crate::track::AntiGravZone`]: wheels folded 90° into cyan hover-discs.
    AntiGrav,
    /// Airborne off a Glider Pad with overhead canopy deployed.
    Glider,
    /// Grinding along an elevated glowing [`crate::track::RailGrind`] beam.
    RailGrind,
}

/// Live transformation, rail-grind, and suspension/wheel animation state on [`KartBody`].
#[derive(Debug, Clone, Copy, Default)]
pub struct KartTransformState {
    /// Active high-level transformation mode.
    pub mode: KartTransform,
    /// True while submerged inside an `UnderwaterZone`.
    pub underwater: bool,
    /// True while locked onto an elevated `RailGrind`.
    pub grinding_rail: bool,
    /// Active rail lateral offset while grinding.
    pub rail_lateral: f32,
    /// Active rail height above road while grinding.
    pub rail_height: f32,
    /// Cooldown preventing instant re-snap after leaping off a rail.
    pub rail_cooldown: f32,
    /// Accumulated wheel spin angle in radians.
    pub wheel_spin: f32,
    /// Smooth Anti-Gravity wheel fold factor (`0.0 = vertical road`, `1.0 = 90° hover-disc`).
    pub wheel_fold: f32,
    /// Smooth Underwater rear propeller unfold factor (`0.0 = stowed`, `1.0 = deployed`).
    pub propeller_fold: f32,
    /// Accumulated Underwater rear propeller spin angle in radians.
    pub propeller_spin: f32,
    /// Drift-entry hop animation timer (`0..=0.14s`).
    pub hop_timer: f32,
    /// Current vertical hop displacement in metres.
    pub hop_height: f32,
    /// Damped spring angular velocity for nose-up boost wheelie pitch (rad/s).
    pub boost_pitch_vel: f32,
    /// Suspension pitch tilt in radians (nose up on accel/boost, nose down on brake).
    pub susp_pitch: f32,
    /// Suspension body roll tilt in radians (leans into corners & drifts).
    pub susp_roll: f32,
    /// Speed-bump chain-trick cooldown in seconds.
    pub bump_trick_cd: f32,
    /// Previous tick's drift button state (for rising-edge hop detection).
    pub prev_drift: bool,
    /// Previous tick's forward speed (for acceleration pitch calculation).
    pub prev_speed: f32,
    /// One-tick event flag: kart crossed into or out of an `UnderwaterZone`.
    pub water_splash_event: bool,
    /// One-tick event flag: kart launched off a `BouncePad` or leaped off a `RailGrind`.
    pub trick_event: bool,
    /// Active drift lean direction (`-1.0` left, `+1.0` right, `0.0` straight).
    pub drift_dir: f32,
    /// Committed MK8D drift lock direction (`-1` left, `+1` right, `0` unlocked); stays locked during counter-steer.
    pub drift_lock_dir: i8,
    /// Remaining item-throw arm swing timer in seconds (`0..=0.42`).
    pub item_throw_timer: f32,
    /// True when the active item throw was fired backward.
    pub item_throw_back: bool,
    /// Smoothly damped articulated driver pose state.
    pub driver_anim: crate::driver_anim::DriverAnimState,
}

impl KartBody {
    /// Active vehicle transformation (`Standard`, `Underwater`, `AntiGrav`, `Glider`, `RailGrind`).
    pub fn transform_mode(&self) -> KartTransform {
        self.xform.mode
    }

    /// True while submerged inside an [`crate::track::UnderwaterZone`].
    pub fn is_underwater(&self) -> bool {
        self.xform.underwater
    }

    /// True while grinding an elevated [`crate::track::RailGrind`].
    pub fn is_grinding_rail(&self) -> bool {
        self.xform.grinding_rail
    }

    /// Effective vertical gravity in m/s² (glider = 7.0, buoyant underwater = 10.5, standard = 26.0).
    pub fn effective_gravity(&self) -> f32 {
        if self.gliding {
            7.0
        } else if self.xform.underwater {
            10.5
        } else {
            26.0
        }
    }

    /// Pre-motion transformation triggers: drift-entry hop, BouncePad launch,
    /// SpeedBumpStrip chain-trick, and RailGrind snap/leap.
    pub(crate) fn tick_transform_triggers(
        &mut self,
        track: &Track,
        input: &DriveInput,
        lat: f32,
        dt: f32,
    ) {
        self.xform.water_splash_event = false;
        self.xform.trick_event = false;
        self.xform.rail_cooldown = (self.xform.rail_cooldown - dt).max(0.0);
        self.xform.bump_trick_cd = (self.xform.bump_trick_cd - dt).max(0.0);
        self.xform.item_throw_timer = (self.xform.item_throw_timer - dt).max(0.0);
        let locked_dir = self.xform.drift_lock_dir as f32;
        if input.drift
            && self.air_height <= 0.12
            && (locked_dir != 0.0 || input.steering.abs() > 0.25)
        {
            let target_dir = if locked_dir != 0.0 { locked_dir } else { input.steering.signum() };
            self.xform.drift_dir += (target_dir - self.xform.drift_dir) * (12.0 * dt).min(1.0);
        } else {
            self.xform.drift_dir *= (1.0 - 10.0 * dt).max(0.0);
            if self.xform.drift_dir.abs() < 0.02 {
                self.xform.drift_dir = 0.0;
            }
        }

        // Snappy MK8D pre-drift vertical hop (0.12s, +0.29m peak) on rising edge of drift shoulder.
        let drift_rising = input.drift && !self.xform.prev_drift;
        self.xform.prev_drift = input.drift;
        if drift_rising && self.air_height <= 0.08 && !self.xform.grinding_rail && self.speed > 6.0
        {
            self.xform.hop_timer = 0.12;
        }
        if self.xform.hop_timer > 0.0 {
            self.xform.hop_timer = (self.xform.hop_timer - dt).max(0.0);
            let u = 1.0 - self.xform.hop_timer / 0.12;
            self.xform.hop_height = (u * std::f32::consts::PI).sin() * 0.29;
        } else {
            self.xform.hop_height = 0.0;
        }
        self.hop_z = self.xform.hop_height;

        // Genuine MK8D inward chassis slip angle (~16°-24° relative to velocity heading `yaw`),
        // staying alive across steer-in and counter-steer while drift is locked!
        let drift_committed =
            input.drift && self.air_height <= 0.12 && self.speed > 6.0 && self.spin_left <= 0.0;
        let slip_target = if drift_committed
            && (locked_dir != 0.0 || self.xform.drift_dir.abs() > 0.08)
        {
            let sign = if locked_dir != 0.0 { locked_dir } else { self.xform.drift_dir.signum() };
            if self.hop_z > 0.02 {
                sign * 0.26 // ~15 deg pre-drift hop kick-out into turn
            } else {
                let steer_mod = (input.steering * sign).clamp(-1.0, 1.0) * 0.070;
                sign * (0.355 + steer_mod) // ~16 deg counter-steer -> ~20 deg neutral -> ~24 deg steer-in
            }
        } else {
            0.0
        };
        let slip_rate = if slip_target.abs() > 0.01 { 12.0 } else { 16.0 };
        self.drift_slip_angle += (slip_target - self.drift_slip_angle) * (slip_rate * dt).min(1.0);
        if self.drift_slip_angle.abs() < 1e-4 && slip_target == 0.0 {
            self.drift_slip_angle = 0.0;
        }

        if track.is_arena {
            return;
        }

        // BouncePad: launches kart vertically with automatic trick spin + boost!
        if self.pad_cooldown <= 0.0 && self.air_height < 1.4 {
            if let Some(pad) = track.on_bounce_pad(self.track_s, lat) {
                self.air_vy = pad.launch_vy;
                self.air_height = self.air_height.max(0.20);
                self.gliding = false;
                self.trick_done = true;
                self.trick_anim = 0.60;
                self.pad_cooldown = 0.70;
                self.apply_boost(1.10, 1.34);
                self.xform.trick_event = true;
            }
        }

        // SpeedBumpStrip: undulating crests allow chained mini-tricks!
        let bump_h = track.speed_bump_elevation(self.track_s);
        if bump_h > 0.22
            && self.air_height <= 0.12
            && self.xform.bump_trick_cd <= 0.0
            && (input.drift || input.trick)
        {
            self.air_vy = 6.2;
            self.air_height = 0.14;
            self.trick_done = true;
            self.trick_anim = 0.45;
            self.xform.bump_trick_cd = 0.55;
            self.apply_boost(0.75, 1.24);
            self.xform.trick_event = true;
        }

        // RailGrind: hop onto elevated rail, lock high-speed grind, or leap off with trick boost!
        if self.xform.grinding_rail {
            let still_on = track.rail_grind_at(self.track_s, self.xform.rail_lateral);
            let want_leap = (input.trick || drift_rising) && self.xform.rail_cooldown <= 0.0;
            if still_on.is_none() || want_leap {
                self.xform.grinding_rail = false;
                self.xform.rail_cooldown = 0.45;
                self.air_height = self.xform.rail_height;
                self.air_vy = 10.5;
                self.trick_done = true;
                self.trick_anim = 0.55;
                self.apply_boost(1.05, 1.32);
                self.xform.trick_event = true;
            } else if let Some(rail) = still_on {
                self.xform.rail_lateral = rail.lateral;
                self.xform.rail_height = rail.height;
                self.air_height = rail.height;
                self.air_vy = 0.0;
                // Rail-grind maintains thrilling high speed!
                self.speed = self.speed.max(36.0);
                let p = track.point_at(self.track_s);
                let target_x = p.x + p.nx * rail.lateral;
                let target_z = p.z + p.nz * rail.lateral;
                let pull = (14.0 * dt).min(1.0);
                self.x += (target_x - self.x) * pull;
                self.z += (target_z - self.z) * pull;
            }
        } else if self.xform.rail_cooldown <= 0.0 {
            let hopping = self.air_height > 0.12 || self.xform.hop_height > 0.05 || input.trick;
            if hopping {
                if let Some(rail) = track.rail_grind_at(self.track_s, lat) {
                    self.xform.grinding_rail = true;
                    self.xform.rail_lateral = rail.lateral;
                    self.xform.rail_height = rail.height;
                    self.xform.rail_cooldown = 0.25;
                    self.air_height = rail.height;
                    self.air_vy = 0.0;
                    self.gliding = false;
                    self.apply_boost(0.85, 1.26);
                }
            }
        }
    }

    /// Post-projection update: Underwater/Anti-Grav zone detection, smooth wheel-fold,
    /// propeller unfold+spin, wheel spin, suspension pitch/roll, and bump elevation.
    pub(crate) fn tick_transform_post(&mut self, track: &Track, dt: f32) {
        let now_underwater = !track.is_arena && track.in_underwater_zone(self.track_s);
        if now_underwater != self.xform.underwater {
            self.xform.water_splash_event = true;
            self.xform.underwater = now_underwater;
        }

        if self.xform.grinding_rail {
            self.speed = self.speed.max(36.0);
        }

        // Smooth wheel fold (0 -> 1 in Anti-Gravity) and rear propeller unfold (0 -> 1 underwater).
        let fold_target = if self.in_mag_zone { 1.0 } else { 0.0 };
        self.xform.wheel_fold += (fold_target - self.xform.wheel_fold) * (8.0 * dt).min(1.0);
        let prop_target = if self.xform.underwater { 1.0 } else { 0.0 };
        self.xform.propeller_fold +=
            (prop_target - self.xform.propeller_fold) * (7.0 * dt).min(1.0);

        if self.xform.propeller_fold > 0.01 {
            self.xform.propeller_spin = (self.xform.propeller_spin
                + (14.0 + self.speed * 0.45) * dt)
                % std::f32::consts::TAU;
        }

        // Damped spring nose-up wheelie pitch (+4.5 deg ≈ 0.0785 rad) on boost launches.
        let boost_target = if self.boost_left > 0.0 {
            0.0785 * (self.boost_left / 0.55).clamp(0.35, 1.0)
        } else {
            0.0
        };
        let pitch_acc =
            115.0 * (boost_target - self.boost_pitch) - 11.5 * self.xform.boost_pitch_vel;
        self.xform.boost_pitch_vel += pitch_acc * dt;
        self.boost_pitch = (self.boost_pitch + self.xform.boost_pitch_vel * dt).clamp(-0.04, 0.12);
        if self.boost_left <= 0.0
            && self.boost_pitch.abs() < 1e-4
            && self.xform.boost_pitch_vel.abs() < 1e-3
        {
            self.boost_pitch = 0.0;
            self.xform.boost_pitch_vel = 0.0;
        }

        // Wheel rotation & suspension pitch/roll juice.
        self.xform.wheel_spin =
            (self.xform.wheel_spin + self.speed * dt / 0.36) % std::f32::consts::TAU;
        let dv = if dt > 1e-4 { (self.speed - self.xform.prev_speed) / dt } else { 0.0 };
        self.xform.prev_speed = self.speed;
        let target_pitch = (dv * 0.0045 + self.boost_pitch).clamp(-0.14, 0.16);
        let target_roll =
            (-self.steer_visual * (self.speed / 45.0).clamp(0.0, 1.0) * 0.08).clamp(-0.10, 0.10);
        let damp = (10.0 * dt).min(1.0);
        self.xform.susp_pitch += (target_pitch - self.xform.susp_pitch) * damp;
        self.xform.susp_roll += (target_roll - self.xform.susp_roll) * damp;

        // Add subtle SpeedBumpStrip road undulation & drift hop height to world Y.
        let bump_y = if !track.is_arena && self.air_height <= 0.05 && !self.xform.grinding_rail {
            track.speed_bump_elevation(self.track_s)
        } else {
            0.0
        };
        self.y += self.xform.hop_height + bump_y;

        // Resolve canonical KartTransform state.
        self.xform.mode = if self.xform.grinding_rail {
            KartTransform::RailGrind
        } else if self.gliding {
            KartTransform::Glider
        } else if self.in_mag_zone {
            KartTransform::AntiGrav
        } else if self.xform.underwater {
            KartTransform::Underwater
        } else {
            KartTransform::Standard
        };
    }
}
