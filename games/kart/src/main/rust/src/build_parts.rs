//! Driver & vehicle builder parts and real physics stat aggregation.
//!
//! 16-driver Scraplanders roster: 15 original Scraplanders-universe characters across
//! Light, Medium, and Heavy classes plus "My Yuu" (`YUU_DRIVER_ID = 15`), 4 chassis
//! bodies, 4 tire sets, and 3 gliders.

pub use crate::driver_roster::{DriverSpecies, DRIVERS, YUU_DRIVER, YUU_DRIVER_ID};
pub use crate::race_config::{AiDifficulty, GameMode, ItemRule, RaceConfig};

/// Driver weight tier influencing speed, acceleration, and bump momentum.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WeightClass {
    /// Nimble acceleration and tight handling.
    Light,
    /// Balanced all-round performance.
    Medium,
    /// High top speed and strong bump stability.
    Heavy,
}

/// One selectable driver archetype (15 Scraplanders characters + My Yuu = 16 total).
#[derive(Debug, Clone, Copy)]
pub struct DriverSpec {
    /// Stable integer id `0..=15` (`0..15` Scraplanders, `15` = My Yuu).
    pub id: u8,
    /// Original character display name.
    pub name: &'static str,
    /// Species silhouette built by `mesh_scrap_drivers` (or `mesh_yuu_driver`).
    pub species: DriverSpecies,
    /// Weight tier.
    pub weight_class: WeightClass,
    /// Primary accent RGB color.
    pub accent: [f32; 3],
    /// Secondary trim RGB color.
    pub secondary: [f32; 3],
    /// Base speed/accel/weight/handling/traction points (`1..=5`).
    pub stats: [u8; 5],
}

/// Chassis body silhouette & physics modifier.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ChassisKind {
    /// Classic 4-wheel open kart.
    ClassicKart,
    /// Lean sport turbo bike.
    TurboBike,
    /// Rugged roll-cage dune buggy.
    DuneBuggy,
    /// Low-slung wedge aero racer.
    AeroRacer,
}

/// One selectable chassis body (4 total).
#[derive(Debug, Clone, Copy)]
pub struct ChassisSpec {
    /// Stable integer id `0..4`.
    pub id: u8,
    /// Clean-room chassis name.
    pub name: &'static str,
    /// Geometry kind for 3D mesh builder.
    pub kind: ChassisKind,
    /// Speed/accel/weight/handling/traction bonus (`0..=4`).
    pub stats: [u8; 5],
}

/// Tire silhouette & off-road/grip modifier.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TireKind {
    /// Balanced street tires.
    Standard,
    /// Tall chunky off-road monster tires.
    Monster,
    /// Wide low-profile racing slicks.
    Slick,
    /// Compact agile mini rollers.
    MiniRoller,
}

/// One selectable tire set (4 total).
#[derive(Debug, Clone, Copy)]
pub struct TireSpec {
    /// Stable integer id `0..4`.
    pub id: u8,
    /// Clean-room tire name.
    pub name: &'static str,
    /// Tire geometry kind.
    pub kind: TireKind,
    /// Speed/accel/weight/handling/traction bonus (`0..=3`).
    pub stats: [u8; 5],
}

/// Glider wing geometry deployed off glider ramps.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum GliderKind {
    /// Swept delta wing.
    AeroWing,
    /// Arched dual-rib parafoil.
    Parafoil,
    /// Star-kite diamond canopy.
    StarKite,
}

/// One selectable glider (3 total).
#[derive(Debug, Clone, Copy)]
pub struct GliderSpec {
    /// Stable integer id `0..3`.
    pub id: u8,
    /// Clean-room glider name.
    pub name: &'static str,
    /// Geometry kind.
    pub kind: GliderKind,
    /// Canopy primary RGB.
    pub color: [f32; 3],
    /// Canopy trim RGB.
    pub accent: [f32; 3],
    /// Speed/accel/weight/handling/traction bonus (`0..=2`).
    pub stats: [u8; 5],
}

/// All 4 chassis bodies.
pub const CHASSIS: [ChassisSpec; 4] = [
    ChassisSpec {
        id: 0,
        name: "Classic Kart",
        kind: ChassisKind::ClassicKart,
        stats: [2, 3, 2, 3, 3],
    },
    ChassisSpec { id: 1, name: "Turbo Bike", kind: ChassisKind::TurboBike, stats: [3, 3, 1, 4, 2] },
    ChassisSpec { id: 2, name: "Dune Buggy", kind: ChassisKind::DuneBuggy, stats: [2, 2, 3, 2, 4] },
    ChassisSpec { id: 3, name: "Aero Racer", kind: ChassisKind::AeroRacer, stats: [4, 2, 3, 2, 2] },
];

/// All 4 tire sets.
pub const TIRES: [TireSpec; 4] = [
    TireSpec { id: 0, name: "Standard", kind: TireKind::Standard, stats: [2, 2, 2, 2, 2] },
    TireSpec { id: 1, name: "Monster", kind: TireKind::Monster, stats: [2, 1, 3, 1, 3] },
    TireSpec { id: 2, name: "Slick", kind: TireKind::Slick, stats: [3, 1, 2, 2, 1] },
    TireSpec { id: 3, name: "Mini Roller", kind: TireKind::MiniRoller, stats: [1, 3, 1, 3, 2] },
];

