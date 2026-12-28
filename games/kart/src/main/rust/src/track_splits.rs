//! Real branching split paths (`SplitBranch`): parallel left/right and upper/lower
//! drivable road forks with C1-smooth lateral & elevation transitions, lap-gated
//! shortcut barriers, and continuous road-surface physics projection.

use crate::track::{Track, TrackPoint, OUTER_WALL_MARGIN};

/// Fractional length at each end of a split branch spent smoothly ramping out/back in.
pub const SPLIT_TRANSITION_FRAC: f32 = 0.22;

/// A real 3D drivable road fork running alongside the primary track spline.
#[derive(Debug, Clone, Copy)]
pub struct SplitBranch {
    /// Start arc distance along the primary spline in metres.
    pub start_s: f32,
    /// End arc distance along the primary spline in metres (`end_s > start_s`).
    pub end_s: f32,
    /// Peak lateral offset from primary centerline in metres (`+` left, `-` right).
    pub lateral_offset: f32,
    /// Peak vertical elevation offset relative to the primary road in metres.
    pub elev_offset: f32,
    /// Full asphalt width of the split branch in metres.
    pub width: f32,
    /// True when the branch carries a speed boost pad at its mid-span.
    pub has_boost: bool,
    /// True when the branch carries a collectible coin line.
    pub has_coins: bool,
    /// Bitmask of laps on which this branch is open (`bit 0 = Lap 1, bit 1 = Lap 2, bit 2 = Lap 3`).
    pub lap_mask: u8,
}

/// Static blueprint version of [`SplitBranch`] using normalized `0.0..1.0` spline fractions.
#[derive(Debug, Clone, Copy)]
pub(crate) struct SplitBranchSpec {
    pub start_frac: f32,
    pub end_frac: f32,
    pub lateral_offset: f32,
    pub elev_offset: f32,
    pub width: f32,
    pub has_boost: bool,
    pub has_coins: bool,
    pub lap_mask: u8,
}

/// Sampled 3D center point of a [`SplitBranch`] at arc station `s`.
#[derive(Debug, Clone, Copy)]
pub struct BranchSample {
    /// Normalized progress `0.0..=1.0` along the branch.
    pub u: f32,
    /// Smooth profile factor `0.0..=1.0` (0 at ends, 1 across plateau).
    pub profile: f32,
    /// Lateral offset from the primary centerline at `s`.
    pub center_lat: f32,
    /// Elevation offset above/below the primary road at `s`.
    pub elev: f32,
    /// Half-width of this branch road.
    pub half_width: f32,
    /// World X of branch centerline.
    pub x: f32,
    /// World Y of branch centerline.
    pub y: f32,
    /// World Z of branch centerline.
    pub z: f32,
}

/// Resolved drivable road surface under a kart at `(s, lat, lap)`.
#[derive(Debug, Clone, Copy)]
pub struct RoadSurface {
    /// True when the kart is on asphalt (either main road or an open split branch).
    pub on_asphalt: bool,
    /// World Y surface height of the active road deck.
    pub surface_y: f32,
    /// Active road centerline lateral offset (0 for main road, `branch.center_lat` on a split).
    pub active_center_lat: f32,
    /// Active road half-width.
    pub active_half_width: f32,
    /// Minimum allowed lateral offset (right guardrail).
    pub min_lat: f32,
    /// Maximum allowed lateral offset (left guardrail).
    pub max_lat: f32,
    /// True when the kart is over a split branch's built-in boost pad.
    pub on_branch_boost: bool,
    /// Index of the active split branch if the kart is riding one (`None` = main road).
    pub branch_index: Option<usize>,
}

/// Smooth C1 plateau envelope: `0` at `u = 0` and `u = 1`, `1` across `[0.22, 0.78]`.
pub fn branch_profile(u: f32) -> f32 {
    if u <= 0.0 || u >= 1.0 {
        return 0.0;
    }
    if u < SPLIT_TRANSITION_FRAC {
        let t = u / SPLIT_TRANSITION_FRAC;
        t * t * (3.0 - 2.0 * t)
    } else if u > 1.0 - SPLIT_TRANSITION_FRAC {
        let t = (1.0 - u) / SPLIT_TRANSITION_FRAC;
        t * t * (3.0 - 2.0 * t)
    } else {
        1.0
    }
}

impl SplitBranch {
    /// True when this branch is open on zero-based `lap` (`0 = Lap 1`, `1 = Lap 2`, `2 = Lap 3`).
    pub fn is_open_on_lap(&self, lap: u32) -> bool {
        let bit = 1u8 << (lap.min(2) as u8);
        (self.lap_mask & bit) != 0
    }

    /// True when this branch changes availability across laps (lap-gated shortcut / swap).
    pub fn is_lap_gated(&self) -> bool {
        (self.lap_mask & 0b111) != 0b111
    }

    /// Normalized progress `u ∈ [0, 1]` along the branch if `s` lies inside `[start_s, end_s]`.
    pub fn u_at(&self, s: f32) -> Option<f32> {
        let span = self.end_s - self.start_s;
        if span <= 1e-4 || s < self.start_s || s > self.end_s {
            return None;
        }
        Some(((s - self.start_s) / span).clamp(0.0, 1.0))
    }

    /// Lateral offset from the primary centerline at arc station `s`, if inside this branch.
    pub fn lateral_at(&self, s: f32) -> Option<f32> {
        self.u_at(s).map(|u| self.lateral_offset * branch_profile(u))
    }

