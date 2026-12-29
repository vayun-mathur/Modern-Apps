//! Multi-kart pack mechanics, speed classes, inputs, and status helpers.

use crate::physics::{
    KartBody, BOOST_MULT, BOOST_TIME, BULLET_TIME, DRAFT_CHARGE_TIME, KART_BUMP_DIST, PHANTOM_TIME,
    SHRUNK_TIME, STAR_TIME,
};
use crate::track;

/// Engine speed class: scales top speed, AI pace, mirroring, and 200cc brake-drift.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum SpeedClass {
    /// 50cc: approachable pace for learning circuits.
    Cc50,
    /// 100cc: balanced arcade standard.
    #[default]
    Cc100,
    /// 150cc: high-speed competitive class.
    Cc150,
    /// Mirror 150cc: horizontally mirrored circuits at 150cc pace.
    Mirror150,
    /// 200cc: ultra-high speed requiring brake-drifting through hairpins.
    Cc200,
}

impl SpeedClass {
    /// Decode from JNI/DataStore integer (`0..=4`).
    pub fn from_id(id: i32) -> Self {
        match id {
            0 => Self::Cc50,
            2 => Self::Cc150,
            3 => Self::Mirror150,
            4 => Self::Cc200,
            _ => Self::Cc100,
        }
    }

    /// Top-speed multiplier relative to [`crate::physics::TOP_SPEED`].
    pub fn speed_mult(self) -> f32 {
        match self {
            Self::Cc50 => 0.82,
            Self::Cc100 => 1.00,
            Self::Cc150 | Self::Mirror150 => 1.22,
            Self::Cc200 => 1.48,
        }
    }

    /// AI throttle pace multiplier.
    pub fn ai_mult(self) -> f32 {
        match self {
            Self::Cc50 => 0.86,
            Self::Cc100 => 0.98,
            Self::Cc150 | Self::Mirror150 => 1.06,
            Self::Cc200 => 1.12,
        }
    }

    /// True when the circuit is horizontally mirrored.
    pub fn is_mirrored(self) -> bool {
        matches!(self, Self::Mirror150)
    }
}

/// Rocket Start outcome evaluated at countdown end.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RocketStart {
    /// Standard launch.
    Normal,
    /// Held gas during countdown `2`: instant launch boost.
    Perfect,
    /// Held gas too early during countdown `3`: brief stall + smoke puff.
    Stall,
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
    /// Drift shoulder held (also triggers mid-air jump tricks).
    pub drift: bool,
    /// Item button (edge-triggered forward/default fire).
    pub item: bool,
    /// Backward item throw trigger.
    pub item_back: bool,
    /// Holding item button to trail a shell/banana rear shield.
    pub item_hold: bool,
    /// Rear-view / Look Back camera toggle.
    pub look_back: bool,
    /// Explicit trick tap button.
    pub trick: bool,
}

/// Driving assist flags applied per seat.
#[derive(Debug, Clone, Copy, Default)]
pub struct DriveAssists {
    /// Automatically apply full throttle when not braking.
    pub auto_accel: bool,
    /// Gentle boundary assist keeping casual players on the asphalt.
    pub smart_steer: bool,
}

impl KartBody {
    /// Apply Rocket Start launch result at countdown end.
    pub fn apply_rocket_start(&mut self, result: RocketStart) {
        match result {
            RocketStart::Perfect => self.apply_boost(1.4, 1.38),
            RocketStart::Stall => {
                self.stall_left = 0.75;
                self.speed = 0.0;
            }
            RocketStart::Normal => {}
        }
    }

    /// Trigger a boost with custom duration and speed multiplier.
    pub fn apply_boost(&mut self, duration: f32, mult: f32) {
        let fresh = self.boost_left <= 0.15 || mult > self.boost_mult + 0.02;
        if duration > self.boost_left {
            self.boost_left = duration;
        }
        if mult > self.boost_mult || self.boost_left <= duration {
            self.boost_mult = mult;
        }
        if fresh {
            self.xform.boost_pitch_vel = self.xform.boost_pitch_vel.max(1.35);
        }
    }

    /// Fire a standard Turbo Mushroom boost.
    pub fn boost_now(&mut self) {
        self.boost_left = BOOST_TIME;
        self.boost_mult = BOOST_MULT;
        self.xform.boost_pitch_vel = self.xform.boost_pitch_vel.max(1.45);
    }

    /// Activate an Invincibility Star.
    pub fn activate_star(&mut self) {
        self.star_left = STAR_TIME;
        self.spin_left = 0.0;
        self.shrunk_left = 0.0;
    }

