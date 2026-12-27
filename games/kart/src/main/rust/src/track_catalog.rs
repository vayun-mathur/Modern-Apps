//! Track catalog: 16 distinct 3D circuits across 4 cups + 2 Battle Arenas.
//!
//! Track 0 (Sunset Oval) preserves the analytical oval while tracks 1..15 use
//! periodic Catmull-Rom 3D splines resampled to uniform arc length, and ids
//! 16..17 are open 3D Battle Arenas (Neon Courtyard, Sky Stadium).
//! Mirror 150cc flips horizontal geometry (`x -> -x`) and lateral offsets cleanly.

use crate::track::{
    BoostPad, JumpRamp, MagZone, MovingHazardSpec, PropKind, Track, TrackCoin, TrackExtras,
    TrackPoint, TrackTheme, HALF_WIDTH, RADIUS, STRAIGHT,
};
use crate::track_catalog_crown::{build_arena, CROWN_CIRCUITS};
use crate::track_catalog_early::EARLY_CIRCUITS;
use crate::track_catalog_star::STAR_CIRCUITS;

/// Number of playable circuit tracks across all 4 cups (4 × 4).
pub const TRACK_COUNT: usize = 16;
/// Number of dedicated Battle Arenas (`16 = Neon Courtyard`, `17 = Sky Stadium`).
pub const ARENA_COUNT: usize = 2;
/// Total playable courses (16 circuits + 2 Battle Arenas).
pub const TOTAL_COURSE_COUNT: usize = TRACK_COUNT + ARENA_COUNT;

const SPLINE_SAMPLES: usize = 256;
const MEASURE_SUBSTEPS: usize = 24;

