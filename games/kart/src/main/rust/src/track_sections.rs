//! Track topology (looping circuits vs. sequential zero-overlap 3-part point-to-point
//! courses), per-section biomes, lap-evolving circuit variants, and spline builders.

use crate::physics::{SpeedClass, TOP_SPEED};
use crate::track::{PropKind, Track, TrackPoint, TrackTheme};

/// Reference 150cc racing pace in m/s (`TOP_SPEED * Cc150.speed_mult()` = 48.8 m/s).
pub const ESTIMATED_150CC_PACE_MPS: f32 = TOP_SPEED * 1.22;

const MEASURE_SUBSTEPS: usize = 24;
/// Uniform arc-length sample count for looping circuits (~2 km → ~5 m/sample).
pub const CIRCUIT_SPLINE_SAMPLES: usize = 384;
/// Uniform arc-length sample count for sequential point-to-point courses (~6 km → ~8 m/sample).
pub const OPEN_SPLINE_SAMPLES: usize = 768;

/// Whether a track closes into a 3-lap loop or runs sequentially from Start to Finish.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum TrackTopology {
    /// Standard 3-lap closed circuit (`s` wraps modulo `length`).
    #[default]
    Circuit,
    /// Zero-overlap 3-part open course (`Lap 1/3` → `Lap 2/3` at `L/3` → `Lap 3/3` at `2L/3` → Finish at `L`).
    PointToPoint,
}

/// Visual biome override for one sequential third (`Lap 1/3`, `Lap 2/3`, or `Lap 3/3`)
/// of a [`TrackTopology::PointToPoint`] course.
#[derive(Debug, Clone, Copy)]
pub struct SectionBiome {
    /// Primary road surface RGB.
    pub asphalt: [f32; 3],
    /// Secondary alternating road surface RGB.
    pub asphalt_alt: [f32; 3],
    /// Dashed centerline stripe RGB.
    pub stripe: [f32; 3],
    /// Outer terrain checkerboard colour A.
    pub ground_a: [f32; 3],
    /// Outer terrain checkerboard colour B.
    pub ground_b: [f32; 3],
    /// Rumble curb / guardrail stripe colour A.
    pub curb_a: [f32; 3],
    /// Rumble curb / guardrail stripe colour B.
    pub curb_b: [f32; 3],
    /// Trackside prop silhouette family for this section.
    pub prop_kind: PropKind,
    /// Primary prop colour.
    pub prop_primary: [f32; 3],
    /// Secondary prop colour.
    pub prop_secondary: [f32; 3],
    /// Iridescent rainbow road flag for this section.
    pub rainbow_road: bool,
}

impl SectionBiome {
    /// Convert a full [`TrackTheme`] into a matching [`SectionBiome`].
    pub const fn from_theme(t: TrackTheme) -> Self {
        Self {
            asphalt: t.asphalt,
            asphalt_alt: t.asphalt_alt,
            stripe: t.stripe,
            ground_a: t.ground_a,
            ground_b: t.ground_b,
            curb_a: t.curb_a,
            curb_b: t.curb_b,
            prop_kind: t.prop_kind,
            prop_primary: t.prop_primary,
            prop_secondary: t.prop_secondary,
            rainbow_road: t.rainbow_road,
        }
    }
}

/// Dynamic lap-by-lap route evolution for circuits where Laps 1, 2, and 3 play differently.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct LapVariant {
    /// True when gates/shortcuts or overdrive mechanics evolve across Laps 1 → 2 → 3.
    pub evolving: bool,
    /// True when extra high-speed Overdrive Boost Pads activate on Lap 3.
    pub lap3_overdrive: bool,
    /// True when moving road hazards surge faster on the Final Lap.
    pub lap3_hazard_surge: bool,
}

/// Submerged underwater section triggering buoyant gravity, propeller, and caustic tint.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct UnderwaterZone {
    /// Start arc distance along the track.
    pub start_s: f32,
    /// End arc distance along the track.
    pub end_s: f32,
}

/// Steep 45°–90° banked Anti-Gravity section folding all 4 wheels into glowing cyan hover-discs.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct AntiGravZone {
    /// Start arc distance along the track.
    pub start_s: f32,
    /// End arc distance along the track.
    pub end_s: f32,
    /// Bank angle in radians (up to `±FRAC_PI_2` for full 90° wall-rides).
    pub bank_rad: f32,
}

/// Glowing spring bounce pad that launches karts vertically with an automatic trick boost.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct BouncePad {
    /// Center arc distance along the track.
    pub s: f32,
    /// Lateral offset from centerline in metres.
    pub lateral: f32,
    /// Trigger radius in metres.
    pub radius: f32,
    /// Upward vertical launch speed in m/s.
    pub launch_vy: f32,
}