    /// Activate Turbo Missile (Bullet) autopilot surge.
    pub fn activate_bullet(&mut self) {
        self.bullet_left = BULLET_TIME;
        self.spin_left = 0.0;
        self.shrunk_left = 0.0;
    }

    /// Activate Phantom Cloak intangibility.
    pub fn activate_phantom(&mut self) {
        self.phantom_left = PHANTOM_TIME;
    }

    /// True if immune to normal hazards/shells.
    pub fn is_invincible(&self) -> bool {
        self.star_left > 0.0 || self.bullet_left > 0.0 || self.phantom_left > 0.0
    }

    /// Spin from a hit and drop up to `drop_coins` coins (ignored while invincible).
    pub fn spin_with_drop(&mut self, drop_coins: u8) -> bool {
        if self.is_invincible() {
            return false;
        }
        self.spin_left = 1.2;
        self.boost_left = 0.0;
        self.drift_charge = 0.0;
        self.drift_tier = 0;
        self.coins = self.coins.saturating_sub(drop_coins);
        true
    }

    /// Spin from a shell/banana hit, dropping up to 3 coins.
    pub fn spin(&mut self) {
        let _ = self.spin_with_drop(3);
    }

    /// Apply Storm Zap (Lightning): brief spin, shrink, and drop up to 3 coins.
    pub fn zap_shrink(&mut self) -> bool {
        if self.is_invincible() {
            return false;
        }
        self.shrunk_left = SHRUNK_TIME;
        self.spin_left = 0.65;
        self.boost_left = 0.0;
        self.coins = self.coins.saturating_sub(3);
        true
    }

    /// Add coins (clamped to `cap`).
    pub fn add_coins(&mut self, amount: u8, cap: u8) {
        self.coins = self.coins.saturating_add(amount).min(cap);
    }

    /// Current speed displayed in arcade km/h (`TOP_SPEED` 40 m/s ≈ 144 km/h).
    pub fn speed_kmh(&self) -> u32 {
        (self.speed * 3.6).round().max(0.0) as u32
    }

    /// Normalized drift charge `0.0..=1.0` toward Tier 3 Purple Ultra Mini-Turbo.
    pub fn drift_charge_ratio(&self) -> f32 {
        (self.drift_charge / crate::physics::DRIFT_TIER3_TIME).clamp(0.0, 1.0)
    }

    /// Project kart onto the course centerline, advance laps (looping or 3-part sequential),
    /// clamp against split-branch-aware guardrails, and sample 3D road elevation.
    pub(crate) fn project_and_contain(&mut self, track: &track::Track, dt: f32) {
        if track.is_arena {
            let r = self.x.hypot(self.z);
            let max_r = track.arena_radius - 2.0;
            if r > max_r && r > 1e-4 {
                self.x = self.x / r * max_r;
                self.z = self.z / r * max_r;
                self.speed *= 0.85;
            }
            self.y = self.air_height;
            self.in_mag_zone = false;
            self.mag_bank = 0.0;
            self.wrong_way = false;
            return;
        }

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
        if track.is_point_to_point() {
            let sec1 = track.length / 3.0;
            let sec2 = track.length * 2.0 / 3.0;
            if advanced >= sec1 && self.lap < 1 {
                self.lap = 1;
            }
            if advanced >= sec2 && self.lap < 2 {
                self.lap = 2;
            }
            if raw >= track.length - 1.5 && self.lap >= 2 {
                self.lap = 3;
            }
            self.passed_half = advanced >= track.length * 0.5;
            if raw < 0.0 {
                let p0 = track.point_at(0.0);
                let back = (self.x - p0.x) * p0.tx + (self.z - p0.z) * p0.tz;
                if back < 0.0 {
                    self.x -= p0.tx * back;
                    self.z -= p0.tz * back;
                    self.speed *= 0.5;
                }
            }
        } else {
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
        }
        self.track_s = advanced;

        let p_new = track.point_at(self.track_s);
        let lat_new = track::lateral(self.x, self.z, &p_new);
        let surf_new = track::sample_road_surface(track, self.track_s, lat_new, self.lap);
        if lat_new < surf_new.min_lat || lat_new > surf_new.max_lat {
            let clamped = lat_new.clamp(surf_new.min_lat, surf_new.max_lat);
            let excess = lat_new - clamped;
            self.x -= p_new.nx * excess;
            self.z -= p_new.nz * excess;
            self.speed *= (1.0 - 0.8 * dt).max(0.5);
        }
        if let Some(bank) =
            track.in_anti_grav_zone(self.track_s).or_else(|| track.in_mag_zone(self.track_s))
        {
            self.in_mag_zone = true;
            self.mag_bank += (bank - self.mag_bank) * (8.0 * dt).min(1.0);
        } else {
            self.in_mag_zone = false;
            self.mag_bank *= (1.0 - 8.0 * dt).max(0.0);
        }
        self.y = surf_new.surface_y + self.air_height;
        self.wrong_way = self.speed > 3.0 && track::heading_error(self.yaw, &p_new).abs() > 2.0;
    }
}

