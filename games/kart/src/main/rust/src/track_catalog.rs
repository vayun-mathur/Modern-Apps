//! Track catalog: 16 distinct 3D courses across 4 cups (mixing looping circuits,
//! lap-evolving circuits, branching split paths, and zero-overlap 3-part sequential
//! point-to-point tracks) plus 2 Battle Arenas.

use crate::track::{
    BoostPad, JumpRamp, LapVariant, MagZone, MovingHazardSpec, PropKind, SectionBiome, SplitBranch,
    Track, TrackCoin, TrackExtras, TrackPoint, TrackTheme, TrackTopology, HALF_WIDTH, RADIUS,
    STRAIGHT,
};
use crate::track_catalog_arenas::build_arena;
use crate::track_catalog_crown::CROWN_CIRCUITS;
use crate::track_catalog_early::EARLY_CIRCUITS;
use crate::track_catalog_flower::FLOWER_CIRCUITS;
use crate::track_catalog_star::STAR_CIRCUITS;
use crate::track_sections::{sample_closed_spline, sample_open_spline};
use crate::track_splits::SplitBranchSpec;

/// Number of playable tracks across all 4 cups (4 × 4).
pub const TRACK_COUNT: usize = 16;
/// Number of dedicated Battle Arenas (`16 = Neon Courtyard`, `17 = Sky Stadium`).
pub const ARENA_COUNT: usize = 2;
/// Total playable courses (16 tracks + 2 Battle Arenas).
pub const TOTAL_COURSE_COUNT: usize = TRACK_COUNT + ARENA_COUNT;

/// Static blueprint for one spline-based circuit or point-to-point course.
pub(crate) struct CircuitSpec {
    pub id: usize,
    pub name: &'static str,
    pub half_width: f32,
    pub topology: TrackTopology,
    pub theme: TrackTheme,
    /// Optional 3-section biome overrides for [`TrackTopology::PointToPoint`] courses.
    pub section_biomes: Option<[SectionBiome; 3]>,
    /// Dynamic lap-by-lap route evolution flags (for circuits).
    pub lap_variant: LapVariant,
    /// Control points `(x, y, z)` in metres (closed loop or open sequential spline).
    pub points: &'static [[f32; 3]],
    /// Parallel drivable split branches along the spline.
    pub splits: &'static [SplitBranchSpec],
    /// Boost pads as `(fraction, lane_offset, length, lap_mask)`.
    pub boost_pads: &'static [(f32, f32, f32, u8)],
    /// Item-box rows as spline fractions `0.0..1.0`.
    pub box_rows: &'static [f32],
    /// Ramps as `(fraction, lane_offset, length, is_glider)`.
    pub ramps: &'static [(f32, f32, f32, bool)],
    /// Banked mag-track segments as `(start_frac, end_frac, bank_rad)`.
    pub mag_zones: &'static [(f32, f32, f32)],
    /// Moving hazards as `(frac, base_lane, amp, freq)`.
    pub hazards: &'static [(f32, f32, f32, f32)],
}

/// Build the course for `track_id` (`0..TOTAL_COURSE_COUNT`), optionally mirrored.
pub fn build_track(track_id: usize, mirrored: bool) -> Track {
    let id = track_id % TOTAL_COURSE_COUNT;
    if id >= TRACK_COUNT {
        return build_arena(id - TRACK_COUNT);
    }
    if id == 0 {
        return build_sunset_oval(mirrored);
    }
    if id <= EARLY_CIRCUITS.len() {
        return build_spline_track(&EARLY_CIRCUITS[id - 1], mirrored);
    }
    let flower_idx = id - 1 - EARLY_CIRCUITS.len();
    if flower_idx < FLOWER_CIRCUITS.len() {
        return build_spline_track(&FLOWER_CIRCUITS[flower_idx], mirrored);
    }
    let star_idx = flower_idx - FLOWER_CIRCUITS.len();
    if star_idx < STAR_CIRCUITS.len() {
        return build_spline_track(&STAR_CIRCUITS[star_idx], mirrored);
    }
    build_spline_track(&CROWN_CIRCUITS[star_idx - STAR_CIRCUITS.len()], mirrored)
}

fn lane_sign(mirrored: bool) -> f32 {
    if mirrored {
        -1.0
    } else {
        1.0
    }
}

