//! 3D circuit geometry: Sunset Oval plus 11 spline tracks across three cups.
//!
//! Each [`Track`] parameterizes its closed centerline by arc length (`length`
//! metres), returning a [`TrackPoint`] with 3D position `(x, y, z)`, horizontal
//! unit tangent `(tx, tz)`, slope `ty`, and left unit normal `(nx, nz)`.
//!
//! Yaw convention (shared with physics and the camera): a kart with yaw `y`
//! faces `(sin y, -cos y)` in `(x, z)`, so yaw 0 is `-Z` and positive yaw turns
//! toward `+X`.

use crate::track_catalog;

/// Total metres of centerline per lap for Sunset Oval (`2 * STRAIGHT + 2 * PI * RADIUS` ≈ 777 m).
pub const TRACK_LENGTH: f32 = 2.0 * STRAIGHT + 2.0 * std::f32::consts::PI * RADIUS;
/// Straight section length in metres (Sunset Oval).
pub const STRAIGHT: f32 = 200.0;
/// End-cap radius in metres (Sunset Oval).
pub const RADIUS: f32 = 60.0;
/// Default half asphalt width in metres.
pub const HALF_WIDTH: f32 = 9.0;
/// Fraction of top speed kept off-road (grass/sand/snow). Punishing but recoverable.
pub const OFF_TRACK_KEEP: f32 = 0.55;
/// Extra lateral room past the asphalt edge before hitting the outer guard wall.
pub const OUTER_WALL_MARGIN: f32 = 7.5;

/// Number of playable tracks across all cups (3 cups x 4 tracks).
pub use crate::track_catalog::TRACK_COUNT;

/// A point on the centerline plus elevation, direction of travel, and left normal.
#[derive(Debug, Clone, Copy)]
pub struct TrackPoint {
    /// World X of the asphalt centre.
    pub x: f32,
    /// World Y (elevation) of the asphalt centre.
    pub y: f32,
    /// World Z of the asphalt centre.
    pub z: f32,
    /// Unit horizontal tangent X of travel.
    pub tx: f32,
    /// Vertical slope `dy / ds_horizontal`.
    pub ty: f32,
    /// Unit horizontal tangent Z of travel.
    pub tz: f32,
    /// Unit horizontal normal pointing left of travel (`(-tz, tx)`).
    pub nx: f32,
    /// Unit horizontal normal pointing left of travel (`(-tz, tx)`).
    pub nz: f32,
}

/// Visual prop family placed along the outside of a circuit.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PropKind {
    /// Conifer pine trees.
    Pine,
    /// Tropical palm trees.
    Palm,
    /// Desert cacti and mesa pillars.
    Cactus,
    /// Snow-dusted alpine pines.
    SnowPine,
    /// Cherry blossom trees.
    Sakura,
    /// Waterfront lighthouses and harbor towers.
    Tower,
    /// Volcanic obsidian spires with glowing tips.
    Volcano,
    /// Glowing neon light pylons.
    NeonPylon,
    /// Floating skyway crystal pillars.
    Crystal,
}

/// Color palette and scenery style for a single circuit.
#[derive(Debug, Clone, Copy)]
pub struct TrackTheme {
    /// Primary road surface RGB.
    pub asphalt: [f32; 3],
    /// Secondary alternating road surface RGB (subtle motion cue).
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
    /// Sky clear & distance-fog RGB.
    pub sky: [f32; 3],
    /// Trackside prop silhouette family.
    pub prop_kind: PropKind,
    /// Primary prop colour (foliage/body).
    pub prop_primary: [f32; 3],
    /// Secondary prop colour (trunk/glow/trim).
    pub prop_secondary: [f32; 3],
}

/// A glowing speed-boost chevron pad embedded on the road.
#[derive(Debug, Clone, Copy)]
pub struct BoostPad {
    /// Center arc distance along the track.
    pub track_s: f32,
    /// Lateral offset from centerline in metres.
    pub lane: f32,
    /// Pad length along the road in metres.
    pub length: f32,
    /// Pad width across the road in metres.
    pub width: f32,
}

#[derive(Debug, Clone)]
enum TrackKind {
    Oval,
    Spline(Vec<TrackPoint>),
}

