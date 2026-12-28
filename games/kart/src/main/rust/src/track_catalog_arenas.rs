//! Two dedicated 3D Battle Arenas (course ids 16 = Neon Courtyard, 17 = Sky Stadium).

use crate::track::{
    BoostPad, JumpRamp, LapVariant, PropKind, Track, TrackCoin, TrackExtras, TrackPoint,
    TrackTheme, TrackTopology,
};
use crate::track_catalog::TRACK_COUNT;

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
            lap_mask: 0b111,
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
            topology: TrackTopology::Circuit,
            section_biomes: None,
            splits: Vec::new(),
            lap_variant: LapVariant::default(),
            ramps,
            mag_zones: Vec::new(),
            zones: crate::track::TrackZoneSet::default(),
            coin_spawns: coins,
            hazard_specs: Vec::new(),
            mirrored: false,
            is_arena: true,
            arena_radius,
        },
    )
}
