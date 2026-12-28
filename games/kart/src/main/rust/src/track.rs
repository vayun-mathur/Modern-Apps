//! 3D circuit, sequential point-to-point course, and Battle Arena geometry:
//! 16 courses across 4 cups plus 2 Battle Arenas.
//!
//! Each [`Track`] parameterizes its centerline by arc length (`length` metres),
//! supporting both closed 3-lap [`TrackTopology::Circuit`] loops and zero-overlap
//! sequential 3-part [`TrackTopology::PointToPoint`] runs, plus real 3D drivable
//! [`SplitBranch`] road forks and [`LapVariant`] lap-evolving dynamics.

use crate::track_catalog;

pub use crate::track_sections::{
    LapVariant, SectionBiome, TrackArchetype, TrackTopology, ESTIMATED_150CC_PACE_MPS,
};
pub use crate::track_splits::{
    ai_branch_target_lane, branch_profile, sample_road_surface, BranchSample, RoadSurface,
    SplitBranch,
};

/// Total metres of centerline per lap for Sunset Oval (`2 * STRAIGHT + 2 * PI * RADIUS` ≈ 1840 m).
pub const TRACK_LENGTH: f32 = 2.0 * STRAIGHT + 2.0 * std::f32::consts::PI * RADIUS;
/// Straight section length in metres (Sunset Oval — authentic MK8D ~38 s/lap at 150cc).
pub const STRAIGHT: f32 = 480.0;
/// End-cap radius in metres (Sunset Oval).
pub const RADIUS: f32 = 140.0;
/// Default half asphalt width in metres.
pub const HALF_WIDTH: f32 = 9.0;
/// Fraction of top speed kept off-road (grass/sand/snow). Punishing but recoverable.
pub const OFF_TRACK_KEEP: f32 = 0.55;
/// Extra lateral room past the asphalt edge before hitting the outer guard wall.
pub const OUTER_WALL_MARGIN: f32 = 7.5;

/// Number of playable circuit/point-to-point tracks (4 cups × 4 tracks) and total courses (+2 arenas).
pub use crate::track_catalog::{ARENA_COUNT, TOTAL_COURSE_COUNT, TRACK_COUNT};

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

/// Visual prop family placed along the outside of a circuit or arena.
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
    /// Iridescent rainbow prism arches.
    PrismArch,
    /// Solar temple rings and obelisks.
    SolarRing,
}

/// Color palette and scenery style for a single circuit or arena.
#[derive(Debug, Clone, Copy)]
pub struct TrackTheme {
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
    /// Sky clear & distance-fog RGB.
    pub sky: [f32; 3],
    /// Trackside prop silhouette family.
    pub prop_kind: PropKind,
    /// Primary prop colour.
    pub prop_primary: [f32; 3],
    /// Secondary prop colour.
    pub prop_secondary: [f32; 3],
    /// Rainbow iridescent asphalt flag (Prism Rainbow).
    pub rainbow_road: bool,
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
    /// Bitmask of laps when this pad is active (`0b111` = always, `0b100` = Lap-3 Overdrive).
    pub lap_mask: u8,
}

impl BoostPad {
    /// True when this boost pad is active on zero-based `lap` (`0 = Lap 1`, `2 = Lap 3`).
    pub fn is_active_on_lap(&self, lap: u32) -> bool {
        let bit = 1u8 << (lap.min(2) as u8);
        (self.lap_mask & bit) != 0
    }
}

/// A jump trick ramp or glider launch pad placed on the track.
#[derive(Debug, Clone, Copy)]
pub struct JumpRamp {
    /// Center arc distance along the track.
    pub track_s: f32,
    /// Lateral offset from centerline in metres.
    pub lane: f32,
    /// Ramp length in metres.
    pub length: f32,
    /// Ramp width in metres.
    pub width: f32,
    /// Ramp launch lip height in metres.
    pub height: f32,
    /// True for a blue Glider Pad (deploys glider wings mid-air).
    pub is_glider: bool,
}

/// A banked anti-gravity / mag-track road segment where bumps trigger Spin Boosts.
#[derive(Debug, Clone, Copy)]
pub struct MagZone {
    /// Starting arc distance along the track.
    pub start_s: f32,
    /// Ending arc distance along the track.
    pub end_s: f32,
    /// Visual bank tilt angle in radians.
    pub bank_angle: f32,
}

/// A collectible gold coin spawn along a circuit or inside a Battle Arena.
#[derive(Debug, Clone, Copy)]
pub struct TrackCoin {
    /// World X (computed from track or arena layout).
    pub x: f32,
    /// World Y elevation.
    pub y: f32,
    /// World Z.
    pub z: f32,
    /// Arc station along centerline (0 for arena coins).
    pub track_s: f32,
    /// Lateral lane offset.
    pub lane: f32,
}

