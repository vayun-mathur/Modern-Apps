//! Transit-line colouring and duplicate suppression at tessellation time.
//!
//! The archive's transit layer carries one feature per GTFS shape the build
//! emitted: a route's two directions, its short-turn and branch patterns, and
//! every republished feed's copy of the same alignment all arrive as separate
//! features whose surveys differ by a few metres. Stroking every one of them
//! (the old behaviour) draws a bundle of vaguely parallel lines, and the
//! corridor lane fan then separates the bundle further as the zoom rises.
//!
//! So a tile keeps one geometry per (colour, alignment): a feature whose
//! length is already drawn in its colour — at least [`MOSTLY_DRAWN`] of its
//! sampled length within [`CORRIDOR_M`] of a kept line, direction-insensitive
//! because a route's other direction is the same line — is dropped before it
//! is stroked. This mirrors the pack overlay's whole-line rule in
//! `maps`' `corridor_spans::Covered`, at tile scale.
//!
//! Colour: a feature's `transit_color` is the GTFS `route_color`. Zero means
//! the feed (or an older archive) carried none, and such features used to
//! fall into the layer's generic mesh and draw in the basemap's grey — "not
//! all places have coloured lines". They now take the per-mode fallback the
//! GTFS build tools use (`gtfs_ingest::rail::fallback_color`), keyed off the
//! feature's mode detail, so a colourless subway draws subway red everywhere
//! rather than grey in one city and red in another.

use tilecodec::mamaps::dict;

/// How much of a line must already be drawn in its colour for it to count
/// as a duplicate. A genuine branch shares well under this; a republished
/// or short-turn copy shares well over it.
pub const MOSTLY_DRAWN: f64 = 0.95;

/// Corridor half-width in metres: sampled points within this of a kept
/// line, running along it, count as drawn. Matches the pack overlay.
const CORRIDOR_M: f64 = 30.0;

/// Sampling step in metres along a candidate line.
const SAMPLE_M: f64 = 10.0;

/// The colour a transit feature draws in: its GTFS `route_color` when it
/// carries one, else the per-mode fallback for its `kind_detail` mode.
pub fn effective_color(transit_color: u32, kind_detail: u16) -> u32 {
    if transit_color != 0 {
        return transit_color;
    }
    let detail = dict::DETAILS.get(kind_detail.saturating_sub(1) as usize).copied().unwrap_or("");
    match detail {
        "subway" => 0xE4_002B,
        "light_rail" => 0x00_985F,
        "tram" => 0xFF_D200,
        // `intercity` names long-distance rail rather than a mode.
        "train" | "intercity" => 0x00_57A8,
        "monorail" => 0x9D_9D9D,
        _ => 0x66_6666,
    }
}

type ColorPolylines = (u32, Vec<Vec<(i32, i32)>>);

/// Lines already kept in one tile, by colour, for duplicate suppression.
#[derive(Default)]
pub struct KeptLines {
    kept: Vec<ColorPolylines>,
}

impl KeptLines {
    /// Whether `parts` (tile-coordinate polylines) is a duplicate of a kept
    /// line of the same `color`: at least [`MOSTLY_DRAWN`] of its sampled
    /// length lies within `tol` tile units of a kept segment. `step` is the
    /// sampling step in the same units. Too short to sample draws, so it is
    /// never a duplicate.
    pub fn is_duplicate(&self, color: u32, parts: &[Vec<(i32, i32)>], tol: f64, step: f64) -> bool {
        let samples = sample_parts(parts, step);
        if samples.is_empty() {
            return false;
        }
        let mut drawn = 0usize;
        for p in &samples {
            let near = self
                .kept
                .iter()
                .filter(|(c, _)| *c == color)
                .any(|(_, lines)| lines.iter().any(|line| dist_to_polyline(*p, line) <= tol));
            if near {
                drawn += 1;
            }
        }
        drawn as f64 / samples.len() as f64 >= MOSTLY_DRAWN
    }

