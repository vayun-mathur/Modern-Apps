//! 16-driver Scraplanders roster (`0..15` original Scraplanders characters + `YUU_DRIVER_ID = 15`).

use crate::build_parts::{DriverSpec, WeightClass};

/// Distinct procedural 3D driver species silhouette rendered behind the wheel.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DriverSpecies {
    /// Raccoon with bandit mask, triangular ears, and trash-lid shield crest.
    Raccoon,
    /// Lab rat with large round ears and mint surgical visor.
    LabRat,
    /// Crow with sharp beak, violet crest, and optic goggles.
    Crow,
    /// Pigeon with beak, bulky cyan headphones, and radio antenna.
    Pigeon,
    /// Opossum with pointed snout and silver mylar cowl.
    Opossum,
    /// Persian cat with white fluffy ears and glowing ice-blue collar.
    PersianCat,
    /// Badger with striped head and iron mechanic goggles.
    Badger,
    /// Red fox with tall pointed ears and crimson-amber scarf.
    RedFox,
    /// Bulldog with wide jowls, cobalt armor, and chrome collar.
    Bulldog,
    /// Squirrel with tufted ears, copper goggles, and curled tail.
    Squirrel,
    /// Barn owl with heart-shaped facial disc and ear tufts.
    BarnOwl,
    /// Tuxedo cat with black/white mask and neon pink racing visor.
    TuxedoCat,
    /// Ferret with sleek snout and glowing green fiber-optic scarf.
    Ferret,
    /// Scrap-Grabber mech with boxy copper head and glowing eye slit.
    ScrapMech,
    /// Armadillo with plated dome crest and neon-black Spire trim.
    Armadillo,
    /// Player's custom 3D Yuu avatar from Games Hub.
    YuuAvatar,
}

const fn d(
    id: u8,
    name: &'static str,
    species: DriverSpecies,
    weight_class: WeightClass,
    accent: [f32; 3],
    secondary: [f32; 3],
    stats: [u8; 5],
) -> DriverSpec {
    DriverSpec { id, name, species, weight_class, accent, secondary, stats }
}

/// All 15 original Scraplanders drivers (5 Light, 5 Medium, 5 Heavy).
pub const DRIVERS: [DriverSpec; 15] = [
    d(
        0,
        "Kado",
        DriverSpecies::Raccoon,
        WeightClass::Medium,
        [0.784, 0.392, 0.196],
        [0.15, 0.65, 0.60],
        [3, 4, 3, 4, 3],
    ),
    d(
        1,
        "Mida",
        DriverSpecies::LabRat,
        WeightClass::Light,
        [0.149, 0.651, 0.604],
        [0.94, 0.96, 0.96],
        [2, 5, 1, 5, 4],
    ),
    d(
        2,
        "Korva",
        DriverSpecies::Crow,
        WeightClass::Light,
        [0.494, 0.341, 0.761],
        [0.95, 0.76, 0.20],
        [3, 4, 2, 5, 3],
    ),
    d(
        3,
        "Pando",
        DriverSpecies::Pigeon,
        WeightClass::Heavy,
        [0.000, 0.675, 0.757],
        [0.78, 0.62, 0.24],
        [5, 2, 4, 2, 3],
    ),
    d(
        4,
        "Vadi",
        DriverSpecies::Opossum,
        WeightClass::Light,
        [0.361, 0.420, 0.753],
        [0.82, 0.85, 0.90],
        [2, 5, 2, 4, 4],
    ),
    d(
        5,
        "Madrin",
        DriverSpecies::PersianCat,
        WeightClass::Medium,
        [0.161, 0.714, 0.965],
        [0.96, 0.97, 0.99],
        [4, 3, 3, 3, 2],
    ),
    d(
        6,
        "Rudo",
        DriverSpecies::Badger,
        WeightClass::Heavy,
        [0.847, 0.541, 0.118],
        [0.36, 0.39, 0.44],
        [5, 2, 5, 2, 2],
    ),
    d(
        7,
        "Tavi",
        DriverSpecies::RedFox,
        WeightClass::Light,
        [0.898, 0.224, 0.208],
        [0.96, 0.68, 0.18],
        [3, 4, 2, 4, 4],
    ),
    d(
        8,
        "Gorda",
        DriverSpecies::Bulldog,
        WeightClass::Heavy,
        [0.118, 0.533, 0.898],
        [0.80, 0.84, 0.88],
        [5, 1, 5, 2, 3],
    ),
    d(
        9,
        "Tiku",
        DriverSpecies::Squirrel,
        WeightClass::Light,
        [0.486, 0.702, 0.259],
        [0.78, 0.44, 0.22],
        [2, 5, 1, 4, 5],
    ),
    d(
        10,
        "Odan",
        DriverSpecies::BarnOwl,
        WeightClass::Medium,
        [0.976, 0.659, 0.145],
        [0.34, 0.38, 0.44],
        [3, 3, 3, 4, 3],
    ),
    d(
        11,
        "Zavi",
        DriverSpecies::TuxedoCat,
        WeightClass::Medium,
        [0.925, 0.251, 0.478],
        [0.12, 0.12, 0.15],
        [4, 3, 2, 4, 2],
    ),
    d(
        12,
        "Niru",
        DriverSpecies::Ferret,
        WeightClass::Medium,
        [0.263, 0.627, 0.278],
        [0.93, 0.95, 0.94],
        [3, 4, 3, 3, 4],
    ),
    d(
        13,
        "Dagan",
        DriverSpecies::ScrapMech,
        WeightClass::Heavy,
        [0.957, 0.3176, 0.118],
        [0.46, 0.50, 0.54],
        [5, 1, 5, 1, 4],
    ),
    d(
        14,
        "Zadro",
        DriverSpecies::Armadillo,
        WeightClass::Heavy,
        [0.000, 0.902, 0.463],
        [0.18, 0.20, 0.22],
        [4, 2, 5, 2, 3],
    ),
];

/// Reserved driver id for a player's custom 3D Yuu avatar (slot 16 in the 4x4 grid).
pub const YUU_DRIVER_ID: u8 = 15;

/// Balanced middleweight stats for custom Yuu avatar drivers.
pub const YUU_DRIVER: DriverSpec = d(
    YUU_DRIVER_ID,
    "My Yuu",
    DriverSpecies::YuuAvatar,
    WeightClass::Medium,
    [0.220, 0.478, 0.839],
    [0.85, 0.91, 0.98],
    [3, 4, 3, 4, 3],
);