/// Populate collectible spinning coin arcs along a track centerline and any coin-bearing split branches.
pub(crate) fn generate_circuit_coins(
    length: f32,
    topology: TrackTopology,
    splits: &[SplitBranch],
    sample_fn: impl Fn(f32) -> TrackPoint,
    mirrored: bool,
) -> Vec<TrackCoin> {
    let mut coins = Vec::new();
    let sign = lane_sign(mirrored);
    let clusters: &[(f32, f32)] = match topology {
        TrackTopology::Circuit => {
            &[(0.08, -2.5), (0.24, 2.5), (0.41, 0.0), (0.58, -2.2), (0.75, 2.2), (0.90, 0.0)]
        }
        TrackTopology::PointToPoint => &[
            (0.06, -2.4),
            (0.16, 2.4),
            (0.27, 0.0),
            (0.39, -2.2),
            (0.51, 2.2),
            (0.62, 0.0),
            (0.73, -2.4),
            (0.84, 2.4),
            (0.93, 0.0),
        ],
    };
    for &(base_frac, lane_raw) in clusters {
        let lane = lane_raw * sign;
        for k in 0..4 {
            let raw_s = base_frac * length + k as f32 * 6.5;
            let s = match topology {
                TrackTopology::Circuit => raw_s.rem_euclid(length),
                TrackTopology::PointToPoint => raw_s.clamp(12.0, (length - 20.0).max(12.0)),
            };
            let p = sample_fn(s);
            coins.push(TrackCoin {
                x: p.x + p.nx * lane,
                y: p.y,
                z: p.z + p.nz * lane,
                track_s: s,
                lane,
            });
        }
    }
    // Bonus coin lines along every split branch marked `has_coins`.
    for branch in splits {
        if !branch.has_coins {
            continue;
        }
        let span = branch.end_s - branch.start_s;
        for k in 0..4 {
            let u = 0.28 + k as f32 * 0.14;
            let s = branch.start_s + span * u;
            let p = sample_fn(s);
            let bs = branch.sample_with_point(&p, u);
            coins.push(TrackCoin { x: bs.x, y: bs.y, z: bs.z, track_s: s, lane: bs.center_lat });
        }
    }
    coins
}

/// Expand 2D minimap bounds `[min_x, max_x, min_z, max_z]` to include every [`SplitBranch`].
fn expand_bounds_with_splits(
    mut bounds: [f32; 4],
    splits: &[SplitBranch],
    sample_fn: impl Fn(f32) -> TrackPoint,
) -> [f32; 4] {
    for b in splits {
        let span = b.end_s - b.start_s;
        for step in 0..=16 {
            let u = step as f32 / 16.0;
            let s = b.start_s + span * u;
            let p = sample_fn(s);
            let bs = b.sample_with_point(&p, u);
            bounds[0] = bounds[0].min(bs.x);
            bounds[1] = bounds[1].max(bs.x);
            bounds[2] = bounds[2].min(bs.z);
            bounds[3] = bounds[3].max(bs.z);
        }
    }
    bounds
}

/// Track 0: Sunset Oval — analytical rounded rectangle (~1,840 m/lap), Lap-Evolving with
/// a Lap 2/3 inner boost bypass on the back straight and Lap-3 Overdrive pads.
fn build_sunset_oval(mirrored: bool) -> Track {
    let length = 2.0 * STRAIGHT + 2.0 * std::f32::consts::PI * RADIUS;
    let sign = lane_sign(mirrored);
    let theme = TrackTheme {
        asphalt: [0.22, 0.23, 0.25],
        asphalt_alt: [0.25, 0.26, 0.28],
        stripe: [0.95, 0.85, 0.30],
        ground_a: [0.24, 0.55, 0.25],
        ground_b: [0.19, 0.47, 0.21],
        curb_a: [0.80, 0.16, 0.16],
        curb_b: [0.92, 0.92, 0.92],
        sky: [0.45, 0.68, 0.94],
        prop_kind: PropKind::Pine,
        prop_primary: [0.14, 0.44, 0.18],
        prop_secondary: [0.42, 0.28, 0.16],
        rainbow_road: false,
    };
    let boost_pads = vec![
        BoostPad { track_s: 210.0, lane: 0.0, length: 16.0, width: 4.5, lap_mask: 0b111 },
        BoostPad { track_s: length * 0.58, lane: 0.0, length: 16.0, width: 4.5, lap_mask: 0b111 },
        BoostPad { track_s: length * 0.86, lane: 0.0, length: 16.0, width: 4.5, lap_mask: 0b111 },
        // Lap-3 Overdrive pads ignite on the Final Lap!
        BoostPad {
            track_s: length * 0.08,
            lane: -2.0 * sign,
            length: 18.0,
            width: 5.0,
            lap_mask: 0b100,
        },
        BoostPad {
            track_s: length * 0.38,
            lane: 2.0 * sign,
            length: 18.0,
            width: 5.0,
            lap_mask: 0b100,
        },
    ];
    let splits = vec![SplitBranch {
        start_s: length * 0.53,
        end_s: length * 0.72,
        lateral_offset: -26.0 * sign,
        elev_offset: 3.5,
        width: 13.0,
        has_boost: true,
        has_coins: true,
        lap_mask: 0b110, // Energy gate opens on Lap 2 & Lap 3!
    }];
    let ramps = vec![
        JumpRamp {
            track_s: length * 0.16,
            lane: -2.0 * sign,
            length: 11.0,
            width: 5.5,
            height: 1.8,
            is_glider: false,
        },
        JumpRamp {
            track_s: length * 0.67,
            lane: 0.0,
            length: 13.0,
            width: 6.5,
            height: 2.3,
            is_glider: true,
        },
    ];
    let mag_zones =
        vec![MagZone { start_s: length * 0.27, end_s: length * 0.46, bank_angle: 0.18 * sign }];
    let box_rows = vec![length * 0.18, length * 0.48, length * 0.78];
    let sample_oval = |s: f32| {
        let p = crate::track::point_at(s);
        if mirrored {
            crate::track::mirror_point(p)
        } else {
            p
        }
    };
    let coins =
        generate_circuit_coins(length, TrackTopology::Circuit, &splits, sample_oval, mirrored);
    let min_x = -(STRAIGHT / 2.0 + RADIUS);
    let max_x = STRAIGHT / 2.0 + RADIUS;
    let bounds = expand_bounds_with_splits([min_x, max_x, -RADIUS, RADIUS], &splits, sample_oval);
    Track::new_oval(
        0,
        "Sunset Oval",
        length,
        HALF_WIDTH,
        theme,
        boost_pads,
        box_rows,
        bounds,
        TrackExtras {
            topology: TrackTopology::Circuit,
            section_biomes: None,
            splits,
            lap_variant: LapVariant {
                evolving: true,
                lap3_overdrive: true,
                lap3_hazard_surge: false,
            },
            ramps,
            mag_zones,
            zones: crate::track_zones::build_zones_for_track(0, length, mirrored),
            coin_spawns: coins,
            hazard_specs: Vec::new(),
            mirrored,
            is_arena: false,
            arena_radius: 0.0,
        },
    )
}

