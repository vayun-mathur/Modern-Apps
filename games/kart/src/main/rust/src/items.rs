//! 18 Original Kado-Universe Items, Double Item Slots, Trailing Shields, and MK8D Deal Tables.

use crate::build_parts::ItemRule;

pub use crate::items_ai::{
    effective_pace, rubber_boost, AiDriver, AI_PACE, AI_PACE_MAX, RUBBER_GAIN, RUBBER_STEP,
};
pub use crate::items_sim::{
    tick_bananas, tick_bananas_full, tick_bombs, tick_shells, tick_shells_full, tick_shells_on,
    ShellHit,
};

/// Seconds before a grabbed item box respawns.
pub const BOX_RESPAWN: f32 = 6.5;
/// Bumper Disc / Seeker Drone / Sky Striker travel speeds in m/s.
pub const SHELL_SPEED: f32 = 52.0;
#[allow(missing_docs)]
pub const RED_SHELL_SPEED: f32 = 50.0;
#[allow(missing_docs)]
pub const BLUE_SHELL_SPEED: f32 = 68.0;
/// Projectile, hazard, and fuse durations in seconds.
pub const SHELL_LIFE: f32 = 8.0;
#[allow(missing_docs)]
pub const BLUE_SHELL_LIFE: f32 = 16.0;
#[allow(missing_docs)]
pub const BANANA_LIFE: f32 = 25.0;
#[allow(missing_docs)]
pub const BOMB_FUSE: f32 = 2.6;
/// Blast, Shock Ring, item-box, and Slime Pod radii in metres.
pub const BLAST_RADIUS: f32 = 8.5;
#[allow(missing_docs)]
pub const SONIC_HORN_RADIUS: f32 = 11.5;
#[allow(missing_docs)]
pub const BOX_RADIUS: f32 = 3.6;
#[allow(missing_docs)]
pub const BANANA_RADIUS: f32 = 2.0;

/// All 18 original Kado-universe race & battle items (preserving exact MK8D mechanics).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum HeldItem {
    /// Empty slot.
    #[default]
    None,
    /// Single speed boost canister.
    TurboCell,
    /// 3 speed boost charges.
    TripleTurbo,
    /// Rapid unlimited boosts for 6 seconds.
    OverdriveCore,
    /// Straight wall-bouncing emerald bumper-puck projectile + rear shield.
    BumperDisc,
    /// 3 orbiting Bumper Discs.
    TripleDiscs,
    /// Homing crimson winged disc targeting rival ahead + rear shield.
    SeekerDrone,
    /// 3 orbiting Seeker Drones.
    TripleSeekers,
    /// 1st-place aerial striker racing down track to blast the leader.
    SkyStriker,
    /// Dropped sunny golden bouncy Slime Pod spin-out hazard + rear shield.
    SlimePod,
    /// 3 deployable Slime Pods.
    TripleSlime,
    /// Lobbed/dropped charcoal-and-amber Spark Mine with timed explosion radius.
    SparkMine,
    /// Radial Shock Ring shockwave destroying hazards & incoming Sky Strikers.
    ShockRing,
    /// Global EMP Pulse zap & shrink affecting all rivals.
    EmpPulse,
    /// High-speed Rocket Pod autopilot surge.
    RocketPod,
    /// Invincibility + speed + off-road Solar Prism crystal.
    SolarPrism,
    /// Instant +2 Kado Tokens (+1% top speed each, max 10).
    KadoToken,
    /// Mischievous Soot Cloud: steals rival item & grants brief phase-out.
    SootCloud,
}