/// All 3 gliders.
pub const GLIDERS: [GliderSpec; 3] = [
    GliderSpec {
        id: 0,
        name: "Aero Wing",
        kind: GliderKind::AeroWing,
        color: [0.18, 0.70, 0.96],
        accent: [0.96, 0.96, 0.98],
        stats: [2, 1, 1, 1, 1],
    },
    GliderSpec {
        id: 1,
        name: "Parafoil",
        kind: GliderKind::Parafoil,
        color: [0.96, 0.42, 0.18],
        accent: [0.98, 0.88, 0.22],
        stats: [1, 2, 1, 2, 1],
    },
    GliderSpec {
        id: 2,
        name: "Star Kite",
        kind: GliderKind::StarKite,
        color: [0.64, 0.30, 0.96],
        accent: [1.00, 0.88, 0.28],
        stats: [1, 1, 2, 1, 2],
    },
];

/// Selected driver + vehicle parts for one racer.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct KartBuild {
    /// Index into [`DRIVERS`] (`0..15`) or [`YUU_DRIVER_ID`] (`15`).
    pub driver_id: u8,
    /// Index into [`CHASSIS`].
    pub chassis_id: u8,
    /// Index into [`TIRES`].
    pub tire_id: u8,
    /// Index into [`GLIDERS`].
    pub glider_id: u8,
}

impl KartBuild {
    /// True when this build drives a custom 3D Yuu avatar behind the wheel.
    pub fn is_yuu(self) -> bool {
        self.driver_id == YUU_DRIVER_ID
    }

    /// Resolve driver spec safely.
    pub fn driver(self) -> &'static DriverSpec {
        if self.driver_id == YUU_DRIVER_ID {
            &YUU_DRIVER
        } else {
            &DRIVERS[self.driver_id as usize % DRIVERS.len()]
        }
    }

    /// Resolve chassis spec safely.
    pub fn chassis(self) -> &'static ChassisSpec {
        &CHASSIS[self.chassis_id as usize % CHASSIS.len()]
    }

    /// Resolve tire spec safely.
    pub fn tires(self) -> &'static TireSpec {
        &TIRES[self.tire_id as usize % TIRES.len()]
    }

    /// Resolve glider spec safely.
    pub fn glider(self) -> &'static GliderSpec {
        &GLIDERS[self.glider_id as usize % GLIDERS.len()]
    }

    /// Compute normalized `0.0..=1.0` physics stats from driver + parts.
    pub fn stats(self) -> KartStats {
        let d = self.driver().stats;
        let c = self.chassis().stats;
        let t = self.tires().stats;
        let g = self.glider().stats;
        let norm = |idx: usize| {
            let raw = d[idx] + c[idx] + t[idx] + g[idx];
            ((raw as f32 - 3.0) / 11.0).clamp(0.15, 1.0)
        };
        KartStats {
            speed: norm(0),
            accel: norm(1),
            weight: norm(2),
            handling: norm(3),
            traction: norm(4),
        }
    }

    /// Deterministic varied build for AI seat `ai_idx`.
    pub fn for_ai(ai_idx: usize) -> Self {
        Self::for_ai_with_driver(((ai_idx + 1) % DRIVERS.len()) as u8, ai_idx)
    }

    /// Deterministic varied vehicle parts paired with an explicit Scraplanders `driver_id`.
    pub fn for_ai_with_driver(driver_id: u8, ai_idx: usize) -> Self {
        Self {
            driver_id: driver_id % (DRIVERS.len() as u8),
            chassis_id: (ai_idx % CHASSIS.len()) as u8,
            tire_id: ((ai_idx / 2) % TIRES.len()) as u8,
            glider_id: (ai_idx % GLIDERS.len()) as u8,
        }
    }
}

/// Real physics performance profile computed from [`KartBuild`].
#[derive(Debug, Clone, Copy)]
pub struct KartStats {
    /// Top speed stat `0..=1`.
    pub speed: f32,
    /// Acceleration stat `0..=1`.
    pub accel: f32,
    /// Collision mass/bump resilience `0..=1`.
    pub weight: f32,
    /// Steering & drift responsiveness `0..=1`.
    pub handling: f32,
    /// Off-road grip retention `0..=1`.
    pub traction: f32,
}

impl Default for KartStats {
    fn default() -> Self {
        // Exact neutral baseline: top_speed_mult=1.0, accel_mult=1.0, handling_mult=1.0, offroad_bonus=0.0, bump_mass=1.0.
        Self { speed: 0.5, accel: 0.4, weight: 0.5, handling: 0.416_666_66, traction: 0.0 }
    }
}

impl KartStats {
    /// Top speed multiplier (`0.93..1.07`).
    pub fn top_speed_mult(self) -> f32 {
        0.93 + 0.14 * self.speed
    }

    /// Acceleration multiplier (`0.88..1.18`).
    pub fn accel_mult(self) -> f32 {
        0.88 + 0.30 * self.accel
    }

    /// Steering turn-rate multiplier (`0.90..1.14`).
    pub fn handling_mult(self) -> f32 {
        0.90 + 0.24 * self.handling
    }

    /// Extra off-road speed retention (`0.0..+0.16`).
    pub fn offroad_bonus(self) -> f32 {
        0.16 * self.traction
    }

    /// Collision push mass (`0.75..1.35`).
    pub fn bump_mass(self) -> f32 {
        0.75 + 0.60 * self.weight
    }
}