/// Static blueprint for one spline-based circuit.
pub(crate) struct CircuitSpec {
    pub id: usize,
    pub name: &'static str,
    pub half_width: f32,
    pub theme: TrackTheme,
    /// Closed loop of 3D control points `(x, y, z)` in metres.
    pub points: &'static [[f32; 3]],
    /// Boost pads as `(lap_fraction, lane_offset, length)`.
    pub boost_pads: &'static [(f32, f32, f32)],
    /// Item-box rows as lap fractions `0.0..1.0`.
    pub box_rows: &'static [f32],
    /// Ramps as `(lap_fraction, lane_offset, length, is_glider)`.
    pub ramps: &'static [(f32, f32, f32, bool)],
    /// Banked mag-track segments as `(start_frac, end_frac, bank_rad)`.
    pub mag_zones: &'static [(f32, f32, f32)],
    /// Moving hazards as `(lap_frac, base_lane, amp, freq)`.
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
    let star_idx = id - 1 - EARLY_CIRCUITS.len();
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

/// Populate collectible spinning coin arcs along a circuit centerline.
pub(crate) fn generate_circuit_coins(
    length: f32,
    sample_fn: impl Fn(f32) -> TrackPoint,
    mirrored: bool,
) -> Vec<TrackCoin> {
    let mut coins = Vec::new();
    let sign = lane_sign(mirrored);
    let clusters = [(0.08, -2.5), (0.24, 2.5), (0.41, 0.0), (0.58, -2.2), (0.75, 2.2), (0.90, 0.0)];
    for &(base_frac, lane_raw) in &clusters {
        let lane = lane_raw * sign;
        for k in 0..4 {
            let s = (base_frac * length + k as f32 * 5.0).rem_euclid(length);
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
    coins
}

/// Track 0: Sunset Oval — analytical rounded rectangle, classic fast flow.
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
        BoostPad { track_s: 110.0, lane: 0.0, length: 14.0, width: 4.5 },
        BoostPad { track_s: length * 0.60, lane: 0.0, length: 14.0, width: 4.5 },
    ];
    let ramps = vec![
        JumpRamp {
            track_s: length * 0.15,
            lane: -2.0 * sign,
            length: 10.0,
            width: 5.5,
            height: 1.8,
            is_glider: false,
        },
        JumpRamp {
            track_s: length * 0.66,
            lane: 0.0,
            length: 12.0,
            width: 6.5,
            height: 2.2,
            is_glider: true,
        },
    ];
    let mag_zones =
        vec![MagZone { start_s: length * 0.27, end_s: length * 0.46, bank_angle: 0.18 * sign }];
    let box_rows = vec![length * 0.18, length * 0.50, length * 0.82];
    let coins = generate_circuit_coins(
        length,
        |s| {
            let p = crate::track::point_at(s);
            if mirrored {
                crate::track::mirror_point(p)
            } else {
                p
            }
        },
        mirrored,
    );
    let min_x = -(STRAIGHT / 2.0 + RADIUS);
    let max_x = STRAIGHT / 2.0 + RADIUS;
    Track::new_oval(
        0,
        "Sunset Oval",
        length,
        HALF_WIDTH,
        theme,
        boost_pads,
        box_rows,
        [min_x, max_x, -RADIUS, RADIUS],
        TrackExtras {
            ramps,
            mag_zones,
            coin_spawns: coins,
            hazard_specs: Vec::new(),
            mirrored,
            is_arena: false,
            arena_radius: 0.0,
        },
    )
}

fn catmull_rom(pts: &[[f32; 3]], i: usize, t: f32) -> [f32; 3] {
    let n = pts.len();
    let p0 = pts[(i + n - 1) % n];
    let p1 = pts[i % n];
    let p2 = pts[(i + 1) % n];
    let p3 = pts[(i + 2) % n];
    let t2 = t * t;
    let t3 = t2 * t;
    let mut out = [0.0; 3];
    for c in 0..3 {
        out[c] = 0.5
            * ((2.0 * p1[c])
                + (-p0[c] + p2[c]) * t
                + (2.0 * p0[c] - 5.0 * p1[c] + 4.0 * p2[c] - p3[c]) * t2
                + (-p0[c] + 3.0 * p1[c] - 3.0 * p2[c] + p3[c]) * t3);
    }
    out
}

pub(crate) fn build_spline_track(spec: &CircuitSpec, mirrored: bool) -> Track {
    let sign = lane_sign(mirrored);
    let mir_pts: Vec<[f32; 3]> = spec.points.iter().map(|&[x, y, z]| [x * sign, y, z]).collect();
    let n = mir_pts.len();
    let total_raw = n * MEASURE_SUBSTEPS;
    let mut raw_pts = Vec::with_capacity(total_raw + 1);
    let mut cum_len = Vec::with_capacity(total_raw + 1);
    cum_len.push(0.0f32);
    let mut dist = 0.0f32;
    for seg in 0..n {
        for sub in 0..MEASURE_SUBSTEPS {
            let t = sub as f32 / MEASURE_SUBSTEPS as f32;
            let p = catmull_rom(&mir_pts, seg, t);
            if let Some(prev) = raw_pts.last() {
                dist += dist3(*prev, p);
                cum_len.push(dist);
            }
            raw_pts.push(p);
        }
    }
    let close = raw_pts[0];
    dist += dist3(*raw_pts.last().unwrap(), close);
    raw_pts.push(close);
    cum_len.push(dist);
    let length = dist;

    let mut pos = Vec::with_capacity(SPLINE_SAMPLES);
    let mut cursor = 0usize;
    for k in 0..SPLINE_SAMPLES {
        let target = length * (k as f32 / SPLINE_SAMPLES as f32);
        while cursor + 1 < cum_len.len() && cum_len[cursor + 1] < target {
            cursor += 1;
        }
        let s0 = cum_len[cursor];
        let s1 = cum_len[(cursor + 1).min(cum_len.len() - 1)];
        let f =
            if (s1 - s0).abs() > 1e-6 { ((target - s0) / (s1 - s0)).clamp(0.0, 1.0) } else { 0.0 };
        let a = raw_pts[cursor];
        let b = raw_pts[(cursor + 1).min(raw_pts.len() - 1)];
        pos.push([a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f]);
    }

    let mut samples = Vec::with_capacity(SPLINE_SAMPLES);
    let (mut min_x, mut max_x) = (f32::INFINITY, f32::NEG_INFINITY);
    let (mut min_z, mut max_z) = (f32::INFINITY, f32::NEG_INFINITY);
    for k in 0..SPLINE_SAMPLES {
        let prev = pos[(k + SPLINE_SAMPLES - 1) % SPLINE_SAMPLES];
        let curr = pos[k];
        let next = pos[(k + 1) % SPLINE_SAMPLES];
        let (dx, dy, dz) = (next[0] - prev[0], next[1] - prev[1], next[2] - prev[2]);
        let hlen = dx.hypot(dz).max(1e-5);
        let (tx, tz) = (dx / hlen, dz / hlen);
        min_x = min_x.min(curr[0]);
        max_x = max_x.max(curr[0]);
        min_z = min_z.min(curr[2]);
        max_z = max_z.max(curr[2]);
        samples.push(TrackPoint {
            x: curr[0],
            y: curr[1],
            z: curr[2],
            tx,
            ty: dy / hlen,
            tz,
            nx: -tz,
            nz: tx,
        });
    }

    let boost_pads = spec
        .boost_pads
        .iter()
        .map(|&(frac, lane, pad_len)| BoostPad {
            track_s: (frac * length).rem_euclid(length),
            lane: lane * sign,
            length: pad_len,
            width: 4.5,
        })
        .collect();
    let ramps = spec
        .ramps
        .iter()
        .map(|&(frac, lane, rlen, is_glider)| JumpRamp {
            track_s: (frac * length).rem_euclid(length),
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
            start_s: (a * length).rem_euclid(length),
            end_s: (b * length).rem_euclid(length),
            bank_angle: bank * sign,
        })
        .collect();
    let hazard_specs = spec
        .hazards
        .iter()
        .enumerate()
        .map(|(idx, &(frac, base_lane, amp, freq))| MovingHazardSpec {
            track_s: (frac * length).rem_euclid(length),
            base_lane: base_lane * sign,
            amp,
            freq,
            phase: idx as f32 * 1.4,
            radius: 1.9,
        })
        .collect();
    let box_rows = spec.box_rows.iter().map(|&f| (f * length).rem_euclid(length)).collect();
    let coins = generate_circuit_coins(
        length,
        |s| {
            let u = s.rem_euclid(length) / length * samples.len() as f32;
            samples[(u.floor() as usize) % samples.len()]
        },
        mirrored,
    );
    Track::new_spline(
        spec.id,
        spec.name,
        length,
        spec.half_width,
        spec.theme,
        boost_pads,
        box_rows,
        samples,
        [min_x, max_x, min_z, max_z],
        TrackExtras {
            ramps,
            mag_zones,
            coin_spawns: coins,
            hazard_specs,
            mirrored,
            is_arena: false,
            arena_radius: 0.0,
        },
    )
}

fn dist3(a: [f32; 3], b: [f32; 3]) -> f32 {
    let (dx, dy, dz) = (b[0] - a[0], b[1] - a[1], b[2] - a[2]);
    (dx * dx + dy * dy + dz * dz).sqrt()
}
