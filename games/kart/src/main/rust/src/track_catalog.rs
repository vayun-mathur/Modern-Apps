//! Track catalog: 12 distinct 3D circuits across 3 cups (4 per cup).
//!
//! Track 0 (Sunset Oval) preserves the classic analytical oval while tracks
//! 1..11 use periodic Catmull-Rom 3D splines resampled to uniform arc length.
//! Every circuit carries its own visual palette, sky/fog color, trackside prop
//! style, boost pads, and item-box rows.

use crate::track::{
    BoostPad, PropKind, Track, TrackPoint, TrackTheme, HALF_WIDTH, RADIUS, STRAIGHT,
};
use crate::track_catalog_star::STAR_CIRCUITS;

/// Number of playable tracks across all cups (3 cups x 4 tracks).
pub const TRACK_COUNT: usize = 12;

/// Uniform arc-length sample count for spline circuits.
const SPLINE_SAMPLES: usize = 256;

/// Sub-steps per control segment when measuring arc length.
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
}

/// Build the track for `track_id` (wrapping modulo [`TRACK_COUNT`]).
pub fn build_track(track_id: usize) -> Track {
    let id = track_id % TRACK_COUNT;
    if id == 0 {
        return build_sunset_oval();
    }
    if id <= SPLINE_CIRCUITS.len() {
        return build_spline_track(&SPLINE_CIRCUITS[id - 1]);
    }
    build_spline_track(&STAR_CIRCUITS[id - 1 - SPLINE_CIRCUITS.len()])
}

/// Track 0: Sunset Oval — analytical rounded rectangle, flat y=0, classic fast flow.
fn build_sunset_oval() -> Track {
    let length = 2.0 * STRAIGHT + 2.0 * std::f32::consts::PI * RADIUS;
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
    };
    let boost_pads = vec![
        BoostPad { track_s: 110.0, lane: 0.0, length: 14.0, width: 4.5 },
        BoostPad { track_s: length * 0.60, lane: 0.0, length: 14.0, width: 4.5 },
    ];
    let box_rows = vec![length * 0.18, length * 0.50, length * 0.82];
    let min_x = -(STRAIGHT / 2.0 + RADIUS);
    let max_x = STRAIGHT / 2.0 + RADIUS;
    let min_z = -RADIUS;
    let max_z = RADIUS;
    Track::new_oval(
        0,
        "Sunset Oval",
        length,
        HALF_WIDTH,
        theme,
        boost_pads,
        box_rows,
        [min_x, max_x, min_z, max_z],
    )
}

/// Evaluate a closed periodic Catmull-Rom spline at segment `i` and parameter `t in 0..1`.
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

fn build_spline_track(spec: &CircuitSpec) -> Track {
    let n = spec.points.len();
    let total_raw = n * MEASURE_SUBSTEPS;
    let mut raw_pts = Vec::with_capacity(total_raw + 1);
    let mut cum_len = Vec::with_capacity(total_raw + 1);
    cum_len.push(0.0f32);
    let mut dist = 0.0f32;
    for seg in 0..n {
        for sub in 0..MEASURE_SUBSTEPS {
            let t = sub as f32 / MEASURE_SUBSTEPS as f32;
            let p = catmull_rom(spec.points, seg, t);
            if let Some(prev) = raw_pts.last() {
                let d = dist3(*prev, p);
                dist += d;
                cum_len.push(dist);
            }
            raw_pts.push(p);
        }
    }
    // Close back to raw_pts[0].
    let close = raw_pts[0];
    dist += dist3(*raw_pts.last().unwrap(), close);
    raw_pts.push(close);
    cum_len.push(dist);
    let length = dist;

    // Resample to SPLINE_SAMPLES uniform arc-length positions.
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

    // Derive smooth central-difference tangents and horizontal left normals.
    let mut samples = Vec::with_capacity(SPLINE_SAMPLES);
    let (mut min_x, mut max_x) = (f32::INFINITY, f32::NEG_INFINITY);
    let (mut min_z, mut max_z) = (f32::INFINITY, f32::NEG_INFINITY);
    for k in 0..SPLINE_SAMPLES {
        let prev = pos[(k + SPLINE_SAMPLES - 1) % SPLINE_SAMPLES];
        let curr = pos[k];
        let next = pos[(k + 1) % SPLINE_SAMPLES];
        let dx = next[0] - prev[0];
        let dy = next[1] - prev[1];
        let dz = next[2] - prev[2];
        let hlen = dx.hypot(dz).max(1e-5);
        let (tx, tz) = (dx / hlen, dz / hlen);
        let ty = dy / hlen;
        let (nx, nz) = (-tz, tx);
        min_x = min_x.min(curr[0]);
        max_x = max_x.max(curr[0]);
        min_z = min_z.min(curr[2]);
        max_z = max_z.max(curr[2]);
        samples.push(TrackPoint { x: curr[0], y: curr[1], z: curr[2], tx, ty, tz, nx, nz });
    }

    let boost_pads = spec
        .boost_pads
        .iter()
        .map(|&(frac, lane, pad_len)| BoostPad {
            track_s: (frac * length).rem_euclid(length),
            lane,
            length: pad_len,
            width: 4.5,
        })
        .collect();
    let box_rows = spec.box_rows.iter().map(|&f| (f * length).rem_euclid(length)).collect();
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
    )
}