/// A moving oscillating hazard placed on advanced tracks.
#[derive(Debug, Clone, Copy)]
pub struct MovingHazardSpec {
    /// Arc station along the track.
    pub track_s: f32,
    /// Base lateral lane offset.
    pub base_lane: f32,
    /// Lateral oscillation amplitude in metres.
    pub amp: f32,
    /// Angular frequency in rad/s.
    pub freq: f32,
    /// Initial phase in radians.
    pub phase: f32,
    /// Collision radius in metres.
    pub radius: f32,
}

#[derive(Debug, Clone)]
enum TrackKind {
    Oval,
    Spline(Vec<TrackPoint>),
}

/// A complete playable 3D circuit, sequential point-to-point run, or Battle Arena.
#[derive(Debug, Clone)]
pub struct Track {
    /// Global course id (`0..16` tracks, `16..18` battle arenas).
    pub id: usize,
    /// Human-readable course name.
    pub name: &'static str,
    /// Total centerline arc length in metres.
    pub length: f32,
    /// Half the asphalt width in metres.
    pub half_width: f32,
    /// Visual palette & sky color.
    pub theme: TrackTheme,
    /// Looping circuit vs. zero-overlap 3-part point-to-point topology.
    pub topology: TrackTopology,
    /// Optional distinct visual biomes for the 3 sequential sections of a point-to-point track.
    pub section_biomes: Option<[SectionBiome; 3]>,
    /// Parallel drivable split-path forks (`SplitBranch`) along this course.
    pub splits: Vec<SplitBranch>,
    /// Dynamic lap-by-lap evolution rules for circuits.
    pub lap_variant: LapVariant,
    /// Speed boost pads on the road.
    pub boost_pads: Vec<BoostPad>,
    /// Jump trick ramps & glider pads.
    pub ramps: Vec<JumpRamp>,
    /// Banked anti-gravity / mag-track curve zones.
    pub mag_zones: Vec<MagZone>,
    /// Collectible coin spawn locations.
    pub coin_spawns: Vec<TrackCoin>,
    /// Moving oscillating road hazards.
    pub hazard_specs: Vec<MovingHazardSpec>,
    /// Arc distances where item-box rows sit.
    pub box_rows: Vec<f32>,
    /// World 2D bounds `[min_x, max_x, min_z, max_z]` for minimap normalization.
    pub bounds: [f32; 4],
    /// True when horizontally mirrored (Mirror 150cc).
    pub mirrored: bool,
    /// True for open Battle Arenas (`Neon Courtyard`, `Sky Stadium`).
    pub is_arena: bool,
    /// Playable deck radius in metres when `is_arena` is true.
    pub arena_radius: f32,
    kind: TrackKind,
}