pub(crate) fn build_spline_track(spec: &CircuitSpec, mirrored: bool) -> Track {
    let sign = lane_sign(mirrored);
    let mir_pts: Vec<[f32; 3]> = spec.points.iter().map(|&[x, y, z]| [x * sign, y, z]).collect();
    let (length, samples, raw_bounds) = match spec.topology {
        TrackTopology::Circuit => sample_closed_spline(&mir_pts),
        TrackTopology::PointToPoint => sample_open_spline(&mir_pts),
    };

    let norm_s = |frac: f32| match spec.topology {
        TrackTopology::Circuit => (frac * length).rem_euclid(length),
        TrackTopology::PointToPoint => (frac * length).clamp(0.0, length),
    };

    let splits: Vec<SplitBranch> = spec
        .splits
        .iter()
        .map(|s| SplitBranch {
            start_s: norm_s(s.start_frac),
            end_s: norm_s(s.end_frac),
            lateral_offset: s.lateral_offset * sign,
            elev_offset: s.elev_offset,
            width: s.width,
            has_boost: s.has_boost,
            has_coins: s.has_coins,
            lap_mask: s.lap_mask,
        })
        .collect();

    let boost_pads = spec
        .boost_pads
        .iter()
        .map(|&(frac, lane, pad_len, lap_mask)| BoostPad {
            track_s: norm_s(frac),
            lane: lane * sign,
            length: pad_len,
            width: 4.5,
            lap_mask,
        })
        .collect();
    let ramps = spec
        .ramps
        .iter()
        .map(|&(frac, lane, rlen, is_glider)| JumpRamp {
            track_s: norm_s(frac),
            lane: lane * sign,
            length: rlen,
            width: if is_glider { 7.0 } else { 5.5 },
            height: if is_glider { 2.3 } else { 1.8 },
            is_glider,
        })
        .collect();
    let mag_zones = spec
        .mag_zones
        .iter()
        .map(|&(a, b, bank)| MagZone {
            start_s: norm_s(a),
            end_s: norm_s(b),
            bank_angle: bank * sign,
        })
        .collect();
    let hazard_specs = spec
        .hazards
        .iter()
        .enumerate()
        .map(|(idx, &(frac, base_lane, amp, freq))| MovingHazardSpec {
            track_s: norm_s(frac),
            base_lane: base_lane * sign,
            amp,
            freq,
            phase: idx as f32 * 1.4,
            radius: 1.9,
        })
        .collect();
    let box_rows = spec.box_rows.iter().map(|&f| norm_s(f)).collect();

    let sample_at = |s: f32| -> TrackPoint {
        let n = samples.len();
        match spec.topology {
            TrackTopology::Circuit => {
                let u = s.rem_euclid(length) / length * n as f32;
                samples[(u.floor() as usize) % n]
            }
            TrackTopology::PointToPoint => {
                let u = (s.clamp(0.0, length) / length.max(1e-4)) * (n - 1) as f32;
                samples[(u.round() as usize).min(n - 1)]
            }
        }
    };

    let coins = generate_circuit_coins(length, spec.topology, &splits, sample_at, mirrored);
    let bounds = expand_bounds_with_splits(raw_bounds, &splits, sample_at);

    Track::new_spline(
        spec.id,
        spec.name,
        length,
        spec.half_width,
        spec.theme,
        boost_pads,
        box_rows,
        samples,
        bounds,
        TrackExtras {
            topology: spec.topology,
            section_biomes: spec.section_biomes,
            splits,
            lap_variant: spec.lap_variant,
            ramps,
            mag_zones,
            zones: crate::track_zones::build_zones_for_track(spec.id, length, mirrored),
            coin_spawns: coins,
            hazard_specs,
            mirrored,
            is_arena: false,
            arena_radius: 0.0,
        },
    )
}
