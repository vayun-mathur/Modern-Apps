//! Representative Underwater, 90° Anti-Gravity, Bounce-Pad, Speed-Bump,
//! Rail-Grind, and final-stretch Hidden Placement zone layouts for the 16 courses.

pub use crate::track_sections::HiddenPlacementZone;
use crate::track_sections::{
    AntiGravZone, BouncePad, RailGrind, SpeedBumpStrip, TrackZoneSet, UnderwaterZone,
};
use std::f32::consts::FRAC_PI_2;

/// Default final-stretch Hidden Placement distance (~8 seconds at 150cc `48.8 m/s`).
pub const DEFAULT_HIDDEN_PLACEMENT_DIST: f32 = 390.0;

/// Build special transformation, trick, and HUD zones for course `id` (length `len`, mirror `mirrored`).
pub fn build_zones_for_track(id: usize, len: f32, mirrored: bool) -> TrackZoneSet {
    let sign = if mirrored { -1.0 } else { 1.0 };
    let mut zones = match id {
        // 0: Sunset Oval — off-center BouncePad, SpeedBumpStrip, and inner RailGrind
        // (kept off centerline lane=0 so straight-line baseline tests stay unchanged).
        0 => TrackZoneSet {
            bounce_pads: vec![BouncePad {
                s: len * 0.22,
                lateral: 4.8 * sign,
                radius: 3.4,
                launch_vy: 15.0,
            }],
            speed_bumps: vec![SpeedBumpStrip { start_s: len * 0.74, end_s: len * 0.79, count: 5 }],
            rail_grinds: vec![RailGrind {
                start_s: len * 0.48,
                end_s: len * 0.56,
                lateral: -6.2 * sign,
                height: 2.2,
            }],
            ..Default::default()
        },
        // 2: Palm Coast — tropical Underwater Lagoon dip + BouncePad + boardwalk SpeedBumps
        2 => TrackZoneSet {
            underwater_zones: vec![UnderwaterZone { start_s: len * 0.22, end_s: len * 0.40 }],
            bounce_pads: vec![BouncePad {
                s: len * 0.54,
                lateral: -2.0 * sign,
                radius: 3.8,
                launch_vy: 15.5,
            }],
            speed_bumps: vec![SpeedBumpStrip { start_s: len * 0.80, end_s: len * 0.86, count: 6 }],
            rail_grinds: vec![RailGrind {
                start_s: len * 0.60,
                end_s: len * 0.72,
                lateral: 6.0 * sign,
                height: 2.4,
            }],
            ..Default::default()
        },
        // 6: Harbor Docks — submerged harbor tunnel + elevated cargo crane RailGrind
        6 => TrackZoneSet {
            underwater_zones: vec![UnderwaterZone { start_s: len * 0.52, end_s: len * 0.70 }],
            bounce_pads: vec![BouncePad {
                s: len * 0.30,
                lateral: 2.5 * sign,
                radius: 3.6,
                launch_vy: 14.5,
            }],
            speed_bumps: vec![SpeedBumpStrip { start_s: len * 0.14, end_s: len * 0.19, count: 4 }],
            rail_grinds: vec![RailGrind {
                start_s: len * 0.76,
                end_s: len * 0.88,
                lateral: -5.8 * sign,
                height: 2.6,
            }],
            ..Default::default()
        },
        // 9: Neon Speedway (Point-to-Point) — 80°–90° Anti-Gravity cyber wall-rides + glowing RailGrinds + BouncePads
        9 => TrackZoneSet {
            anti_grav_zones: vec![
                AntiGravZone { start_s: len * 0.18, end_s: len * 0.30, bank_rad: 1.35 * sign },
                AntiGravZone {
                    start_s: len * 0.58,
                    end_s: len * 0.70,
                    bank_rad: -FRAC_PI_2 * sign,
                },
            ],
            bounce_pads: vec![
                BouncePad { s: len * 0.35, lateral: 0.0, radius: 4.2, launch_vy: 16.0 },
                BouncePad { s: len * 0.82, lateral: -2.2 * sign, radius: 4.0, launch_vy: 16.5 },
            ],
            speed_bumps: vec![SpeedBumpStrip { start_s: len * 0.45, end_s: len * 0.50, count: 6 }],
            rail_grinds: vec![
                RailGrind {
                    start_s: len * 0.38,
                    end_s: len * 0.44,
                    lateral: 5.5 * sign,
                    height: 2.5,
                },
                RailGrind {
                    start_s: len * 0.74,
                    end_s: len * 0.81,
                    lateral: -5.5 * sign,
                    height: 2.8,
                },
            ],
            ..Default::default()
        },
        // 11: Starlight Grand Prix (Point-to-Point) — Moonlit Underwater Bay + Anti-Grav Observatory
        11 => TrackZoneSet {
            underwater_zones: vec![UnderwaterZone { start_s: len * 0.10, end_s: len * 0.24 }],
            anti_grav_zones: vec![AntiGravZone {
                start_s: len * 0.62,
                end_s: len * 0.72,
                bank_rad: 1.25 * sign,
            }],
            bounce_pads: vec![BouncePad {
                s: len * 0.48,
                lateral: 0.0,
                radius: 4.0,
                launch_vy: 15.5,
            }],
            speed_bumps: vec![SpeedBumpStrip { start_s: len * 0.32, end_s: len * 0.37, count: 5 }],
            rail_grinds: vec![RailGrind {
                start_s: len * 0.78,
                end_s: len * 0.86,
                lateral: 5.5 * sign,
                height: 2.6,
            }],
            ..Default::default()
        },
        // 13: Solar Spire (Point-to-Point) — 75° Temple Anti-Grav + Solar BouncePads + Steps + Sky Rail
        13 => TrackZoneSet {
            anti_grav_zones: vec![
                AntiGravZone { start_s: len * 0.30, end_s: len * 0.40, bank_rad: 1.22 * sign },
                AntiGravZone { start_s: len * 0.63, end_s: len * 0.73, bank_rad: -1.35 * sign },
            ],
            bounce_pads: vec![
                BouncePad { s: len * 0.18, lateral: 0.0, radius: 4.2, launch_vy: 16.0 },
                BouncePad { s: len * 0.84, lateral: 2.0 * sign, radius: 4.2, launch_vy: 16.5 },
            ],
            speed_bumps: vec![SpeedBumpStrip { start_s: len * 0.48, end_s: len * 0.54, count: 7 }],
            rail_grinds: vec![RailGrind {
                start_s: len * 0.75,
                end_s: len * 0.83,
                lateral: -5.8 * sign,
                height: 2.7,
            }],
            ..Default::default()
        },
        // 15: Prism Rainbow (Flagship Point-to-Point) — Full 90° Anti-Grav Spire + Twin Sky Rails + BouncePads + SpeedBumps
        15 => TrackZoneSet {
            underwater_zones: vec![UnderwaterZone { start_s: len * 0.12, end_s: len * 0.22 }],
            anti_grav_zones: vec![
                AntiGravZone { start_s: len * 0.30, end_s: len * 0.42, bank_rad: FRAC_PI_2 * sign },
                AntiGravZone {
                    start_s: len * 0.60,
                    end_s: len * 0.72,
                    bank_rad: -FRAC_PI_2 * sign,
                },
            ],
            bounce_pads: vec![
                BouncePad { s: len * 0.25, lateral: 0.0, radius: 4.4, launch_vy: 16.5 },
                BouncePad { s: len * 0.76, lateral: 0.0, radius: 4.4, launch_vy: 17.0 },
            ],
            speed_bumps: vec![SpeedBumpStrip { start_s: len * 0.48, end_s: len * 0.54, count: 6 }],
            rail_grinds: vec![
                RailGrind {
                    start_s: len * 0.43,
                    end_s: len * 0.49,
                    lateral: 5.8 * sign,
                    height: 2.6,
                },
                RailGrind {
                    start_s: len * 0.81,
                    end_s: len * 0.88,
                    lateral: -5.8 * sign,
                    height: 2.9,
                },
            ],
            ..Default::default()
        },
        _ => TrackZoneSet::default(),
    };
    if id < crate::track::TRACK_COUNT && len > 1.0 {
        zones.hidden_placement_zones.push(HiddenPlacementZone {
            start_s: (len - DEFAULT_HIDDEN_PLACEMENT_DIST).max(0.0),
            end_s: len,
            final_lap_only: true,
        });
    }
    zones
}