/// Strip of undulating road humps that players can chain-trick off.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct SpeedBumpStrip {
    /// Start arc distance along the track.
    pub start_s: f32,
    /// End arc distance along the track.
    pub end_s: f32,
    /// Number of sinusoidal bump crests across the strip.
    pub count: u32,
}

/// Elevated glowing energy rail players can hop onto for a high-speed spark-shower grind.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RailGrind {
    /// Start arc distance along the track.
    pub start_s: f32,
    /// End arc distance along the track.
    pub end_s: f32,
    /// Lateral offset from centerline in metres.
    pub lateral: f32,
    /// Rail elevation above road surface in metres.
    pub height: f32,
}

/// Track-authored zone where each racer's live placement badge is hidden until crossing the line.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct HiddenPlacementZone {
    /// Start arc distance along the track.
    pub start_s: f32,
    /// End arc distance along the track.
    pub end_s: f32,
    /// When true, activates only on the final lap (`Lap 3/3` / final third of Point-to-Point).
    pub final_lap_only: bool,
}

/// Collection of transformation, trick, and HUD zones attached to a [`Track`].
#[derive(Debug, Clone, Default)]
pub struct TrackZoneSet {
    /// Submerged underwater zones.
    pub underwater_zones: Vec<UnderwaterZone>,
    /// Steep 45°–90° Anti-Gravity zones.
    pub anti_grav_zones: Vec<AntiGravZone>,
    /// Vertical trick Bounce Pads.
    pub bounce_pads: Vec<BouncePad>,
    /// Undulating Speed-Bump strips.
    pub speed_bumps: Vec<SpeedBumpStrip>,
    /// Elevated glowing Rail-Grind beams.
    pub rail_grinds: Vec<RailGrind>,
    /// Final-stretch (or track-authored) hidden placement zones.
    pub hidden_placement_zones: Vec<HiddenPlacementZone>,
}

/// High-level course archetype badge for showcases and diagnostics.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TrackArchetype {
    /// Open 3-part zero-overlap sequential course (with split forks).
    PointToPointSplit,
    /// Open 3-part zero-overlap sequential course.
    PointToPoint,
    /// Closed circuit with both branching splits and lap-by-lap evolution.
    SplitLapEvolving,
    /// Closed circuit with lap-by-lap route evolution.
    LapEvolving,
    /// Closed circuit with parallel branching split paths.
    SplitCircuit,
    /// Classic looping circuit.
    ClassicCircuit,
}

impl TrackArchetype {
    /// Short display label describing the course archetype.
    pub const fn label(self) -> &'static str {
        match self {
            Self::PointToPointSplit => "Point-to-Point + Split",
            Self::PointToPoint => "Point-to-Point",
            Self::SplitLapEvolving => "Split + Lap-Evolving",
            Self::LapEvolving => "Lap-Evolving Circuit",
            Self::SplitCircuit => "Split Circuit",
            Self::ClassicCircuit => "Classic Circuit",
        }
    }
}

impl Track {
    /// True when this course is a sequential zero-overlap 3-part point-to-point run.
    pub fn is_point_to_point(&self) -> bool {
        self.topology == TrackTopology::PointToPoint
    }

    /// Section index `0..=2` corresponding to `Lap 1/3`, `Lap 2/3`, and `Lap 3/3`.
    pub fn section_index(&self, s: f32) -> usize {
        if self.length <= 1e-4 {
            return 0;
        }
        let frac = (s / self.length).clamp(0.0, 0.9999);
        (frac * 3.0).floor().clamp(0.0, 2.0) as usize
    }

    /// Active visual biome at arc station `s` (distinct per section on Point-to-Point courses).
    pub fn biome_at(&self, s: f32) -> SectionBiome {
        if let Some(biomes) = self.section_biomes {
            biomes[self.section_index(s)]
        } else {
            SectionBiome::from_theme(self.theme)
        }
    }

    /// Estimated 150cc race completion time in seconds for this course (3 laps or full P2P run).
    pub fn estimated_150cc_race_secs(&self) -> f32 {
        let total_dist = match self.topology {
            TrackTopology::Circuit => self.length * 3.0,
            TrackTopology::PointToPoint => self.length,
        };
        let pace = TOP_SPEED * SpeedClass::Cc150.speed_mult();
        total_dist / pace
    }