/// Separate overlapping karts, handle Star/Bullet ramming, and fire Mag-Track Spin Boosts.
/// Returns indices of karts that received a Mag-Track Spin Boost.
pub fn resolve_kart_collisions(karts: &mut [KartBody]) -> Vec<usize> {
    let mut spin_boosted = Vec::new();
    let n = karts.len();
    for i in 0..n {
        for j in (i + 1)..n {
            if karts[i].phantom_left > 0.0 || karts[j].phantom_left > 0.0 {
                continue;
            }
            let dx = karts[j].x - karts[i].x;
            let dz = karts[j].z - karts[i].z;
            let dist = dx.hypot(dz);
            if dist < KART_BUMP_DIST {
                let (nx, nz) = if dist > 1e-4 { (dx / dist, dz / dist) } else { (1.0, 0.0) };
                let mi = karts[i].stats.bump_mass();
                let mj = karts[j].stats.bump_mass();
                let total_m = (mi + mj).max(0.1);
                let overlap = KART_BUMP_DIST - dist;
                karts[i].x -= nx * overlap * (mj / total_m);
                karts[i].z -= nz * overlap * (mj / total_m);
                karts[j].x += nx * overlap * (mi / total_m);
                karts[j].z += nz * overlap * (mi / total_m);

                let i_ram = karts[i].star_left > 0.0 || karts[i].bullet_left > 0.0;
                let j_ram = karts[j].star_left > 0.0 || karts[j].bullet_left > 0.0;
                if i_ram && !j_ram {
                    karts[j].spin();
                } else if j_ram && !i_ram {
                    karts[i].spin();
                } else if (karts[i].in_mag_zone || karts[j].in_mag_zone)
                    && karts[i].spin_boost_cd <= 0.0
                    && karts[j].spin_boost_cd <= 0.0
                {
                    karts[i].apply_boost(0.85, 1.30);
                    karts[j].apply_boost(0.85, 1.30);
                    karts[i].spin_boost_cd = 1.0;
                    karts[j].spin_boost_cd = 1.0;
                    spin_boosted.push(i);
                    spin_boosted.push(j);
                }
            }
        }
    }
    spin_boosted
}

/// Update slipstream drafting charge for every kart following closely behind a rival.
pub fn tick_slipstream(karts: &mut [KartBody], dt: f32) -> Vec<usize> {
    let mut surged = Vec::new();
    let snapshot: Vec<(f32, f32, f32, f32)> =
        karts.iter().map(|k| (k.x, k.z, k.yaw, k.speed)).collect();
    for (i, k) in karts.iter_mut().enumerate() {
        if k.speed < 20.0 || k.spin_left > 0.0 || k.air_height > 0.2 {
            k.draft_charge = (k.draft_charge - dt * 1.5).max(0.0);
            continue;
        }
        let (fx, fz) = (k.yaw.sin(), -k.yaw.cos());
        let (rx, rz) = (-fz, fx);
        let mut drafting = false;
        for (j, &(ox, oz, oyaw, ospeed)) in snapshot.iter().enumerate() {
            if i == j || ospeed < 15.0 {
                continue;
            }
            let dx = ox - k.x;
            let dz = oz - k.z;
            let fwd = dx * fx + dz * fz;
            let side = (dx * rx + dz * rz).abs();
            let aligned = track::wrap_angle(oyaw - k.yaw).abs() < 0.55;
            if aligned && (3.5..=18.5).contains(&fwd) && side < 3.2 {
                drafting = true;
                break;
            }
        }
        if drafting {
            k.draft_charge += dt;
            if k.draft_charge >= DRAFT_CHARGE_TIME {
                k.apply_boost(1.15, 1.34);
                k.draft_charge = 0.0;
                surged.push(i);
            }
        } else {
            k.draft_charge = (k.draft_charge - dt * 1.2).max(0.0);
        }
    }
    surged
}
