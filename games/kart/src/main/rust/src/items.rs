//! Items and AI: what makes a race a race rather than a time trial.
//!
//! Five classic arcade items: Boost Mushroom, Green Shell (wall-bouncing),
//! Red Homing Shell (locks onto rivals ahead), Banana Peel (dropped road
//! hazard), and Invincibility Star (speed + off-road immunity + ramming).
//! AI drivers follow distinct racing lines with per-driver pace, boost-pad
//! seeking, hazard avoidance, corner drifting, rubber-banding, and smart item use.

use crate::physics::{DriveInput, KartBody, SpeedClass};
use crate::track::{self, Track};

/// Seconds before a grabbed item box respawns.
pub const BOX_RESPAWN: f32 = 7.0;
/// Green shell travel speed in m/s.
pub const SHELL_SPEED: f32 = 50.0;
/// Red homing shell travel speed in m/s.
pub const RED_SHELL_SPEED: f32 = 48.0;
/// Shell lifetime in seconds before it fizzles.
pub const SHELL_LIFE: f32 = 7.0;
/// Banana hazard lifetime in seconds.
pub const BANANA_LIFE: f32 = 25.0;
/// Item-box grab radius in metres.
pub const BOX_RADIUS: f32 = 3.5;
/// Banana hit radius in metres.
pub const BANANA_RADIUS: f32 = 2.0;
/// AI pace as a fraction of top speed, before the per-driver wobble.
pub const AI_PACE: f32 = 0.78;
/// Rubber-band gain: pace points earned per [RUBBER_STEP] laps of deficit.
pub const RUBBER_GAIN: f32 = 0.02;
/// Deficit step (in laps, fractional) that earns one [RUBBER_GAIN].
pub const RUBBER_STEP: f32 = 0.05;
/// Hard cap on effective AI pace: backmarkers close in, never teleport past.
pub const AI_PACE_MAX: f32 = 0.96;

/// What a kart is holding. One slot: firing spends it.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum HeldItem {
    /// Empty slot.
    #[default]
    None,
    /// Instant speed boost.
    Mushroom,
    /// Straight-flying green shell that bounces off outer track walls.
    GreenShell,
    /// Homing red shell that steers toward the nearest rival ahead.
    RedShell,
    /// Dropped banana peel hazard behind the kart.
    Banana,
    /// Temporary invincibility, speed boost, off-road immunity, and ramming.
    Star,
}

impl HeldItem {
    /// Wire string emitted in HUD telemetry JSON.
    pub fn as_str(self) -> &'static str {
        match self {
            Self::None => "none",
            Self::Mushroom => "mushroom",
            Self::GreenShell => "green_shell",
            Self::RedShell => "red_shell",
            Self::Banana => "banana",
            Self::Star => "star",
        }
    }
}

/// A pickup box on the track. Taken boxes respawn on a timer.
#[derive(Debug, Clone)]
pub struct ItemBox {
    /// Arc position of the box.
    pub track_s: f32,
    /// Lane offset in metres.
    pub lane: f32,
    /// Seconds until it comes back after being taken.
    pub respawn_left: f32,
}

/// A live shell projectile (green straight/bouncing or red homing).
#[derive(Debug, Clone)]
pub struct Shell {
    /// Who fired it (immune during grace).
    pub owner: usize,
    /// World X position.
    pub x: f32,
    /// World Y elevation.
    pub y: f32,
    /// World Z position.
    pub z: f32,
    /// Heading; forward is `(sin yaw, -cos yaw)`.
    pub yaw: f32,
    /// Arc position along the track (used for wall bounces & homing).
    pub track_s: f32,
    /// True for a homing Red Shell, false for a Green Shell.
    pub homing: bool,
    /// Remaining outer-wall bounces (green shells).
    pub bounces_left: u8,
    /// Seconds left before it fizzles.
    pub life: f32,
    /// Grace timer for the owner.
    pub grace: f32,
}

/// A dropped banana peel hazard sitting on the track.
#[derive(Debug, Clone)]
pub struct Banana {
    /// Who dropped it (immune during brief grace).
    pub owner: usize,
    /// World X position.
    pub x: f32,
    /// World Y elevation.
    pub y: f32,
    /// World Z position.
    pub z: f32,
    /// Seconds left before despawning.
    pub life: f32,
    /// Grace timer for the dropper.
    pub grace: f32,
}