/// A complete playable 3D circuit.
#[derive(Debug, Clone)]
pub struct Track {
    /// Global track id (`0..TRACK_COUNT`).
    pub id: usize,
    /// Human-readable track name.
    pub name: &'static str,
    /// Total centerline arc length in metres.
    pub length: f32,
    /// Half the asphalt width in metres.
    pub half_width: f32,
    /// Visual palette & sky color.
    pub theme: TrackTheme,
    /// Speed boost pads on the road.
    pub boost_pads: Vec<BoostPad>,
    /// Arc distances where item-box rows sit.
    pub box_rows: Vec<f32>,
    /// World 2D bounds `[min_x, max_x, min_z, max_z]` for minimap normalization.
    pub bounds: [f32; 4],
    kind: TrackKind,
}

impl Track {
    /// Construct the analytical Sunset Oval circuit.
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn new_oval(
        id: usize,
        name: &'static str,
        length: f32,
        half_width: f32,
        theme: TrackTheme,
        boost_pads: Vec<BoostPad>,
        box_rows: Vec<f32>,
        bounds: [f32; 4],
    ) -> Self {
        Self {
            id,
            name,
            length,
            half_width,
            theme,
            boost_pads,
            box_rows,
            bounds,
            kind: TrackKind::Oval,
        }
    }

    /// Construct a uniform-arc-length spline circuit.
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn new_spline(
        id: usize,
        name: &'static str,
        length: f32,
        half_width: f32,
        theme: TrackTheme,
        boost_pads: Vec<BoostPad>,
        box_rows: Vec<f32>,
        samples: Vec<TrackPoint>,
        bounds: [f32; 4],
    ) -> Self {
        Self {
            id,
            name,
            length,
            half_width,
            theme,
            boost_pads,
            box_rows,
            bounds,
            kind: TrackKind::Spline(samples),
        }
    }

    /// Wrap an arc distance into `[0, self.length)`.
    pub fn wrap_s(&self, s: f32) -> f32 {
        s.rem_euclid(self.length)
    }

    /// Advance `s` by `ds` metres, wrapping cleanly around the loop.
    pub fn advance(&self, s: f32, ds: f32) -> f32 {
        self.wrap_s(s + ds)
    }

    /// Sample the centerline at arc distance `s` metres.
    pub fn point_at(&self, s: f32) -> TrackPoint {
        match &self.kind {
            TrackKind::Oval => point_at(s),
            TrackKind::Spline(samples) => {
                let n = samples.len();
                let u = self.wrap_s(s) / self.length * n as f32;
                let i0 = (u.floor() as usize) % n;
                let i1 = (i0 + 1) % n;
                let f = u - u.floor();
                let a = samples[i0];
                let b = samples[i1];
                let tx = a.tx + (b.tx - a.tx) * f;
                let tz = a.tz + (b.tz - a.tz) * f;
                let hlen = tx.hypot(tz).max(1e-5);
                let (tx, tz) = (tx / hlen, tz / hlen);
                TrackPoint {
                    x: a.x + (b.x - a.x) * f,
                    y: a.y + (b.y - a.y) * f,
                    z: a.z + (b.z - a.z) * f,
                    tx,
                    ty: a.ty + (b.ty - a.ty) * f,
                    tz,
                    nx: -tz,
                    nz: tx,
                }
            }
        }
    }

    /// True when `(x, z)` lies on the asphalt (with 0.5 m curb forgiveness).
    pub fn on_track(&self, x: f32, z: f32, p: &TrackPoint) -> bool {
        lateral(x, z, p).abs() <= self.half_width + 0.5
    }

    /// Signed distance along the circular track from `from_s` to `to_s`, in
    /// `[-length/2, +length/2]`.
    pub fn signed_delta_s(&self, from_s: f32, to_s: f32) -> f32 {
        let mut d = (to_s - from_s).rem_euclid(self.length);
        if d > self.length * 0.5 {
            d -= self.length;
        }
        d
    }

    /// True when a kart at `(s, lat)` is currently touching any boost pad.
    pub fn on_boost_pad(&self, s: f32, lat: f32) -> bool {
        self.boost_pads.iter().any(|pad| {
            self.signed_delta_s(pad.track_s, s).abs() <= pad.length * 0.5
                && (lat - pad.lane).abs() <= pad.width * 0.5 + 0.8
        })
    }