impl HeldItem {
    /// Wire token emitted in HUD telemetry JSON.
    pub fn as_str(self) -> &'static str {
        match self {
            Self::None => "none",
            Self::TurboCell => "turbo_cell",
            Self::TripleTurbo => "triple_turbo",
            Self::OverdriveCore => "overdrive_core",
            Self::BumperDisc => "bumper_disc",
            Self::TripleDiscs => "triple_discs",
            Self::SeekerDrone => "seeker_drone",
            Self::TripleSeekers => "triple_seekers",
            Self::SkyStriker => "sky_striker",
            Self::SlimePod => "slime_pod",
            Self::TripleSlime => "triple_slime",
            Self::SparkMine => "spark_mine",
            Self::ShockRing => "shock_ring",
            Self::EmpPulse => "emp_pulse",
            Self::RocketPod => "rocket_pod",
            Self::SolarPrism => "solar_prism",
            Self::KadoToken => "kado_token",
            Self::SootCloud => "soot_cloud",
        }
    }

    /// Initial charge count when dealt into a slot.
    pub fn initial_charges(self) -> u8 {
        match self {
            Self::None => 0,
            Self::TripleTurbo | Self::TripleDiscs | Self::TripleSeekers | Self::TripleSlime => 3,
            _ => 1,
        }
    }

    /// True if this item can be trailed behind the kart's tailpipe as a rear shield.
    pub fn can_trail(self) -> bool {
        matches!(self, Self::BumperDisc | Self::SeekerDrone | Self::SlimePod)
    }
}

/// One inventory slot holding an item and remaining charges.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct ItemSlot {
    /// Active item kind.
    pub item: HeldItem,
    /// Remaining uses (`1` or `3` for triples).
    pub charges: u8,
}

impl ItemSlot {
    /// Construct a fresh slot with default charges.
    pub fn new(item: HeldItem) -> Self {
        Self { item, charges: item.initial_charges() }
    }

    /// True when empty.
    pub fn is_empty(self) -> bool {
        self.item == HeldItem::None || self.charges == 0
    }
}

/// A pickup box on the track (single or double).
#[derive(Debug, Clone)]
pub struct ItemBox {
    /// Arc position of the box.
    pub track_s: f32,
    /// Lane offset in metres.
    pub lane: f32,
    /// True for a Double Item Box (fills both slots at once).
    pub is_double: bool,
    /// Seconds until it comes back after being taken.
    pub respawn_left: f32,
}

/// Projectile disc/drone flavor.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ShellKind {
    /// Straight wall-bouncing emerald Bumper Disc.
    BumperDisc,
    /// Homing crimson Seeker Drone locking onto rival ahead.
    SeekerDrone,
    /// Cobalt winged Sky Striker hunting 1st place down the centerline.
    SkyStriker,
}

/// A live Bumper Disc, Seeker Drone, or Sky Striker projectile.
#[derive(Debug, Clone)]
#[allow(missing_docs)]
pub struct Shell {
    pub owner: usize,
    pub x: f32,
    pub y: f32,
    pub z: f32,
    pub yaw: f32,
    pub track_s: f32,
    pub homing: bool,
    pub kind: ShellKind,
    pub bounces_left: u8,
    pub life: f32,
    pub grace: f32,
}

/// A dropped Slime Pod hazard sitting on the road.
#[derive(Debug, Clone)]
#[allow(missing_docs)]
pub struct Banana {
    pub owner: usize,
    pub x: f32,
    pub y: f32,
    pub z: f32,
    pub life: f32,
    pub grace: f32,
}

/// An arc-thrown Spark Mine with timed explosion radius.
#[derive(Debug, Clone)]
#[allow(missing_docs)]
pub struct BlastBomb {
    pub owner: usize,
    pub x: f32,
    pub y: f32,
    pub z: f32,
    pub vx: f32,
    pub vy: f32,
    pub vz: f32,
    pub fuse: f32,
    pub grace: f32,
}

/// Visual blast effect ring (Sky Striker / Spark Mine / Shock Ring).
#[derive(Debug, Clone)]
#[allow(missing_docs)]
pub struct BlastRing {
    pub x: f32,
    pub y: f32,
    pub z: f32,
    pub max_radius: f32,
    pub time_left: f32,
    pub duration: f32,
    pub color: [f32; 3],
}