/// Extra spatial features attached to a course during construction.
pub(crate) struct TrackExtras {
    pub topology: TrackTopology,
    pub section_biomes: Option<[SectionBiome; 3]>,
    pub splits: Vec<SplitBranch>,
    pub lap_variant: LapVariant,
    pub ramps: Vec<JumpRamp>,
    pub mag_zones: Vec<MagZone>,
    pub coin_spawns: Vec<TrackCoin>,
    pub hazard_specs: Vec<MovingHazardSpec>,
    pub mirrored: bool,
    pub is_arena: bool,
    pub arena_radius: f32,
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
        extras: TrackExtras,
    ) -> Self {
        Self::build(
            id,
            name,
            length,
            half_width,
            theme,
            boost_pads,
            box_rows,
            bounds,
            extras,
            TrackKind::Oval,
        )
    }

    /// Construct a uniform-arc-length spline circuit, point-to-point run, or Battle Arena.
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
        extras: TrackExtras,
    ) -> Self {
        Self::build(
            id,
            name,
            length,
            half_width,
            theme,
            boost_pads,
            box_rows,
            bounds,
            extras,
            TrackKind::Spline(samples),
        )
    }

    #[allow(clippy::too_many_arguments)]
    fn build(
        id: usize,
        name: &'static str,
        length: f32,
        half_width: f32,
        theme: TrackTheme,
        boost_pads: Vec<BoostPad>,
        box_rows: Vec<f32>,
        bounds: [f32; 4],
        extras: TrackExtras,
        kind: TrackKind,
    ) -> Self {
        Self {
            id,
            name,
            length,
            half_width,
            theme,
            topology: extras.topology,
            section_biomes: extras.section_biomes,
            splits: extras.splits,
            lap_variant: extras.lap_variant,
            boost_pads,
            ramps: extras.ramps,
            mag_zones: extras.mag_zones,
            coin_spawns: extras.coin_spawns,
            hazard_specs: extras.hazard_specs,
            box_rows,
            bounds,
            mirrored: extras.mirrored,
            is_arena: extras.is_arena,
            arena_radius: extras.arena_radius,
            kind,
        }
    }

    /// Normalize an arc distance: wrap modulo `length` for circuits, clamp `[0, length]` for Point-to-Point.
    pub fn wrap_s(&self, s: f32) -> f32 {
        match self.topology {
            TrackTopology::Circuit => s.rem_euclid(self.length),
            TrackTopology::PointToPoint => s.clamp(0.0, self.length),
        }
    }

    /// Advance `s` by `ds` metres, wrapping on circuits and clamping on Point-to-Point tracks.
    pub fn advance(&self, s: f32, ds: f32) -> f32 {
        self.wrap_s(s + ds)
    }

    /// Sample the centerline at arc distance `s` metres.
    pub fn point_at(&self, s: f32) -> TrackPoint {
        match &self.kind {
            TrackKind::Oval => {
                let p = point_at(s);
                if self.mirrored {
                    mirror_point(p)
                } else {
                    p
                }
            }
            TrackKind::Spline(samples) => {
                let n = samples.len();
                let (i0, i1, f) = match self.topology {
                    TrackTopology::Circuit => {
                        let u = self.wrap_s(s) / self.length * n as f32;
                        let i0 = (u.floor() as usize) % n;
                        let i1 = (i0 + 1) % n;
                        (i0, i1, u - u.floor())
                    }
                    TrackTopology::PointToPoint => {
                        let clamped = s.clamp(0.0, self.length);
                        let u = (clamped / self.length.max(1e-4)) * (n - 1) as f32;
                        let i0 = (u.floor() as usize).min(n - 1);
                        let i1 = (i0 + 1).min(n - 1);
                        (i0, i1, (u - i0 as f32).clamp(0.0, 1.0))
                    }
                };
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

    /// True when `(x, z)` lies on the primary road (always true inside Battle Arenas).
    pub fn on_track(&self, x: f32, z: f32, p: &TrackPoint) -> bool {
        if self.is_arena {
            return x.hypot(z) <= self.arena_radius - 1.0;
        }
        lateral(x, z, p).abs() <= self.half_width + 0.5
    }

    /// Signed distance along the track from `from_s` to `to_s`.
    /// Circular shortest delta for circuits; direct linear delta for Point-to-Point.
    pub fn signed_delta_s(&self, from_s: f32, to_s: f32) -> f32 {
        match self.topology {
            TrackTopology::PointToPoint => to_s - from_s,
            TrackTopology::Circuit => {
                let mut d = (to_s - from_s).rem_euclid(self.length);
                if d > self.length * 0.5 {
                    d -= self.length;
                }
                d
            }
        }
    }

    /// True when a kart at `(s, lat)` is touching any boost pad active on Lap 1.
    pub fn on_boost_pad(&self, s: f32, lat: f32) -> bool {
        self.on_boost_pad_for_lap(s, lat, 0)
    }

    /// True when a kart at `(s, lat)` is touching a boost pad active on `lap`.
    pub fn on_boost_pad_for_lap(&self, s: f32, lat: f32, lap: u32) -> bool {
        self.boost_pads.iter().any(|pad| {
            pad.is_active_on_lap(lap)
                && self.signed_delta_s(pad.track_s, s).abs() <= pad.length * 0.5
                && (lat - pad.lane).abs() <= pad.width * 0.5 + 0.8
        })
    }

    /// Return the jump/glider ramp under `(s, lat)` if any.
    pub fn on_ramp(&self, s: f32, lat: f32) -> Option<JumpRamp> {
        self.ramps
            .iter()
            .find(|r| {
                self.signed_delta_s(r.track_s, s).abs() <= r.length * 0.5
                    && (lat - r.lane).abs() <= r.width * 0.5 + 0.9
            })
            .copied()
    }

    /// Return the bank angle in radians if `s` lies inside a Mag-Track zone.
    pub fn in_mag_zone(&self, s: f32) -> Option<f32> {
        let ws = self.wrap_s(s);
        self.mag_zones.iter().find(|z| ws >= z.start_s && ws <= z.end_s).map(|z| z.bank_angle)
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

/// Build the course for `track_id` (`0..TOTAL_COURSE_COUNT`).
pub fn track_by_id(track_id: usize) -> Track {
    track_catalog::build_track(track_id, false)
}

/// Build the course for `track_id`, optionally horizontally mirrored for Mirror 150cc.
pub fn track_by_id_mirrored(track_id: usize, mirrored: bool) -> Track {
    track_catalog::build_track(track_id, mirrored)
}

pub(crate) use crate::track_math::mirror_point;
#[cfg(test)]
use crate::track_math::wrap;
pub use crate::track_math::{
    advance, heading_error, lateral, on_track, point_at, tangent_yaw, wrap_angle,
};

#[cfg(test)]
mod track_tests;