/// Deterministic item distribution by race position (0 = leader) and `roll`.
///
/// Leaders get defensive items (Banana / Green Shell / Mushroom); mid-pack
/// receives a mix of Mushrooms, Red/Green Shells, and Bananas; backmarkers
/// earn comeback items (Star, Mushroom, Red Shell).
pub fn deal_item_weighted(position: usize, kart_count: usize, roll: u64) -> HeldItem {
    if kart_count <= 1 {
        return HeldItem::Mushroom;
    }
    let bucket = (roll % 100) as usize;
    if position == 0 {
        if bucket < 50 {
            HeldItem::Banana
        } else if bucket < 80 {
            HeldItem::GreenShell
        } else {
            HeldItem::Mushroom
        }
    } else if position * 2 < kart_count {
        if bucket < 35 {
            HeldItem::Mushroom
        } else if bucket < 65 {
            HeldItem::GreenShell
        } else if bucket < 85 {
            HeldItem::RedShell
        } else {
            HeldItem::Banana
        }
    } else if position + 1 >= kart_count && kart_count >= 3 {
        if bucket < 35 {
            HeldItem::Star
        } else if bucket < 70 {
            HeldItem::Mushroom
        } else {
            HeldItem::RedShell
        }
    } else if bucket < 40 {
        HeldItem::RedShell
    } else if bucket < 75 {
        HeldItem::Mushroom
    } else if bucket < 90 {
        HeldItem::Star
    } else {
        HeldItem::GreenShell
    }
}

/// Position-based item deal with default roll (compatibility helper).
pub fn deal_item(position: usize, kart_count: usize) -> HeldItem {
    if kart_count <= 1 {
        return HeldItem::Mushroom;
    }
    let back_half = position * 2 >= kart_count;
    if back_half {
        HeldItem::RedShell
    } else {
        HeldItem::Mushroom
    }
}

/// One AI driver: pace wobble, lane bias, and smoothed steering.
#[derive(Debug, Clone)]
pub struct AiDriver {
    /// 0.90..=0.98 per-driver pace multiplier.
    pub wobble: f32,
    /// Current steering output -1..1, smoothed so AI karts don't jitter.
    pub steer: f32,
    /// Preferred lateral racing line offset in metres (-2.8..+2.8).
    pub lane_bias: f32,
}

/// Rubber-band boost in pace points for `deficit_laps` behind the leader.
pub fn rubber_boost(deficit_laps: f32) -> f32 {
    if deficit_laps <= 0.0 {
        return 0.0;
    }
    (deficit_laps / RUBBER_STEP).floor() * RUBBER_GAIN
}

/// Effective AI pace combining wobble, rubber-banding, and hard cap.
pub fn effective_pace(wobble: f32, deficit_laps: f32) -> f32 {
    (AI_PACE * wobble + rubber_boost(deficit_laps)).min(AI_PACE_MAX)
}

impl AiDriver {
    /// Create driver `index` of `count`: spread wobble and lane bias across the field.
    pub fn new(index: usize, count: usize) -> Self {
        let spread = if count <= 1 { 0.0 } else { index as f32 / (count - 1) as f32 };
        let lane_bias = match index % 4 {
            0 => -2.2,
            1 => 2.2,
            2 => -0.8,
            _ => 1.0,
        };
        Self { wobble: 0.90 + 0.08 * (1.0 - spread), steer: 0.0, lane_bias }
    }

    /// Drive one tick on Sunset Oval (compatibility helper for unit tests).
    pub fn control(&mut self, kart: &KartBody, deficit_laps: f32) -> DriveInput {
        let track = track::track_by_id(0);
        self.control_on(&track, kart, deficit_laps, SpeedClass::Cc100, &[])
    }

