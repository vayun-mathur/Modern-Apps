//! Competitive 8-racer AI driver brain for circuit racing and Battle Arenas.
//!
//! Features Easy/Normal/Hard skill tiers, distinct racing lines, boost-pad &
//! coin & ramp seeking, hazard dodging, rubber-banding, smart item timing
//! (including using Sonic Horn to destroy incoming Blue Leader Shells!), and
//! arena hunting/coin-collection behaviors.

use crate::build_parts::{AiDifficulty, GameMode};
use crate::items::{Banana, HeldItem, Shell, ShellKind};
use crate::physics::{DriveInput, KartBody, SpeedClass};
use crate::track::{self, Track};

/// AI pace as a fraction of top speed before per-driver wobble.
pub const AI_PACE: f32 = 0.78;
/// Rubber-band gain: pace points earned per [`RUBBER_STEP`] laps of deficit.
pub const RUBBER_GAIN: f32 = 0.02;
/// Deficit step (in laps, fractional) that earns one [`RUBBER_GAIN`].
pub const RUBBER_STEP: f32 = 0.05;
/// Hard cap on effective AI pace.
pub const AI_PACE_MAX: f32 = 0.98;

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

/// One AI driver: skill wobble, racing line bias, branch choice seed, and smoothed steering.
#[derive(Debug, Clone)]
pub struct AiDriver {
    /// Stable AI seat index used for deterministic branch-split variety.
    pub index: usize,
    /// Per-driver pace multiplier (`0.88..=0.98`).
    pub wobble: f32,
    /// Smoothed steering output `-1..1`.
    pub steer: f32,
    /// Preferred lateral racing line offset in metres.
    pub lane_bias: f32,
    /// Difficulty tier.
    pub difficulty: AiDifficulty,
}

impl AiDriver {
    /// Create driver `index` of `count` with Normal difficulty.
    pub fn new(index: usize, count: usize) -> Self {
        Self::with_difficulty(index, count, AiDifficulty::Normal)
    }

    /// Create driver `index` of `count` at `difficulty`.
    pub fn with_difficulty(index: usize, count: usize, difficulty: AiDifficulty) -> Self {
        let spread = if count <= 1 { 0.0 } else { index as f32 / (count - 1) as f32 };
        let lane_bias = match index % 6 {
            0 => -2.8,
            1 => 2.6,
            2 => -1.2,
            3 => 1.4,
            4 => -3.2,
            _ => 0.2,
        };
        Self { index, wobble: 0.90 + 0.08 * (1.0 - spread), steer: 0.0, lane_bias, difficulty }
    }

    /// Drive one tick on Sunset Oval (compatibility helper for unit tests).
    pub fn control(&mut self, kart: &KartBody, deficit_laps: f32) -> DriveInput {
        let track = track::track_by_id(0);
        self.control_on(&track, kart, deficit_laps, SpeedClass::Cc100, &[])
    }