/// Deterministic distance-weighted MK8D item table respecting [`ItemRule`].
pub fn deal_item_with_rule(
    position: usize,
    kart_count: usize,
    roll: u64,
    rule: ItemRule,
) -> HeldItem {
    match rule {
        ItemRule::NoItems => return HeldItem::None,
        ItemRule::ShellsOnly => {
            let b = (roll % 100) as usize;
            return if position == 0 {
                if b < 60 {
                    HeldItem::BumperDisc
                } else {
                    HeldItem::TripleDiscs
                }
            } else if position * 2 < kart_count {
                pick_weighted(
                    b,
                    &[(40, HeldItem::BumperDisc), (75, HeldItem::SeekerDrone)],
                    HeldItem::TripleDiscs,
                )
            } else {
                pick_weighted(
                    b,
                    &[
                        (35, HeldItem::TripleSeekers),
                        (65, HeldItem::SeekerDrone),
                        (85, HeldItem::SkyStriker),
                    ],
                    HeldItem::TripleDiscs,
                )
            };
        }
        ItemRule::Frantic => {
            let pool = [
                HeldItem::TripleTurbo,
                HeldItem::OverdriveCore,
                HeldItem::TripleSeekers,
                HeldItem::SkyStriker,
                HeldItem::SparkMine,
                HeldItem::ShockRing,
                HeldItem::EmpPulse,
                HeldItem::RocketPod,
                HeldItem::SolarPrism,
                HeldItem::SootCloud,
            ];
            return pool[(roll as usize) % pool.len()];
        }
        ItemRule::Normal => {}
    }

    if kart_count <= 1 {
        return HeldItem::TurboCell;
    }
    let b = (roll % 100) as usize;
    if position == 0 {
        pick_weighted(
            b,
            &[
                (30, HeldItem::SlimePod),
                (55, HeldItem::KadoToken),
                (78, HeldItem::BumperDisc),
                (90, HeldItem::ShockRing),
            ],
            HeldItem::TurboCell,
        )
    } else if position * 3 < kart_count {
        pick_weighted(
            b,
            &[
                (20, HeldItem::SeekerDrone),
                (36, HeldItem::BumperDisc),
                (50, HeldItem::TurboCell),
                (62, HeldItem::TripleSlime),
                (74, HeldItem::SparkMine),
                (84, HeldItem::TripleDiscs),
                (92, HeldItem::ShockRing),
            ],
            HeldItem::KadoToken,
        )
    } else if position * 3 < kart_count * 2 {
        pick_weighted(
            b,
            &[
                (18, HeldItem::TripleTurbo),
                (34, HeldItem::SeekerDrone),
                (48, HeldItem::TripleSeekers),
                (60, HeldItem::SkyStriker),
                (72, HeldItem::SootCloud),
                (84, HeldItem::SparkMine),
                (92, HeldItem::SolarPrism),
            ],
            HeldItem::OverdriveCore,
        )
    } else {
        pick_weighted(
            b,
            &[
                (22, HeldItem::RocketPod),
                (42, HeldItem::SolarPrism),
                (60, HeldItem::OverdriveCore),
                (76, HeldItem::EmpPulse),
                (90, HeldItem::TripleTurbo),
            ],
            HeldItem::SkyStriker,
        )
    }
}

/// Minimum race elapsed seconds before EMP Pulse can be dealt to far-behind racers.
pub const LIGHTNING_MIN_ELAPSED_SECS: f32 = 25.0;

fn pick_weighted(b: usize, table: &[(usize, HeldItem)], fallback: HeldItem) -> HeldItem {
    table.iter().find(|&&(t, _)| b < t).map_or(fallback, |&(_, item)| item)
}