    /// Drive one tick on `track`: follow racing line, aim for nearby boost pads,
    /// sidestep bananas, and drift cleanly through tight corners.
    pub fn control_on(
        &mut self,
        track: &Track,
        kart: &KartBody,
        deficit_laps: f32,
        speed_class: SpeedClass,
        bananas: &[Banana],
    ) -> DriveInput {
        let look_dist = (11.0 + kart.speed * 0.16).clamp(11.0, 20.0);
        let ahead_s = track.advance(kart.track_s, look_dist);
        let ahead = track.point_at(ahead_s);

        // Pick target lane: bias toward a nearby boost pad, or dodge a banana.
        let mut target_lane = self.lane_bias;
        for pad in &track.boost_pads {
            let ds = track.signed_delta_s(kart.track_s, pad.track_s);
            if ds > 4.0 && ds < 28.0 {
                target_lane = pad.lane;
                break;
            }
        }
        for b in bananas {
            let dx = b.x - kart.x;
            let dz = b.z - kart.z;
            let dist = dx.hypot(dz);
            if dist < 14.0 {
                let b_lat = track::lateral(b.x, b.z, &ahead);
                if (b_lat - target_lane).abs() < 3.0 {
                    target_lane = if b_lat >= 0.0 { -3.5 } else { 3.5 };
                }
            }
        }

        let tx = ahead.x + ahead.nx * target_lane;
        let tz = ahead.z + ahead.nz * target_lane;
        let desired = (tx - kart.x).atan2(-(tz - kart.z));
        let err = track::wrap_angle(desired - kart.yaw);
        let target = (err * 1.65).clamp(-1.0, 1.0);
        self.steer += (target - self.steer) * 0.18;

        // Drift through sharp bends, release when corner straightens or Tier 2 is charged.
        let tight = err.abs() > 0.42 && kart.drift_tier < 2;
        let pace =
            (effective_pace(self.wobble, deficit_laps) * speed_class.ai_mult()).min(AI_PACE_MAX);
        DriveInput { throttle: pace, steering: self.steer, brake: 0.0, drift: tight, item: false }
    }
}

/// Tick all live shells on `track`: advance, home (Red Shells) or wall-bounce
/// (Green Shells), and return indices of hit karts.
pub fn tick_shells_on(
    shells: &mut Vec<Shell>,
    karts: &[KartBody],
    track: &Track,
    dt: f32,
) -> Vec<usize> {
    let mut hits = Vec::new();
    shells.retain_mut(|s| {
        s.life -= dt;
        if s.life <= 0.0 {
            return false;
        }
        s.grace = (s.grace - dt).max(0.0);

        if s.homing {
            // Lock onto nearest kart ahead (within 90 m) or follow track centerline.
            let mut best: Option<(f32, f32, f32)> = None;
            for (i, k) in karts.iter().enumerate() {
                if i == s.owner && s.grace > 0.0 {
                    continue;
                }
                let ds = track.signed_delta_s(s.track_s, k.track_s);
                if ds > -2.0 && ds < 95.0 {
                    let d = (k.x - s.x).hypot(k.z - s.z);
                    if best.is_none_or(|(bd, _, _)| d < bd) {
                        best = Some((d, k.x, k.z));
                    }
                }
            }
            let (tx, tz) = match best {
                Some((_, kx, kz)) => (kx, kz),
                None => {
                    let p = track.point_at(track.advance(s.track_s, 14.0));
                    (p.x, p.z)
                }
            };
            let desired = (tx - s.x).atan2(-(tz - s.z));
            let turn = track::wrap_angle(desired - s.yaw).clamp(-5.0 * dt, 5.0 * dt);
            s.yaw += turn;
        }

        let speed = if s.homing { RED_SHELL_SPEED } else { SHELL_SPEED };
        s.x += s.yaw.sin() * speed * dt;
        s.z += -s.yaw.cos() * speed * dt;

        // Track projection & outer-wall bounce for Green Shells.
        let p = track.point_at(s.track_s);
        let along = (s.x - p.x) * p.tx + (s.z - p.z) * p.tz;
        s.track_s = track.advance(s.track_s, along);
        let p_now = track.point_at(s.track_s);
        s.y = p_now.y;
        let lat = track::lateral(s.x, s.z, &p_now);
        let wall = track.half_width + 1.5;
        if !s.homing && lat.abs() > wall {
            if s.bounces_left == 0 {
                return false;
            }
            s.bounces_left -= 1;
            let clamped = lat.clamp(-wall, wall);
            let excess = lat - clamped;
            s.x -= p_now.nx * excess;
            s.z -= p_now.nz * excess;
            // Reflect heading across the track tangent.
            let (fx, fz) = (s.yaw.sin(), -s.yaw.cos());
            let vn = fx * p_now.nx + fz * p_now.nz;
            let rx = fx - 2.0 * vn * p_now.nx;
            let rz = fz - 2.0 * vn * p_now.nz;
            s.yaw = rx.atan2(-rz);
        }

        for (i, k) in karts.iter().enumerate() {
            if i == s.owner && s.grace > 0.0 {
                continue;
            }
            if (k.x - s.x).hypot(k.z - s.z) < crate::physics::HIT_RADIUS {
                hits.push(i);
                return false;
            }
        }
        true
    });
    hits
}