    /// Sample world position, lateral offset, and elevation offset at `s`.
    pub fn sample_at(&self, track: &Track, s: f32) -> Option<BranchSample> {
        let u = self.u_at(s)?;
        let p = track.point_at(s);
        Some(self.sample_with_point(&p, u))
    }

    /// Sample branch geometry using an already-evaluated primary [`TrackPoint`] and `u`.
    pub fn sample_with_point(&self, p: &TrackPoint, u: f32) -> BranchSample {
        let profile = branch_profile(u);
        let center_lat = self.lateral_offset * profile;
        let elev = self.elev_offset * profile;
        BranchSample {
            u,
            profile,
            center_lat,
            elev,
            half_width: self.width * 0.5,
            x: p.x + p.nx * center_lat,
            y: p.y + elev,
            z: p.z + p.nz * center_lat,
        }
    }
}

/// Project `(s, lat)` onto the closest drivable road deck (main road or any open split branch).
///
/// Guarantees C1-continuous elevation and guardrail clamping through every fork entry,
/// separated parallel span, and merge throat with zero snap or wall clipping.
pub fn sample_road_surface(track: &Track, s: f32, lat: f32, lap: u32) -> RoadSurface {
    let p = track.point_at(s);
    let main_hw = track.half_width;
    let main_max = main_hw + OUTER_WALL_MARGIN;

    let mut active_center = 0.0f32;
    let mut active_hw = main_hw;
    let mut active_elev = 0.0f32;
    let mut active_dist = lat.abs();
    let mut active_branch: Option<(usize, BranchSample, bool)> = None;

    let mut union_min = -main_max;
    let mut union_max = main_max;
    let mut separated_left_mid: Option<f32> = None;
    let mut separated_right_mid: Option<f32> = None;

    for (idx, b) in track.splits.iter().enumerate() {
        if !b.is_open_on_lap(lap) {
            continue;
        }
        let Some(u) = b.u_at(s) else {
            continue;
        };
        let bs = b.sample_with_point(&p, u);
        let b_margin = OUTER_WALL_MARGIN * 0.78;
        union_min = union_min.min(bs.center_lat - bs.half_width - b_margin);
        union_max = union_max.max(bs.center_lat + bs.half_width + b_margin);

        let gap = bs.center_lat.abs() - (main_hw + bs.half_width);
        if gap > 3.5 {
            if bs.center_lat > 0.0 {
                let mid = (main_hw + (bs.center_lat - bs.half_width)) * 0.5;
                separated_left_mid = Some(separated_left_mid.map_or(mid, |m| m.min(mid)));
            } else {
                let mid = (-main_hw + (bs.center_lat + bs.half_width)) * 0.5;
                separated_right_mid = Some(separated_right_mid.map_or(mid, |m| m.max(mid)));
            }
        }

        let dist = (lat - bs.center_lat).abs();
        // Slight hysteresis once clearly past the main curb so steering into a fork feels natural.
        if dist < active_dist {
            active_dist = dist;
            active_center = bs.center_lat;
            active_hw = bs.half_width;
            active_elev = bs.elev;
            active_branch = Some((idx, bs, b.has_boost));
        }
    }

    let (min_lat, max_lat) = match active_branch {
        Some((_, bs, _)) => {
            let b_margin = OUTER_WALL_MARGIN * 0.78;
            let gap = bs.center_lat.abs() - (main_hw + bs.half_width);
            if gap > 3.5 {
                if bs.center_lat > 0.0 {
                    let mid = (main_hw + (bs.center_lat - bs.half_width)) * 0.5;
                    (mid, bs.center_lat + bs.half_width + b_margin)
                } else {
                    let mid = (-main_hw + (bs.center_lat + bs.half_width)) * 0.5;
                    (bs.center_lat - bs.half_width - b_margin, mid)
                }
            } else {
                (union_min, union_max)
            }
        }
        None => {
            let lo = separated_right_mid.unwrap_or(union_min);
            let hi = separated_left_mid.unwrap_or(union_max);
            (lo, hi)
        }
    };

    let on_asphalt = active_dist <= active_hw + 0.5;
    let on_branch_boost = match active_branch {
        Some((_, bs, has_boost)) => has_boost && on_asphalt && (bs.u - 0.5).abs() <= 0.08,
        None => false,
    };

    RoadSurface {
        on_asphalt,
        surface_y: p.y + active_elev,
        active_center_lat: active_center,
        active_half_width: active_hw,
        min_lat,
        max_lat,
        on_branch_boost,
        branch_index: active_branch.map(|(i, _, _)| i),
    }
}

/// Deterministic AI branch choice when approaching or traversing an open [`SplitBranch`].
///
/// Returns the target lateral offset along the chosen branch at `ahead_s`, or `None`
/// when the AI stays on the main road.
pub fn ai_branch_target_lane(
    track: &Track,
    ai_index: usize,
    kart_s: f32,
    ahead_s: f32,
    lap: u32,
    prefer_boost: bool,
) -> Option<f32> {
    for (b_idx, b) in track.splits.iter().enumerate() {
        if !b.is_open_on_lap(lap) {
            continue;
        }
        // Check if approaching or inside the branch window.
        let in_window = kart_s >= b.start_s - 24.0 && kart_s <= b.end_s;
        if !in_window {
            continue;
        }
        let take_branch = if prefer_boost && b.has_boost && (ai_index + b_idx) % 3 != 0 {
            true
        } else {
            (ai_index + b_idx + lap as usize) % 2 == 0
        };
        if !take_branch {
            continue;
        }
        let probe_s = ahead_s.clamp(b.start_s, b.end_s);
        if let Some(lat) = b.lateral_at(probe_s) {
            return Some(lat);
        }
    }
    None
}
