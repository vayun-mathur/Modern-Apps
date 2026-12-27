//! Crown Cup spline circuits (tracks 12..=15) and 2 dedicated 3D Battle Arenas (16..=17).
//!
//! 100% original clean-room courses: Crystal Cavern, Solar Spire, Frostbite Gorge,
//! Prism Rainbow, plus Neon Courtyard and Sky Stadium arenas.

use crate::track::{
    BoostPad, JumpRamp, PropKind, Track, TrackCoin, TrackExtras, TrackPoint, TrackTheme,
};
use crate::track_catalog::{CircuitSpec, TRACK_COUNT};

/// The four Crown Cup circuits (ids 12..=15).
pub(crate) const CROWN_CIRCUITS: [CircuitSpec; 4] = [
    // 12: Crystal Cavern — glowing sapphire gemstone grotto with mag-track curves
    CircuitSpec {
        id: 12,
        name: "Crystal Cavern",
        half_width: 9.0,
        theme: TrackTheme {
            asphalt: [0.14, 0.17, 0.28],
            asphalt_alt: [0.18, 0.22, 0.35],
            stripe: [0.36, 0.92, 1.00],
            ground_a: [0.10, 0.14, 0.28],
            ground_b: [0.16, 0.12, 0.34],
            curb_a: [0.24, 0.88, 1.00],
            curb_b: [0.64, 0.42, 0.98],
            sky: [0.06, 0.09, 0.20],
            prop_kind: PropKind::Crystal,
            prop_primary: [0.28, 0.86, 1.00],
            prop_secondary: [0.72, 0.36, 1.00],
            rainbow_road: false,
        },
        points: &[
            [102.0, 0.0, -96.0],
            [-14.0, 3.0, -108.0],
            [-126.0, 8.5, -88.0],
            [-178.0, 6.0, -14.0],
            [-132.0, 2.0, 46.0],
            [-162.0, 0.0, 108.0],
            [-74.0, 3.5, 132.0],
            [18.0, 7.0, 92.0],
            [102.0, 5.0, 122.0],
            [174.0, 2.0, 66.0],
            [164.0, 0.0, -48.0],
        ],
        boost_pads: &[(0.12, 0.0, 15.0), (0.34, -2.0, 15.0), (0.60, 2.0, 15.0), (0.86, 0.0, 15.0)],
        box_rows: &[0.18, 0.42, 0.68, 0.88],
        ramps: &[(0.24, 0.0, 11.0, false), (0.54, 0.0, 13.0, true), (0.80, -1.5, 10.0, false)],
        mag_zones: &[(0.28, 0.48, 0.26), (0.70, 0.86, -0.24)],
        hazards: &[(0.40, 0.0, 4.6, 2.1), (0.74, 0.0, 4.6, 1.9)],
    },
    // 13: Solar Spire — golden high-altitude sun temple with massive glider leaps
    CircuitSpec {
        id: 13,
        name: "Solar Spire",
        half_width: 9.0,
        theme: TrackTheme {
            asphalt: [0.36, 0.30, 0.22],
            asphalt_alt: [0.42, 0.35, 0.25],
            stripe: [1.00, 0.86, 0.24],
            ground_a: [0.86, 0.64, 0.26],
            ground_b: [0.74, 0.48, 0.18],
            curb_a: [1.00, 0.72, 0.14],
            curb_b: [0.98, 0.94, 0.82],
            sky: [0.96, 0.72, 0.36],
            prop_kind: PropKind::SolarRing,
            prop_primary: [1.00, 0.78, 0.18],
            prop_secondary: [0.96, 0.40, 0.14],
            rainbow_road: false,
        },
        points: &[
            [108.0, 0.0, -98.0],
            [-8.0, 6.0, -112.0],
            [-122.0, 13.0, -92.0],
            [-182.0, 10.0, -22.0],
            [-148.0, 4.0, 58.0],
            [-74.0, 1.0, 98.0],
            [8.0, 8.0, 52.0],
            [82.0, 12.0, 114.0],
            [164.0, 7.0, 82.0],
            [180.0, 2.0, 4.0],
            [154.0, 0.0, -70.0],
        ],
        boost_pads: &[
            (0.10, 0.0, 15.0),
            (0.30, 1.5, 15.0),
            (0.56, 0.0, 15.0),
            (0.78, -1.5, 15.0),
            (0.92, 0.0, 15.0),
        ],
        box_rows: &[0.16, 0.40, 0.66, 0.86],
        ramps: &[(0.22, 0.0, 13.0, true), (0.64, 0.0, 13.0, true), (0.84, 0.0, 11.0, false)],
        mag_zones: &[(0.34, 0.54, 0.25)],
        hazards: &[(0.46, 0.0, 4.8, 2.0), (0.76, 0.0, 4.5, 2.2)],
    },
    // 14: Frostbite Gorge — aurora-lit glacier canyon with ice crystals & twin gliders
    CircuitSpec {
        id: 14,
        name: "Frostbite Gorge",
        half_width: 8.8,
        theme: TrackTheme {
            asphalt: [0.54, 0.72, 0.88],
            asphalt_alt: [0.62, 0.80, 0.94],
            stripe: [0.96, 0.98, 1.00],
            ground_a: [0.76, 0.90, 0.98],
            ground_b: [0.36, 0.62, 0.84],
            curb_a: [0.16, 0.78, 0.94],
            curb_b: [0.96, 0.99, 1.00],
            sky: [0.20, 0.42, 0.68],
            prop_kind: PropKind::SnowPine,
            prop_primary: [0.22, 0.68, 0.84],
            prop_secondary: [0.94, 0.98, 1.00],
            rainbow_road: false,
        },
        points: &[
            [100.0, 0.0, -96.0],
            [-14.0, 4.0, -108.0],
            [-128.0, 11.0, -90.0],
            [-180.0, 8.0, -24.0],
            [-130.0, 3.0, 34.0],
            [-166.0, 0.5, 102.0],
            [-78.0, 2.0, 134.0],
            [14.0, 6.0, 90.0],
            [96.0, 9.5, 124.0],
            [174.0, 5.0, 68.0],
            [164.0, 0.5, -46.0],
        ],
        boost_pads: &[(0.14, 0.0, 15.0), (0.38, -2.0, 15.0), (0.62, 2.0, 15.0), (0.88, 0.0, 15.0)],
        box_rows: &[0.18, 0.44, 0.68, 0.88],
        ramps: &[(0.28, 0.0, 13.0, true), (0.56, 0.0, 11.0, false), (0.76, 0.0, 13.0, true)],
        mag_zones: &[(0.32, 0.50, 0.26), (0.64, 0.74, -0.22)],
        hazards: &[(0.44, 0.0, 4.5, 2.1), (0.84, 0.0, 4.4, 2.3)],
    },
    // 15: Prism Rainbow — flagship Crown Cup finale with iridescent road & full mechanics
    CircuitSpec {
        id: 15,
        name: "Prism Rainbow",
        half_width: 9.0,
        theme: TrackTheme {
            asphalt: [0.22, 0.16, 0.36],
            asphalt_alt: [0.28, 0.20, 0.44],
            stripe: [1.00, 0.96, 0.42],
            ground_a: [0.06, 0.04, 0.16],
            ground_b: [0.12, 0.06, 0.26],
            curb_a: [1.00, 0.34, 0.76],
            curb_b: [0.22, 0.94, 1.00],
            sky: [0.04, 0.03, 0.14],
            prop_kind: PropKind::PrismArch,
            prop_primary: [0.98, 0.36, 0.82],
            prop_secondary: [0.20, 0.96, 0.98],
            rainbow_road: true,
        },
        points: &[
            [112.0, 0.0, -100.0],
            [-10.0, 5.5, -118.0],
            [-132.0, 12.0, -98.0],
            [-188.0, 9.0, -28.0],
            [-134.0, 4.0, 32.0],
            [-174.0, 1.0, 106.0],
            [-86.0, 0.0, 142.0],
            [10.0, 6.5, 92.0],
            [96.0, 11.5, 134.0],
            [182.0, 7.0, 76.0],
            [150.0, 3.0, 6.0],
            [182.0, 0.0, -72.0],
        ],
        boost_pads: &[
            (0.08, 0.0, 16.0),
            (0.24, -2.0, 16.0),
            (0.42, 2.0, 16.0),
            (0.58, 0.0, 16.0),
            (0.76, -1.5, 16.0),
            (0.92, 0.0, 16.0),
        ],
        box_rows: &[0.15, 0.34, 0.54, 0.72, 0.88],
        ramps: &[
            (0.18, 0.0, 12.0, false),
            (0.46, 0.0, 14.0, true),
            (0.68, 0.0, 12.0, false),
            (0.84, 0.0, 14.0, true),
        ],
        mag_zones: &[(0.22, 0.42, 0.28), (0.58, 0.78, -0.28)],
        hazards: &[(0.32, 0.0, 4.8, 2.3), (0.64, 0.0, 4.8, 2.4), (0.88, 0.0, 4.5, 2.2)],
    },
];