fn dist3(a: [f32; 3], b: [f32; 3]) -> f32 {
    let dx = b[0] - a[0];
    let dy = b[1] - a[1];
    let dz = b[2] - a[2];
    (dx * dx + dy * dy + dz * dz).sqrt()
}

/// Mushroom & Flower Cup spline circuits (ids 1..=7). Star Cup (8..=11) lives in `track_catalog_star`.
const SPLINE_CIRCUITS: [CircuitSpec; 7] = [
    // 1: Meadow Circuit (Mushroom Cup 2) — sweeping S-chicane & rolling crest
    CircuitSpec {
        id: 1,
        name: "Meadow Circuit",
        half_width: 9.5,
        theme: TrackTheme {
            asphalt: [0.24, 0.25, 0.26],
            asphalt_alt: [0.27, 0.28, 0.30],
            stripe: [0.96, 0.96, 0.92],
            ground_a: [0.22, 0.62, 0.26],
            ground_b: [0.16, 0.52, 0.20],
            curb_a: [0.95, 0.78, 0.14],
            curb_b: [0.94, 0.94, 0.94],
            sky: [0.40, 0.74, 0.98],
            prop_kind: PropKind::Pine,
            prop_primary: [0.12, 0.48, 0.18],
            prop_secondary: [0.45, 0.30, 0.16],
        },
        points: &[
            [80.0, 0.0, -75.0],
            [0.0, 1.5, -80.0],
            [-95.0, 4.5, -70.0],
            [-145.0, 2.5, -20.0],
            [-130.0, 0.0, 55.0],
            [-60.0, 0.0, 80.0],
            [-10.0, 2.5, 42.0],
            [45.0, 3.5, 85.0],
            [125.0, 1.0, 72.0],
            [148.0, 0.0, 5.0],
            [130.0, 0.0, -60.0],
        ],
        boost_pads: &[(0.14, 0.0, 14.0), (0.52, -2.0, 14.0), (0.84, 1.5, 14.0)],
        box_rows: &[0.22, 0.46, 0.74],
    },
    // 2: Palm Coast (Mushroom Cup 3) — sandy coastal horseshoe & beach dunes
    CircuitSpec {
        id: 2,
        name: "Palm Coast",
        half_width: 10.0,
        theme: TrackTheme {
            asphalt: [0.34, 0.33, 0.30],
            asphalt_alt: [0.38, 0.36, 0.33],
            stripe: [0.98, 0.92, 0.65],
            ground_a: [0.88, 0.78, 0.50],
            ground_b: [0.22, 0.68, 0.80],
            curb_a: [0.16, 0.72, 0.82],
            curb_b: [0.98, 0.95, 0.84],
            sky: [0.32, 0.78, 0.98],
            prop_kind: PropKind::Palm,
            prop_primary: [0.20, 0.62, 0.24],
            prop_secondary: [0.56, 0.38, 0.20],
        },
        points: &[
            [90.0, 0.0, -85.0],
            [0.0, 1.0, -90.0],
            [-105.0, 3.0, -85.0],
            [-155.0, 2.0, -35.0],
            [-140.0, 0.0, 35.0],
            [-80.0, 0.5, 50.0],
            [-45.0, 2.5, 105.0],
            [35.0, 3.5, 118.0],
            [115.0, 1.5, 85.0],
            [155.0, 0.0, 20.0],
            [140.0, 0.0, -55.0],
        ],
        boost_pads: &[(0.18, 0.0, 15.0), (0.58, 2.0, 15.0), (0.86, 0.0, 15.0)],
        box_rows: &[0.25, 0.52, 0.80],
    },
    // 3: Canyon Switchback (Mushroom Cup 4) — desert mesas & technical hairpins
    CircuitSpec {
        id: 3,
        name: "Canyon Switchback",
        half_width: 9.0,
        theme: TrackTheme {
            asphalt: [0.30, 0.24, 0.21],
            asphalt_alt: [0.34, 0.27, 0.24],
            stripe: [0.96, 0.76, 0.34],
            ground_a: [0.76, 0.42, 0.24],
            ground_b: [0.66, 0.34, 0.19],
            curb_a: [0.92, 0.44, 0.14],
            curb_b: [0.95, 0.88, 0.74],
            sky: [0.92, 0.62, 0.42],
            prop_kind: PropKind::Cactus,
            prop_primary: [0.22, 0.52, 0.24],
            prop_secondary: [0.64, 0.30, 0.16],
        },
        points: &[
            [85.0, 0.0, -88.0],
            [-10.0, 2.0, -95.0],
            [-110.0, 6.5, -80.0],
            [-160.0, 7.0, -25.0],
            [-115.0, 4.0, 22.0],
            [-155.0, 1.5, 82.0],
            [-80.0, 0.0, 118.0],
            [10.0, 2.0, 90.0],
            [80.0, 5.0, 110.0],
            [155.0, 3.0, 65.0],
            [150.0, 0.0, -25.0],
        ],
        boost_pads: &[(0.12, 0.0, 14.0), (0.38, -2.0, 14.0), (0.64, 2.0, 14.0), (0.88, 0.0, 14.0)],
        box_rows: &[0.20, 0.48, 0.72, 0.90],
    },
    // 4: Alpine Pass (Flower Cup 1) — icy mountain climb & downhill sweepers
    CircuitSpec {
        id: 4,
        name: "Alpine Pass",
        half_width: 9.0,
        theme: TrackTheme {
            asphalt: [0.32, 0.38, 0.46],
            asphalt_alt: [0.36, 0.43, 0.52],
            stripe: [0.85, 0.95, 1.00],
            ground_a: [0.88, 0.93, 0.98],
            ground_b: [0.76, 0.85, 0.94],
            curb_a: [0.18, 0.52, 0.88],
            curb_b: [0.95, 0.98, 1.00],
            sky: [0.64, 0.80, 0.96],
            prop_kind: PropKind::SnowPine,
            prop_primary: [0.16, 0.38, 0.34],
            prop_secondary: [0.92, 0.96, 1.00],
        },
        points: &[
            [85.0, 0.0, -90.0],
            [-15.0, 3.0, -98.0],
            [-115.0, 8.5, -82.0],
            [-165.0, 9.5, -18.0],
            [-138.0, 6.0, 58.0],
            [-68.0, 2.0, 88.0],
            [0.0, 5.0, 48.0],
            [68.0, 7.5, 98.0],
            [148.0, 4.0, 72.0],
            [162.0, 1.0, -5.0],
            [135.0, 0.0, -72.0],
        ],
        boost_pads: &[(0.16, 0.0, 14.0), (0.50, 0.0, 14.0), (0.82, -1.5, 14.0)],
        box_rows: &[0.24, 0.55, 0.80],
    },
    // 5: Sakura Gardens (Flower Cup 2) — flowing clover arcs & blossom bridge
    CircuitSpec {
        id: 5,
        name: "Sakura Gardens",
        half_width: 9.2,
        theme: TrackTheme {
            asphalt: [0.27, 0.26, 0.30],
            asphalt_alt: [0.31, 0.29, 0.34],
            stripe: [0.98, 0.82, 0.88],
            ground_a: [0.34, 0.64, 0.34],
            ground_b: [0.88, 0.66, 0.76],
            curb_a: [0.92, 0.42, 0.62],
            curb_b: [0.98, 0.94, 0.96],
            sky: [0.76, 0.78, 0.96],
            prop_kind: PropKind::Sakura,
            prop_primary: [0.96, 0.64, 0.78],
            prop_secondary: [0.40, 0.26, 0.20],
        },
        points: &[
            [82.0, 0.0, -86.0],
            [-12.0, 2.0, -96.0],
            [-104.0, 4.0, -82.0],
            [-148.0, 2.0, -24.0],
            [-102.0, 0.5, 24.0],
            [-140.0, 1.5, 86.0],
            [-64.0, 3.5, 118.0],
            [24.0, 5.0, 82.0],
            [102.0, 2.5, 108.0],
            [158.0, 0.5, 48.0],
            [142.0, 0.0, -45.0],
        ],
        boost_pads: &[(0.15, 1.5, 14.0), (0.48, -1.5, 14.0), (0.78, 0.0, 14.0)],
        box_rows: &[0.20, 0.44, 0.70, 0.90],
    },
    // 6: Harbor Docks (Flower Cup 3) — fast straights & crisp waterfront 90-degree bends
    CircuitSpec {
        id: 6,
        name: "Harbor Docks",
        half_width: 9.2,
        theme: TrackTheme {
            asphalt: [0.24, 0.27, 0.30],
            asphalt_alt: [0.28, 0.31, 0.35],
            stripe: [0.98, 0.80, 0.20],
            ground_a: [0.16, 0.38, 0.58],
            ground_b: [0.12, 0.32, 0.50],
            curb_a: [0.94, 0.56, 0.12],
            curb_b: [0.88, 0.90, 0.92],
            sky: [0.56, 0.70, 0.86],
            prop_kind: PropKind::Tower,
            prop_primary: [0.86, 0.34, 0.22],
            prop_secondary: [0.92, 0.92, 0.90],
        },
        points: &[
            [105.0, 0.0, -82.0],
            [0.0, 0.5, -82.0],
            [-110.0, 1.5, -82.0],
            [-152.0, 2.0, -42.0],
            [-152.0, 1.0, 48.0],
            [-105.0, 0.0, 88.0],
            [-35.0, 0.0, 52.0],
            [35.0, 2.0, 96.0],
            [128.0, 1.0, 92.0],
            [160.0, 0.0, 38.0],
            [155.0, 0.0, -44.0],
        ],
        boost_pads: &[(0.10, 0.0, 15.0), (0.36, 0.0, 14.0), (0.62, 2.0, 14.0), (0.86, -2.0, 15.0)],
        box_rows: &[0.18, 0.45, 0.72],
    },
    // 7: Emerald Valley (Flower Cup 4) — rollercoaster hills & high-speed S-bends
    CircuitSpec {
        id: 7,
        name: "Emerald Valley",
        half_width: 9.0,
        theme: TrackTheme {
            asphalt: [0.21, 0.24, 0.23],
            asphalt_alt: [0.25, 0.28, 0.27],
            stripe: [0.76, 0.96, 0.44],
            ground_a: [0.16, 0.52, 0.30],
            ground_b: [0.12, 0.42, 0.24],
            curb_a: [0.24, 0.82, 0.42],
            curb_b: [0.92, 0.96, 0.90],
            sky: [0.38, 0.72, 0.84],
            prop_kind: PropKind::Pine,
            prop_primary: [0.08, 0.38, 0.22],
            prop_secondary: [0.36, 0.24, 0.14],
        },
        points: &[
            [92.0, 0.0, -90.0],
            [0.0, 5.5, -102.0],
            [-105.0, 8.0, -88.0],
            [-162.0, 2.5, -35.0],
            [-135.0, 0.0, 35.0],
            [-75.0, 6.0, 65.0],
            [-20.0, 8.0, 118.0],
            [68.0, 3.0, 112.0],
            [115.0, 0.5, 58.0],
            [162.0, 4.5, 18.0],
            [152.0, 1.5, -62.0],
        ],
        boost_pads: &[(0.14, 0.0, 15.0), (0.40, 1.5, 15.0), (0.68, -1.5, 15.0), (0.90, 0.0, 15.0)],
        box_rows: &[0.20, 0.46, 0.68, 0.88],
    },
];