    /// Classify this course's structural archetype.
    pub fn archetype(&self) -> TrackArchetype {
        let has_splits = !self.splits.is_empty();
        match self.topology {
            TrackTopology::PointToPoint => {
                if has_splits {
                    TrackArchetype::PointToPointSplit
                } else {
                    TrackArchetype::PointToPoint
                }
            }
            TrackTopology::Circuit => match (has_splits, self.lap_variant.evolving) {
                (true, true) => TrackArchetype::SplitLapEvolving,
                (false, true) => TrackArchetype::LapEvolving,
                (true, false) => TrackArchetype::SplitCircuit,
                (false, false) => TrackArchetype::ClassicCircuit,
            },
        }
    }

    /// True when arc station `s` lies inside any [`UnderwaterZone`].
    pub fn in_underwater_zone(&self, s: f32) -> bool {
        let ws = self.wrap_s(s);
        self.zones.underwater_zones.iter().any(|z| ws >= z.start_s && ws <= z.end_s)
    }

    /// Bank angle in radians when `s` lies inside any steep [`AntiGravZone`].
    pub fn in_anti_grav_zone(&self, s: f32) -> Option<f32> {
        let ws = self.wrap_s(s);
        self.zones
            .anti_grav_zones
            .iter()
            .find(|z| ws >= z.start_s && ws <= z.end_s)
            .map(|z| z.bank_rad)
    }

    /// Return the [`BouncePad`] under `(s, lat)` if any.
    pub fn on_bounce_pad(&self, s: f32, lat: f32) -> Option<BouncePad> {
        self.zones
            .bounce_pads
            .iter()
            .find(|p| {
                let ds = self.signed_delta_s(p.s, s);
                let dl = lat - p.lateral;
                ds.hypot(dl) <= p.radius
            })
            .copied()
    }

    /// Undulating vertical bump offset in metres at `s` (`0.0` outside any [`SpeedBumpStrip`]).
    pub fn speed_bump_elevation(&self, s: f32) -> f32 {
        let ws = self.wrap_s(s);
        for strip in &self.zones.speed_bumps {
            if ws >= strip.start_s && ws <= strip.end_s && strip.count > 0 {
                let span = (strip.end_s - strip.start_s).max(1e-3);
                let u = ((ws - strip.start_s) / span).clamp(0.0, 1.0);
                let phase = u * strip.count as f32 * std::f32::consts::PI;
                return phase.sin().abs() * 0.36;
            }
        }
        0.0
    }

    /// Return the elevated [`RailGrind`] reachable from `(s, lat)` if any.
    pub fn rail_grind_at(&self, s: f32, lat: f32) -> Option<RailGrind> {
        let ws = self.wrap_s(s);
        self.zones
            .rail_grinds
            .iter()
            .find(|r| ws >= r.start_s && ws <= r.end_s && (lat - r.lateral).abs() <= 2.6)
            .copied()
    }

    /// True when a racer at `(s, completed_laps)` is inside an active [`HiddenPlacementZone`].
    /// `completed_laps` is zero-based (`0 = Lap 1`, `2 = Lap 3`); returns `false` once finished or in arenas.
    pub fn in_hidden_placement_zone(&self, s: f32, completed_laps: u32, total_laps: u32) -> bool {
        if self.is_arena || total_laps == 0 || completed_laps >= total_laps {
            return false;
        }
        let ws = self.wrap_s(s);
        let is_final_lap = completed_laps + 1 == total_laps;
        self.zones
            .hidden_placement_zones
            .iter()
            .any(|z| (!z.final_lap_only || is_final_lap) && ws >= z.start_s && ws <= z.end_s)
    }

    /// Map world `(x, z)` into normalized `[0.02, 0.98]` minimap coordinates.
    pub fn normalize_minimap(&self, x: f32, z: f32) -> (f32, f32) {
        let [min_x, max_x, min_z, max_z] = self.bounds;
        let span = (max_x - min_x).max(max_z - min_z).max(1.0);
        let cx = (min_x + max_x) * 0.5;
        let cz = (min_z + max_z) * 0.5;
        let mx = 0.5 + (x - cx) / span * 0.84;
        let mz = 0.5 + (z - cz) / span * 0.84;
        (mx.clamp(0.02, 0.98), mz.clamp(0.02, 0.98))
    }
}