    /// Record `parts` as drawn in `color`.
    pub fn add(&mut self, color: u32, parts: Vec<Vec<(i32, i32)>>) {
        self.kept.push((color, parts));
    }
}

/// Sample points every `step` tile units along every part.
fn sample_parts(parts: &[Vec<(i32, i32)>], step: f64) -> Vec<(f64, f64)> {
    let mut out = Vec::new();
    let step = if step > 0.0 { step } else { 1.0 };
    for part in parts {
        for seg in part.windows(2) {
            let (ax, ay) = (f64::from(seg[0].0), f64::from(seg[0].1));
            let (bx, by) = (f64::from(seg[1].0), f64::from(seg[1].1));
            let len = ((bx - ax).powi(2) + (by - ay).powi(2)).sqrt();
            let n = (len / step).ceil() as usize;
            for i in 0..=n {
                let t = if n == 0 { 0.0 } else { i as f64 / n as f64 };
                out.push((ax + (bx - ax) * t, ay + (by - ay) * t));
            }
        }
        if part.len() == 1 {
            out.push((f64::from(part[0].0), f64::from(part[0].1)));
        }
    }
    out
}

/// Distance from `p` to the nearest segment of `line`, in tile units.
fn dist_to_polyline(p: (f64, f64), line: &[(i32, i32)]) -> f64 {
    let mut best = f64::INFINITY;
    for seg in line.windows(2) {
        let a = (f64::from(seg[0].0), f64::from(seg[0].1));
        let b = (f64::from(seg[1].0), f64::from(seg[1].1));
        best = best.min(dist_to_segment(p, a, b));
    }
    if line.len() == 1 {
        let a = (f64::from(line[0].0), f64::from(line[0].1));
        best = best.min(((p.0 - a.0).powi(2) + (p.1 - a.1).powi(2)).sqrt());
    }
    best
}

fn dist_to_segment(p: (f64, f64), a: (f64, f64), b: (f64, f64)) -> f64 {
    let (dx, dy) = (b.0 - a.0, b.1 - a.1);
    let len2 = dx * dx + dy * dy;
    let t = if len2 <= 0.0 {
        0.0
    } else {
        (((p.0 - a.0) * dx + (p.1 - a.1) * dy) / len2).clamp(0.0, 1.0)
    };
    let (x, y) = (a.0 + t * dx, a.1 + t * dy);
    ((p.0 - x).powi(2) + (p.1 - y).powi(2)).sqrt()
}

/// `(tolerance, step)` in tile units for a tile `extent` units wide spanning
/// `ground_width_m` metres.
pub fn tolerance_units(extent: u32, ground_width_m: f64) -> (f64, f64) {
    if ground_width_m <= 0.0 || extent == 0 {
        return (0.0, 1.0);
    }
    let per_m = f64::from(extent) / ground_width_m;
    (CORRIDOR_M * per_m, SAMPLE_M * per_m)
}

/// A feature's parts as `(i32, i32)` polylines, in tile coordinates.
pub fn polylines_of(
    source: &tilecodec::mamaps::body::Layer,
    parts: &[tilecodec::mamaps::body::Part],
) -> Vec<Vec<(i32, i32)>> {
    parts
        .iter()
        .map(|part| {
            source.points(part).iter().map(|&(px, py)| (i32::from(px), i32::from(py))).collect()
        })
        .collect()
}

/// The colour to draw one transit feature in, or `None` when it is a
/// duplicate of a line already kept in that colour (in which case nothing
/// is recorded; a kept feature records its geometry as drawn).
pub fn accept(
    kept: &mut KeptLines,
    transit_color: u32,
    kind_detail: u16,
    polylines: Vec<Vec<(i32, i32)>>,
    tol: f64,
    step: f64,
) -> Option<u32> {
    let color = effective_color(transit_color, kind_detail);
    if kept.is_duplicate(color, &polylines, tol, step) {
        return None;
    }
    kept.add(color, polylines);
    Some(color)
}