/// MK8D-style placement + distance-behind-1st item distribution (`rank_1based` in `1..=8`,
/// `distance_behind_first_m >= 0.0`, `race_elapsed_s >= 0.0`).
///
/// 1st place stays defensive only; close/mid/far-behind pools scale by metres behind 1st
/// (EMP Pulse gated to `race_elapsed_s >= 25.0`), and `avoid_token` enforces no-double-Token.
pub fn deal_item_for_distance(
    rank_1based: usize,
    distance_behind_first_m: f32,
    race_elapsed_s: f32,
    roll: u64,
    rule: ItemRule,
    avoid_token: bool,
) -> HeldItem {
    let rank = rank_1based.max(1);
    if rule != ItemRule::Normal {
        let item = deal_item_with_rule(rank - 1, 8, roll, rule);
        return if avoid_token && item == HeldItem::KadoToken {
            HeldItem::BumperDisc
        } else {
            item
        };
    }
    let dist =
        if distance_behind_first_m.is_finite() { distance_behind_first_m.max(0.0) } else { 0.0 };
    let elapsed = if race_elapsed_s.is_finite() { race_elapsed_s.max(0.0) } else { 0.0 };
    let b = (roll % 100) as usize;
    let item = if rank == 1 {
        pick_weighted(
            b,
            &[(34, HeldItem::SlimePod), (66, HeldItem::BumperDisc), (88, HeldItem::KadoToken)],
            HeldItem::ShockRing,
        )
    } else if dist <= 120.0 && rank <= 4 {
        pick_weighted(
            b,
            &[
                (24, HeldItem::SeekerDrone),
                (42, HeldItem::BumperDisc),
                (56, HeldItem::SlimePod),
                (72, HeldItem::TurboCell),
                (82, HeldItem::KadoToken),
                (92, HeldItem::SparkMine),
            ],
            HeldItem::SootCloud,
        )
    } else if dist <= 280.0 {
        pick_weighted(
            b,
            &[
                (20, HeldItem::TurboCell),
                (38, HeldItem::TripleTurbo),
                (56, HeldItem::SeekerDrone),
                (70, HeldItem::SparkMine),
                (80, HeldItem::SootCloud),
                (92, HeldItem::SolarPrism),
            ],
            HeldItem::SkyStriker,
        )
    } else {
        let zap = if elapsed >= LIGHTNING_MIN_ELAPSED_SECS {
            HeldItem::EmpPulse
        } else {
            HeldItem::SolarPrism
        };
        pick_weighted(
            b,
            &[
                (24, HeldItem::TripleTurbo),
                (46, HeldItem::SolarPrism),
                (62, zap),
                (76, HeldItem::SkyStriker),
                (88, HeldItem::SparkMine),
                (95, HeldItem::OverdriveCore),
            ],
            HeldItem::RocketPod,
        )
    };
    if avoid_token && item == HeldItem::KadoToken {
        if rank == 1 {
            HeldItem::BumperDisc
        } else {
            HeldItem::TurboCell
        }
    } else {
        item
    }
}

/// Deal two items for a Double Item Box while enforcing MK8D's no-double-Kado-Token rule.
pub fn deal_double_item_pair(
    rank_1based: usize,
    distance_behind_first_m: f32,
    race_elapsed_s: f32,
    roll: u64,
    rule: ItemRule,
) -> (HeldItem, HeldItem) {
    let first = deal_item_for_distance(
        rank_1based,
        distance_behind_first_m,
        race_elapsed_s,
        roll,
        rule,
        false,
    );
    let second_roll = roll.wrapping_mul(6364136223846793005).wrapping_add(59);
    let second = deal_item_for_distance(
        rank_1based,
        distance_behind_first_m,
        race_elapsed_s,
        second_roll,
        rule,
        first == HeldItem::KadoToken,
    );
    (first, second)
}

/// Default Normal-rule weighted item deal (compatibility wrapper).
pub fn deal_item_weighted(position: usize, kart_count: usize, roll: u64) -> HeldItem {
    deal_item_with_rule(position, kart_count, roll, ItemRule::Normal)
}

/// Simple position-based item deal (compatibility helper).
pub fn deal_item(position: usize, kart_count: usize) -> HeldItem {
    if kart_count <= 1 {
        return HeldItem::TurboCell;
    }
    if position * 2 >= kart_count {
        HeldItem::SeekerDrone
    } else {
        HeldItem::TurboCell
    }
}

#[cfg(test)]
mod items_tests;