    /// Map a world `(x, z)` into normalized aspect-preserving `[0.08, 0.92]`
    /// minimap coordinates.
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

/// Build the track for `track_id` (`0..TRACK_COUNT`, wrapping safely).
pub fn track_by_id(track_id: usize) -> Track {
    track_catalog::build_track(track_id)
}

/// Centre x of the right-hand end cap (Sunset Oval).
const CAP_CX: f32 = STRAIGHT / 2.0;

/// Centre x of the left-hand end cap (Sunset Oval).
const CAP_CX_LEFT: f32 = -STRAIGHT / 2.0;

fn wrap(s: f32) -> f32 {
    s.rem_euclid(TRACK_LENGTH)
}

/// Centerline sample for Sunset Oval at arc distance `s` metres. Wraps past the line.
pub fn point_at(s: f32) -> TrackPoint {
    let s = wrap(s);
    let cap_len = std::f32::consts::PI * RADIUS;
    if s < STRAIGHT {
        TrackPoint {
            x: CAP_CX - s,
            y: 0.0,
            z: -RADIUS,
            tx: -1.0,
            ty: 0.0,
            tz: 0.0,
            nx: 0.0,
            nz: -1.0,
        }
    } else if s < STRAIGHT + cap_len {
        let theta = (s - STRAIGHT) / RADIUS;
        let (sin, cos) = theta.sin_cos();
        TrackPoint {
            x: CAP_CX_LEFT - RADIUS * sin,
            y: 0.0,
            z: -RADIUS * cos,
            tx: -cos,
            ty: 0.0,
            tz: sin,
            nx: -sin,
            nz: -cos,
        }
    } else if s < 2.0 * STRAIGHT + cap_len {
        let t = s - STRAIGHT - cap_len;
        TrackPoint {
            x: CAP_CX_LEFT + t,
            y: 0.0,
            z: RADIUS,
            tx: 1.0,
            ty: 0.0,
            tz: 0.0,
            nx: 0.0,
            nz: 1.0,
        }
    } else {
        let theta = (s - 2.0 * STRAIGHT - cap_len) / RADIUS;
        let (sin, cos) = theta.sin_cos();
        TrackPoint {
            x: CAP_CX + RADIUS * sin,
            y: 0.0,
            z: RADIUS * cos,
            tx: cos,
            ty: 0.0,
            tz: -sin,
            nx: sin,
            nz: cos,
        }
    }
}

/// Signed lateral offset in metres: positive is left of centre (`(-tz, tx)`).
pub fn lateral(x: f32, z: f32, p: &TrackPoint) -> f32 {
    (x - p.x) * p.nx + (z - p.z) * p.nz
}

/// True when the point is on Sunset Oval asphalt (with 0.5 m curb forgiveness).
pub fn on_track(x: f32, z: f32, p: &TrackPoint) -> bool {
    lateral(x, z, p).abs() <= HALF_WIDTH + 0.5
}

/// Advance `s` by `ds` metres on Sunset Oval, wrapping past the start/finish line.
pub fn advance(s: f32, ds: f32) -> f32 {
    wrap(s + ds)
}

/// Yaw whose forward (`(sin y, -cos y)`) equals the horizontal tangent.
pub fn tangent_yaw(p: &TrackPoint) -> f32 {
    p.tx.atan2(-p.tz)
}

/// Signed heading error in radians between kart yaw and track tangent.
pub fn heading_error(yaw: f32, p: &TrackPoint) -> f32 {
    wrap_angle(tangent_yaw(p) - yaw)
}

/// Wrap to `[-PI, PI]`.
pub fn wrap_angle(a: f32) -> f32 {
    let two_pi = 2.0 * std::f32::consts::PI;
    let mut v = a.rem_euclid(two_pi);
    if v > std::f32::consts::PI {
        v -= two_pi;
    }
    v
}

#[cfg(test)]
mod track_tests;
#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn length_matches_geometry() {
        let cap = 2.0 * std::f32::consts::PI * RADIUS;
        assert!((TRACK_LENGTH - (2.0 * STRAIGHT + cap)).abs() < 0.01);
    }

    #[test]
    fn straights_run_opposite_directions() {
        let top = point_at(10.0);
        assert!((top.tx + 1.0).abs() < 0.001 && top.tz.abs() < 0.001);
        let bottom = point_at(STRAIGHT + std::f32::consts::PI * RADIUS + 10.0);
        assert!((bottom.tx - 1.0).abs() < 0.001 && bottom.tz.abs() < 0.001);
    }

    #[test]
    fn joints_are_continuous() {
        let mut prev = point_at(0.0);
        let mut s = 2.0;
        while s < TRACK_LENGTH + 2.0 {
            let p = point_at(s);
            let dx = p.x - prev.x;
            let dz = p.z - prev.z;
            assert!(dx.hypot(dz) < 3.0, "jump at s={s}: {dx},{dz}");
            prev = p;
            s += 2.0;
        }
    }

    #[test]
    fn cap_midpoints_bulge_outward() {
        let cap_len = std::f32::consts::PI * RADIUS;
        let left = point_at(STRAIGHT + cap_len / 2.0);
        assert!(left.x < CAP_CX_LEFT - RADIUS + 1.0, "left bulge x={}", left.x);
        let right = point_at(2.0 * STRAIGHT + cap_len * 1.5);
        assert!(right.x > CAP_CX + RADIUS - 1.0, "right bulge x={}", right.x);
    }

    #[test]
    fn centre_is_on_track_edges_are_not() {
        let p = point_at(50.0);
        assert!(on_track(p.x, p.z, &p));
        assert!(!on_track(p.x + p.nx * (HALF_WIDTH + 2.0), p.z + p.nz * (HALF_WIDTH + 2.0), &p));
    }

    #[test]
    fn wraps_past_the_line() {
        assert!(advance(TRACK_LENGTH - 1.0, 2.0) < 2.0);
        let a = point_at(TRACK_LENGTH + 5.0);
        let b = point_at(5.0);
        assert!((a.x - b.x).abs() < 0.001 && (a.z - b.z).abs() < 0.001);
    }

    #[test]
    fn tangent_yaw_matches_forward() {
        for s in [0.0, 50.0, 250.0, 400.0, 600.0] {
            let p = point_at(s);
            let yaw = tangent_yaw(&p);
            assert!((yaw.sin() - p.tx).abs() < 1e-5, "s={s} fx mismatch");
            assert!((-yaw.cos() - p.tz).abs() < 1e-5, "s={s} fz mismatch");
            assert!(heading_error(yaw, &p).abs() < 1e-5, "s={s} err");
        }
    }

    #[test]
    fn all_twelve_tracks_are_closed_smooth_and_non_overlapping() {
        for id in 0..TRACK_COUNT {
            let t = track_by_id(id);
            assert_eq!(t.id, id);
            assert!(t.length > 600.0 && t.length < 1500.0, "track {id} len={}", t.length);
            assert!(!t.boost_pads.is_empty(), "track {id} needs boost pads");
            assert!(!t.box_rows.is_empty(), "track {id} needs item box rows");
            let p0 = t.point_at(0.0);
            let p_end = t.point_at(t.length);
            assert!(
                (p0.x - p_end.x).hypot(p0.z - p_end.z) < 0.05 && (p0.y - p_end.y).abs() < 0.05,
                "track {id} ({}) not closed",
                t.name
            );
            // Sample 128 points around the loop: check continuity, unit vectors, non-overlap.
            let n = 128usize;
            let pts: Vec<TrackPoint> =
                (0..n).map(|i| t.point_at(t.length * i as f32 / n as f32)).collect();
            for (i, p) in pts.iter().enumerate() {
                assert!(p.x.is_finite() && p.y.is_finite() && p.z.is_finite());
                assert!((p.tx.hypot(p.tz) - 1.0).abs() < 1e-3, "track {id} tangent unit");
                assert!((p.nx.hypot(p.nz) - 1.0).abs() < 1e-3, "track {id} normal unit");
                let (mx, mz) = t.normalize_minimap(p.x, p.z);
                assert!((0.0..=1.0).contains(&mx) && (0.0..=1.0).contains(&mz));
                // Non-adjacent samples (>= 14 steps away) must stay wider than full road width.
                for (j, q) in pts.iter().enumerate() {
                    let raw_sep = (i as isize - j as isize).unsigned_abs();
                    let sep = raw_sep.min(n - raw_sep);
                    if sep >= 14 {
                        let d = (p.x - q.x).hypot(p.z - q.z);
                        assert!(
                            d > t.half_width * 2.0 + 4.0,
                            "track {id} ({}) self-overlap at {i}/{j}: dist={d}",
                            t.name
                        );
                    }
                }
            }
        }
    }
}