/// Compatibility helper: tick shells on Sunset Oval.
pub fn tick_shells(shells: &mut Vec<Shell>, karts: &[KartBody], dt: f32) -> Vec<usize> {
    let track = track::track_by_id(0);
    tick_shells_on(shells, karts, &track, dt)
}

/// Tick all dropped banana peels; returns indices of karts that slipped on one.
pub fn tick_bananas(bananas: &mut Vec<Banana>, karts: &[KartBody], dt: f32) -> Vec<usize> {
    let mut hits = Vec::new();
    bananas.retain_mut(|b| {
        b.life -= dt;
        if b.life <= 0.0 {
            return false;
        }
        b.grace = (b.grace - dt).max(0.0);
        for (i, k) in karts.iter().enumerate() {
            if i == b.owner && b.grace > 0.0 {
                continue;
            }
            if (k.x - b.x).hypot(k.z - b.z) < BANANA_RADIUS {
                hits.push(i);
                return false;
            }
        }
        true
    });
    hits
}

#[cfg(test)]
mod items_tests;
#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn leaders_defend_back_attacks() {
        assert_eq!(deal_item(0, 8), HeldItem::Mushroom);
        assert_eq!(deal_item(7, 8), HeldItem::RedShell);
        assert_eq!(deal_item_weighted(0, 4, 10), HeldItem::Banana);
        assert_eq!(deal_item_weighted(3, 4, 10), HeldItem::Star);
    }

    #[test]
    fn ai_stays_on_track_across_circuits() {
        for track_id in [0, 1, 3, 8, 11] {
            let track = track::track_by_id(track_id);
            let mut kart = KartBody::spawn_on(&track, 0.0, 0.0);
            kart.speed = crate::physics::TOP_SPEED * AI_PACE;
            let mut ai = AiDriver::new(0, 4);
            for _ in 0..900 {
                let c = ai.control_on(&track, &kart, 0.0, SpeedClass::Cc100, &[]);
                kart.tick_on(&track, SpeedClass::Cc100, &c, 1.0 / 60.0);
            }
            let p = track.point_at(kart.track_s);
            let lat = track::lateral(kart.x, kart.z, &p).abs();
            assert!(
                lat <= track.half_width + 3.5,
                "ai strayed on track {track_id} ({}): lat={lat}",
                track.name
            );
        }
    }

    #[test]
    fn red_shell_homes_onto_rival_ahead() {
        let track = track::track_by_id(1);
        let owner = KartBody::spawn_on(&track, 0.0, 0.0);
        let mut victim = KartBody::spawn_on(&track, 32.0, 2.5);
        victim.speed = 0.0;
        let mut shells = vec![Shell {
            owner: 0,
            x: owner.x,
            y: owner.y,
            z: owner.z,
            yaw: owner.yaw,
            track_s: owner.track_s,
            homing: true,
            bounces_left: 0,
            life: SHELL_LIFE,
            grace: 0.4,
        }];
        let karts = vec![owner, victim];
        let mut hit = false;
        for _ in 0..180 {
            if tick_shells_on(&mut shells, &karts, &track, 1.0 / 60.0).contains(&1) {
                hit = true;
                break;
            }
        }
        assert!(hit, "red shell never homed onto rival ahead");
    }

    #[test]
    fn banana_trips_passing_kart_and_despawns() {
        let victim = KartBody::spawn(20.0, 0.0);
        let mut bananas = vec![Banana {
            owner: 1,
            x: victim.x,
            y: victim.y,
            z: victim.z,
            life: BANANA_LIFE,
            grace: 0.0,
        }];
        let hits = tick_bananas(&mut bananas, &[victim], 1.0 / 60.0);
        assert_eq!(hits, vec![0]);
        assert!(bananas.is_empty());
    }
}
