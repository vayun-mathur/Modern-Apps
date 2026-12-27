//! Driver & vehicle builder parts and real physics stat aggregation.
//!
//! 100% original clean-room roster: 8 drivers across Lightweight, Middleweight,
//! and Heavyweight classes, 4 chassis bodies, 4 tire sets, and 3 gliders.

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

/// One selectable driver archetype (8 total).
#[derive(Debug, Clone, Copy)]
pub struct DriverSpec {
    /// Stable integer id `0..8`.
    pub id: u8,
    /// Clean-room driver display name.
    pub name: &'static str,
    /// Weight tier.
    pub weight_class: WeightClass,
    /// Helmet RGB color.
    pub helmet: [f32; 3],
    /// Racing suit RGB color.
    pub suit: [f32; 3],
    /// Base speed/accel/weight/handling/traction points (1..=5).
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
    /// Speed/accel/weight/handling/traction bonus (0..=4).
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
    /// Speed/accel/weight/handling/traction bonus (0..=3).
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
    /// Speed/accel/weight/handling/traction bonus (0..=2).
    pub stats: [u8; 5],
}

/// All 8 original drivers (2 Light, 4 Medium, 2 Heavy).
pub const DRIVERS: [DriverSpec; 8] = [
    DriverSpec {
        id: 0,
        name: "Pip",
        weight_class: WeightClass::Light,
        helmet: [0.22, 0.88, 0.96],
        suit: [0.16, 0.56, 0.78],
        stats: [2, 5, 1, 5, 4],
    },
    DriverSpec {
        id: 1,
        name: "Zara",
        weight_class: WeightClass::Light,
        helmet: [0.98, 0.44, 0.46],
        suit: [0.88, 0.68, 0.16],
        stats: [2, 4, 2, 4, 5],
    },
    DriverSpec {
        id: 2,
        name: "Kai",
        weight_class: WeightClass::Medium,
        helmet: [0.94, 0.22, 0.22],
        suit: [0.20, 0.34, 0.78],
        stats: [3, 3, 3, 3, 3],
    },
    DriverSpec {
        id: 3,
        name: "Nova",
        weight_class: WeightClass::Medium,
        helmet: [0.24, 0.52, 0.96],
        suit: [0.82, 0.86, 0.94],
        stats: [4, 3, 3, 3, 2],
    },
    DriverSpec {
        id: 4,
        name: "Sora",
        weight_class: WeightClass::Medium,
        helmet: [0.18, 0.80, 0.40],
        suit: [0.96, 0.84, 0.20],
        stats: [3, 4, 2, 4, 3],
    },
    DriverSpec {
        id: 5,
        name: "Riku",
        weight_class: WeightClass::Medium,
        helmet: [0.74, 0.32, 0.92],
        suit: [0.22, 0.82, 0.72],
        stats: [3, 3, 3, 4, 3],
    },
    DriverSpec {
        id: 6,
        name: "Titan",
        weight_class: WeightClass::Heavy,
        helmet: [0.96, 0.52, 0.14],
        suit: [0.24, 0.24, 0.28],
        stats: [5, 2, 5, 2, 2],
    },
    DriverSpec {
        id: 7,
        name: "Atlas",
        weight_class: WeightClass::Heavy,
        helmet: [0.86, 0.88, 0.92],
        suit: [0.86, 0.62, 0.14],
        stats: [5, 1, 5, 2, 3],
    },
];

/// Reserved driver id for a player's custom 3D Yuu avatar.
pub const YUU_DRIVER_ID: u8 = 8;

/// Balanced middleweight stats for custom Yuu avatar drivers.
pub const YUU_DRIVER: DriverSpec = DriverSpec {
    id: YUU_DRIVER_ID,
    name: "My Yuu",
    weight_class: WeightClass::Medium,
    helmet: [0.22, 0.48, 0.84],
    suit: [0.22, 0.48, 0.84],
    stats: [3, 4, 3, 4, 3],
};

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
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct KartBuild {
    /// Index into [`DRIVERS`].
    pub driver_id: u8,
    /// Index into [`CHASSIS`].
    pub chassis_id: u8,
    /// Index into [`TIRES`].
    pub tire_id: u8,
    /// Index into [`GLIDERS`].
    pub glider_id: u8,
}

impl Default for KartBuild {
    fn default() -> Self {
        Self { driver_id: 2, chassis_id: 0, tire_id: 0, glider_id: 0 }
    }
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

    /// Compute normalized 0.0..=1.0 physics stats from driver + parts.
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
        Self {
            driver_id: ((ai_idx + 3) % DRIVERS.len()) as u8,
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
    /// Top speed multiplier (0.93 .. 1.07).
    pub fn top_speed_mult(self) -> f32 {
        0.93 + 0.14 * self.speed
    }

    /// Acceleration multiplier (0.88 .. 1.18).
    pub fn accel_mult(self) -> f32 {
        0.88 + 0.30 * self.accel
    }

    /// Steering turn-rate multiplier (0.90 .. 1.14).
    pub fn handling_mult(self) -> f32 {
        0.90 + 0.24 * self.handling
    }

    /// Extra off-road speed retention (0.0 .. +0.16).
    pub fn offroad_bonus(self) -> f32 {
        0.16 * self.traction
    }

    /// Collision push mass (0.75 .. 1.35).
    pub fn bump_mass(self) -> f32 {
        0.75 + 0.60 * self.weight
    }
}