fn eval_catmull_rom(p0: [f32; 3], p1: [f32; 3], p2: [f32; 3], p3: [f32; 3], t: f32) -> [f32; 3] {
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

fn dist3(a: [f32; 3], b: [f32; 3]) -> f32 {
    let (dx, dy, dz) = (b[0] - a[0], b[1] - a[1], b[2] - a[2]);
    (dx * dx + dy * dy + dz * dz).sqrt()
}

/// Resample a closed periodic Catmull-Rom 3D spline into uniform arc-length [`TrackPoint`]s.
pub(crate) fn sample_closed_spline(pts: &[[f32; 3]]) -> (f32, Vec<TrackPoint>, [f32; 4]) {
    let n = pts.len();
    let total_raw = n * MEASURE_SUBSTEPS;
    let mut raw_pts = Vec::with_capacity(total_raw + 1);
    let mut cum_len = Vec::with_capacity(total_raw + 1);
    cum_len.push(0.0f32);
    let mut dist = 0.0f32;
    for seg in 0..n {
        let p0 = pts[(seg + n - 1) % n];
        let p1 = pts[seg % n];
        let p2 = pts[(seg + 1) % n];
        let p3 = pts[(seg + 2) % n];
        for sub in 0..MEASURE_SUBSTEPS {
            let t = sub as f32 / MEASURE_SUBSTEPS as f32;
            let p = eval_catmull_rom(p0, p1, p2, p3, t);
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

    let pos = resample_positions(&raw_pts, &cum_len, length, CIRCUIT_SPLINE_SAMPLES, true);
    let (samples, bounds) = build_track_points(&pos, true);
    (length, samples, bounds)
}

/// Resample an open non-wrapping Catmull-Rom 3D spline into uniform arc-length [`TrackPoint`]s.
pub(crate) fn sample_open_spline(pts: &[[f32; 3]]) -> (f32, Vec<TrackPoint>, [f32; 4]) {
    let n = pts.len();
    let seg_count = n.saturating_sub(1);
    let total_raw = seg_count * MEASURE_SUBSTEPS;
    let mut raw_pts = Vec::with_capacity(total_raw + 1);
    let mut cum_len = Vec::with_capacity(total_raw + 1);
    cum_len.push(0.0f32);
    let mut dist = 0.0f32;

    let phantom_start =
        [2.0 * pts[0][0] - pts[1][0], 2.0 * pts[0][1] - pts[1][1], 2.0 * pts[0][2] - pts[1][2]];
    let phantom_end = [
        2.0 * pts[n - 1][0] - pts[n - 2][0],
        2.0 * pts[n - 1][1] - pts[n - 2][1],
        2.0 * pts[n - 1][2] - pts[n - 2][2],
    ];

    for seg in 0..seg_count {
        let p0 = if seg == 0 { phantom_start } else { pts[seg - 1] };
        let p1 = pts[seg];
        let p2 = pts[seg + 1];
        let p3 = if seg + 2 >= n { phantom_end } else { pts[seg + 2] };
        for sub in 0..MEASURE_SUBSTEPS {
            let t = sub as f32 / MEASURE_SUBSTEPS as f32;
            let p = eval_catmull_rom(p0, p1, p2, p3, t);
            if let Some(prev) = raw_pts.last() {
                dist += dist3(*prev, p);
                cum_len.push(dist);
            }
            raw_pts.push(p);
        }
    }
    let last = pts[n - 1];
    dist += dist3(*raw_pts.last().unwrap(), last);
    raw_pts.push(last);
    cum_len.push(dist);
    let length = dist;

    let pos = resample_positions(&raw_pts, &cum_len, length, OPEN_SPLINE_SAMPLES, false);
    let (samples, bounds) = build_track_points(&pos, false);
    (length, samples, bounds)
}

fn resample_positions(
    raw_pts: &[[f32; 3]],
    cum_len: &[f32],
    length: f32,
    sample_count: usize,
    closed: bool,
) -> Vec<[f32; 3]> {
    let mut pos = Vec::with_capacity(sample_count);
    let mut cursor = 0usize;
    let denom = if closed { sample_count as f32 } else { (sample_count - 1).max(1) as f32 };
    for k in 0..sample_count {
        let target = length * (k as f32 / denom);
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
    pos
}

fn build_track_points(pos: &[[f32; 3]], closed: bool) -> (Vec<TrackPoint>, [f32; 4]) {
    let n = pos.len();
    let mut samples = Vec::with_capacity(n);
    let (mut min_x, mut max_x) = (f32::INFINITY, f32::NEG_INFINITY);
    let (mut min_z, mut max_z) = (f32::INFINITY, f32::NEG_INFINITY);
    for k in 0..n {
        let prev = if closed { pos[(k + n - 1) % n] } else { pos[k.saturating_sub(1)] };
        let curr = pos[k];
        let next = if closed { pos[(k + 1) % n] } else { pos[(k + 1).min(n - 1)] };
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
    (samples, [min_x, max_x, min_z, max_z])
}