/// Build one of the 2 dedicated 3D Battle Arenas (`0 = Neon Courtyard`, `1 = Sky Stadium`).
pub(crate) fn build_arena(arena_idx: usize) -> Track {
    let is_sky = arena_idx % 2 == 1;
    let id = TRACK_COUNT + (arena_idx % 2);
    let name = if is_sky { "Sky Stadium" } else { "Neon Courtyard" };
    let arena_radius = if is_sky { 88.0 } else { 82.0 };
    let theme = if is_sky {
        TrackTheme {
            asphalt: [0.74, 0.78, 0.84],
            asphalt_alt: [0.80, 0.84, 0.90],
            stripe: [0.98, 0.78, 0.18],
            ground_a: [0.58, 0.80, 0.98],
            ground_b: [0.76, 0.89, 0.99],
            curb_a: [0.98, 0.74, 0.16],
            curb_b: [0.96, 0.98, 1.00],
            sky: [0.54, 0.80, 0.98],
            prop_kind: PropKind::SolarRing,
            prop_primary: [0.98, 0.80, 0.24],
            prop_secondary: [0.32, 0.76, 0.98],
            rainbow_road: false,
        }
    } else {
        TrackTheme {
            asphalt: [0.11, 0.12, 0.20],
            asphalt_alt: [0.15, 0.16, 0.26],
            stripe: [0.14, 0.96, 0.98],
            ground_a: [0.07, 0.06, 0.16],
            ground_b: [0.14, 0.08, 0.24],
            curb_a: [0.12, 0.94, 0.96],
            curb_b: [0.98, 0.20, 0.78],
            sky: [0.07, 0.06, 0.18],
            prop_kind: PropKind::NeonPylon,
            prop_primary: [0.12, 0.94, 0.98],
            prop_secondary: [0.98, 0.22, 0.78],
            rainbow_road: false,
        }
    };

    // Perimeter reference ring so shared helpers (`point_at`, item boxes, ramps) work seamlessly.
    let ring_r = arena_radius * 0.62;
    let ring_len = 2.0 * std::f32::consts::PI * ring_r;
    let n = 128usize;
    let mut samples = Vec::with_capacity(n);
    for k in 0..n {
        let theta = 2.0 * std::f32::consts::PI * (k as f32 / n as f32);
        let (sin, cos) = theta.sin_cos();
        let (tx, tz) = (-sin, cos);
        samples.push(TrackPoint {
            x: ring_r * cos,
            y: 0.0,
            z: ring_r * sin,
            tx,
            ty: 0.0,
            tz,
            nx: -tz,
            nz: tx,
        });
    }

    let boost_pads = (0..4)
        .map(|q| BoostPad {
            track_s: ring_len * (q as f32 * 0.25 + 0.125),
            lane: 0.0,
            length: 12.0,
            width: 5.0,
        })
        .collect();
    let ramps = (0..4)
        .map(|q| JumpRamp {
            track_s: ring_len * (q as f32 * 0.25),
            lane: 0.0,
            length: 10.0,
            width: 6.0,
            height: 2.0,
            is_glider: is_sky && q % 2 == 0,
        })
        .collect();
    let box_rows = vec![0.0, ring_len * 0.25, ring_len * 0.50, ring_len * 0.75];

    // Dense arena coin grid (inner ring + outer ring = 32 coins).
    let mut coins = Vec::with_capacity(32);
    for (ring_idx, &r) in [arena_radius * 0.30, arena_radius * 0.68].iter().enumerate() {
        let count = if ring_idx == 0 { 12 } else { 20 };
        for i in 0..count {
            let a = 2.0 * std::f32::consts::PI * (i as f32 / count as f32);
            coins.push(TrackCoin {
                x: r * a.cos(),
                y: 0.0,
                z: r * a.sin(),
                track_s: 0.0,
                lane: 0.0,
            });
        }
    }

    Track::new_spline(
        id,
        name,
        ring_len,
        arena_radius,
        theme,
        boost_pads,
        box_rows,
        samples,
        [-arena_radius, arena_radius, -arena_radius, arena_radius],
        TrackExtras {
            ramps,
            mag_zones: Vec::new(),
            coin_spawns: coins,
            hazard_specs: Vec::new(),
            mirrored: false,
            is_arena: true,
            arena_radius,
        },
    )
}
