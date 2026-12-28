//! 16-driver Scraplanders roster (`0..15` original Scraplanders characters + `YUU_DRIVER_ID = 15`).

use crate::build_parts::{DriverSpec, WeightClass};

/// Distinct procedural 3D driver species silhouette rendered behind the wheel.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DriverSpecies {
    /// Raccoon with charcoal bandit mask, pointed banded ears, teal scarf, and trash-lid shield.
    Raccoon,
    /// Lab rat with big round pink-lined ears, mint surgical mask, and medical cross visor cap.
    LabRat,
    /// Crow with glossy black-violet crest, long curved golden-black beak, and amber goggles.
    Crow,
    /// Pigeon with iridescent teal-purple neck band, orange beak, and cyan-brass radio headphones.
    Pigeon,
    /// Opossum with cream face, pointed pink-tipped snout, dark ears, and reflective Mylar hood.
    Opossum,
    /// Persian cat with plush white cheek ruffs, flat pink nose, and glowing electric-blue collar.
    PersianCat,
    /// Badger with bold black-and-white vertical facial stripes and heavy iron mechanic goggles.
    Badger,
    /// Red fox with vivid crimson fur, tall black-tipped triangular ears, and fluttering amber scarf.
    RedFox,
    /// Act II Grid Patrol Hound with cobalt armor, metallic snout, chrome ears, and blue visor.
    GridPatrolHound,
    /// Act I Scraplands Copper Critter with segmented bronze carapace, lime eyes, and glowing antennae.
    ScraplandsCritter,
    /// Barn owl with pale white heart-shaped facial disc, large dark eyes, and twin ear tufts.
    BarnOwl,
    /// Act II Grid Pinstripe Runner rodent with pinstriped fedora, thief mask, and magenta neon trim.
    GridPinstripeRunner,
    /// Act II Grid Cleaner Droid with clinical-white dome, emerald-cyan scanner eye, and hover-ring.
    GridCleanerDroid,
    /// Act I Junkyard Scrap Mech with riveted copper head, twin exhaust stacks, and orange visor slit.
    ScrapMech,
    /// Act III Spire Blackout Sentinel with matte-black angular helm, neon-green trims, and shoulder fins.
    SpireSentinel,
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

/// All 15 original Scraplanders drivers (9 named individuals + 6 Act I-III species; 5L/5M/5H).
pub const DRIVERS: [DriverSpec; 15] = [
    d(
        0,
        "Kado",
        DriverSpecies::Raccoon,
        WeightClass::Medium,
        [0.784, 0.392, 0.196],
        [0.149, 0.651, 0.604],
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
        [0.84, 0.88, 0.94],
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
        DriverSpecies::GridPatrolHound,
        WeightClass::Heavy,
        [0.118, 0.533, 0.898],
        [0.80, 0.84, 0.88],
        [5, 1, 5, 2, 3],
    ),
    d(
        9,
        "Tiku",
        DriverSpecies::ScraplandsCritter,
        WeightClass::Light,
        [0.486, 0.780, 0.220],
        [0.78, 0.44, 0.20],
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
        DriverSpecies::GridPinstripeRunner,
        WeightClass::Medium,
        [0.925, 0.251, 0.478],
        [0.14, 0.14, 0.18],
        [4, 3, 2, 4, 2],
    ),
    d(
        12,
        "Niru",
        DriverSpecies::GridCleanerDroid,
        WeightClass::Medium,
        [0.118, 0.784, 0.549],
        [0.95, 0.97, 0.99],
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
        DriverSpecies::SpireSentinel,
        WeightClass::Heavy,
        [0.000, 0.902, 0.463],
        [0.11, 0.12, 0.15],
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