    /// Drive one tick on circuit or point-to-point `track` (including split-branch selection).
    pub fn control_on(
        &mut self,
        track: &Track,
        kart: &KartBody,
        deficit_laps: f32,
        speed_class: SpeedClass,
        bananas: &[Banana],
    ) -> DriveInput {
        let look_dist = (11.0 + kart.speed * 0.16).clamp(11.0, 22.0);
        let ahead_s = track.advance(kart.track_s, look_dist);
        let ahead = track.point_at(ahead_s);

        let branch_lane = track::ai_branch_target_lane(
            track,
            self.index,
            kart.track_s,
            ahead_s,
            kart.lap,
            self.difficulty == AiDifficulty::Hard,
        );
        let mut target_lane = branch_lane.unwrap_or(self.lane_bias);
        if branch_lane.is_none() {
            for pad in &track.boost_pads {
                if !pad.is_active_on_lap(kart.lap) {
                    continue;
                }
                let ds = track.signed_delta_s(kart.track_s, pad.track_s);
                if ds > 4.0 && ds < 28.0 {
                    target_lane = pad.lane;
                    break;
                }
            }
            for ramp in &track.ramps {
                let ds = track.signed_delta_s(kart.track_s, ramp.track_s);
                if ds > 5.0 && ds < 24.0 {
                    target_lane = ramp.lane;
                    break;
                }
            }
        }
        for b in bananas {
            let dist = (b.x - kart.x).hypot(b.z - kart.z);
            if dist < 14.0 {
                let b_lat = track::lateral(b.x, b.z, &ahead);
                if (b_lat - target_lane).abs() < 3.0 {
                    target_lane += if b_lat >= target_lane { -3.5 } else { 3.5 };
                }
            }
        }

        let tx = ahead.x + ahead.nx * target_lane;
        let tz = ahead.z + ahead.nz * target_lane;
        let desired = (tx - kart.x).atan2(-(tz - kart.z));
        let err = track::wrap_angle(desired - kart.yaw);
        let target = (err * 1.65).clamp(-1.0, 1.0);
        self.steer += (target - self.steer) * 0.18;

        let max_drift_tier = match self.difficulty {
            AiDifficulty::Easy => 1,
            AiDifficulty::Normal => 2,
            AiDifficulty::Hard => 3,
        };
        let tight = err.abs() > 0.42 && kart.drift_tier < max_drift_tier;
        let brake_200 = speed_class == SpeedClass::Cc200 && err.abs() > 0.85;
        let trick = kart.air_height > 0.25 && !kart.trick_done;
        let pace = (effective_pace(self.wobble, deficit_laps)
            * speed_class.ai_mult()
            * self.difficulty.pace_mult())
        .min(AI_PACE_MAX);
        DriveInput {
            throttle: pace,
            steering: self.steer,
            brake: if brake_200 { 0.45 } else { 0.0 },
            drift: tight,
            trick,
            ..Default::default()
        }
    }

    /// Arena Battle AI: hunt nearby rivals in Balloon Battle or chase coins in Coin Runners.
    pub fn control_arena(
        &mut self,
        kart: &KartBody,
        target: Option<(f32, f32)>,
        speed_class: SpeedClass,
        ticks: u64,
    ) -> DriveInput {
        let (tx, tz) = target.unwrap_or_else(|| {
            let a = ticks as f32 * 0.02 + self.lane_bias;
            (a.cos() * 40.0, a.sin() * 40.0)
        });
        let desired = (tx - kart.x).atan2(-(tz - kart.z));
        let err = track::wrap_angle(desired - kart.yaw);
        let steer_t = (err * 1.7).clamp(-1.0, 1.0);
        self.steer += (steer_t - self.steer) * 0.20;
        let pace = (0.80 * self.wobble * speed_class.ai_mult() * self.difficulty.pace_mult())
            .clamp(0.55, AI_PACE_MAX);
        DriveInput {
            throttle: pace,
            steering: self.steer,
            drift: err.abs() > 0.55,
            ..Default::default()
        }
    }
}

/// Smart AI item usage decision (supports all 18 Kado items + Shock Ring Sky Striker counter!).
pub fn ai_should_fire(
    track: &Track,
    kart: &KartBody,
    held: HeldItem,
    pos: usize,
    mode: GameMode,
    shells: &[Shell],
    ticks: u64,
) -> bool {
    match held {
        HeldItem::None => false,
        HeldItem::SolarPrism
        | HeldItem::RocketPod
        | HeldItem::EmpPulse
        | HeldItem::KadoToken
        | HeldItem::SootCloud
        | HeldItem::OverdriveCore => true,
        HeldItem::ShockRing => {
            // Fire immediately when a Sky Striker or any rival projectile is close!
            let blue_near = shells.iter().any(|s| {
                s.kind == ShellKind::SkyStriker && (s.x - kart.x).hypot(s.z - kart.z) < 12.0
            });
            blue_near || ticks % 110 == 0
        }
        HeldItem::TurboCell | HeldItem::TripleTurbo => {
            if track.is_arena {
                ticks % 50 == 0
            } else {
                let p = track.point_at(kart.track_s);
                track::heading_error(kart.yaw, &p).abs() < 0.16
            }
        }
        HeldItem::SkyStriker => pos > 0 && ticks % 40 == 0,
        HeldItem::SeekerDrone
        | HeldItem::TripleSeekers
        | HeldItem::BumperDisc
        | HeldItem::TripleDiscs => (pos > 0 || mode.is_battle()) && ticks % 45 == 0,
        HeldItem::SlimePod | HeldItem::TripleSlime | HeldItem::SparkMine => ticks % 85 == 0,
    }
}
