//! Track + kart + item meshes: flat-shaded vertex-color triangles, no textures.
//!
//! Static circuit geometry (`build_track_mesh_for`) is swept in 3D along any
//! [`Track`] centerline (or builds open 3D Battle Arenas for arena courses),
//! including Jump Ramps, Glider Pads, Mag-Track glowing rails, Prism Rainbow
//! road strips, boost pads, start/finish gantry, and trackside props.

use crate::items::ShellKind;
use crate::mesh_props;
use crate::mesh_splits::{build_point_to_point_gates, build_split_branches_mesh};
use crate::mesh_track_features::{
    build_arena_mesh, build_mag_zones_mesh, build_ramps_mesh, rainbow_road_color,
};
use crate::track::{self, Track};

pub use crate::mesh_items::{
    build_banana_mesh, build_blast_ring_mesh, build_bomb_mesh, build_coin_mesh,
    build_item_box_mesh, build_moving_hazard_mesh, build_shell_kind_mesh, BLUE_SHELL_COLOR,
    COIN_COLOR,
};
pub use crate::mesh_kart::{build_kart_mesh, KartMeshSpec};

/// One vertex: position + flat color. Matches `kart.vert` locations 0/1.
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct KartVertex {
    /// World position.
    pub pos: [f32; 3],
    /// Flat RGB.
    pub color: [f32; 3],
}

/// Asphalt gray (default).
pub const ASPHALT: [f32; 3] = [0.22, 0.23, 0.25];
/// Start/finish checker bright squares.
pub const CHECKER_A: [f32; 3] = [0.92, 0.92, 0.92];
/// Start/finish checker dark squares.
pub const CHECKER_B: [f32; 3] = [0.08, 0.08, 0.08];
/// Grass green (default).
pub const GRASS_A: [f32; 3] = [0.24, 0.55, 0.25];
/// Grass green dark (default).
pub const GRASS_B: [f32; 3] = [0.19, 0.47, 0.21];
/// Outer wall red (default).
pub const WALL_A: [f32; 3] = [0.80, 0.16, 0.16];
/// Outer wall white (default).
pub const WALL_B: [f32; 3] = [0.92, 0.92, 0.92];
/// Item-box cyan/gold accent.
pub const BOX_COLOR: [f32; 3] = [0.15, 0.80, 0.92];
/// Green shell color.
pub const SHELL_COLOR: [f32; 3] = [0.22, 0.84, 0.30];
/// Red homing shell color.
pub const RED_SHELL_COLOR: [f32; 3] = [0.94, 0.18, 0.18];
/// Banana peel bright yellow.
pub const BANANA_COLOR: [f32; 3] = [0.98, 0.88, 0.12];
/// Boost pad primary neon chevron color.
pub const BOOST_PAD_A: [f32; 3] = [0.12, 0.92, 1.00];
/// Boost pad secondary warm stripe color.
pub const BOOST_PAD_B: [f32; 3] = [1.00, 0.88, 0.15];

/// Per-seat kart body colors (up to 8 seats).
pub const KART_COLORS: [[f32; 3]; 8] = [
    [0.88, 0.20, 0.20],
    [0.20, 0.48, 0.90],
    [0.18, 0.74, 0.32],
    [0.94, 0.76, 0.14],
    [0.72, 0.28, 0.88],
    [0.94, 0.46, 0.14],
    [0.18, 0.82, 0.84],
    [0.88, 0.88, 0.90],
];
/// AI karts read as distinct rivals: slightly darkened seat tint.
pub const AI_DARKEN: f32 = 0.65;

/// Metres between centerline samples for the static mesh sweep.
pub const MESH_STEP: f32 = 4.0;
/// Terrain skirt extent on each side of the asphalt, in metres.
pub const GRASS_EXTENT: f32 = 44.0;
/// Outer wall height in metres.
pub const WALL_HEIGHT: f32 = 1.25;

/// Push a quad (two triangles) into `out`.
pub(crate) fn quad(
    out: &mut Vec<KartVertex>,
    a: [f32; 3],
    b: [f32; 3],
    c: [f32; 3],
    d: [f32; 3],
    color: [f32; 3],
) {
    for p in [a, b, c, c, b, d] {
        out.push(KartVertex { pos: p, color });
    }
}

/// Push an axis-aligned box into `out`: `center` is bottom-centre `[x, y, z]`.
pub(crate) fn box_at(out: &mut Vec<KartVertex>, center: [f32; 3], size: [f32; 3], color: [f32; 3]) {
    let (x, y, z) = (center[0], center[1], center[2]);
    let (sx, sy, sz) = (size[0], size[1], size[2]);
    let (x0, x1) = (x - sx / 2.0, x + sx / 2.0);
    let (y0, y1) = (y, y + sy);
    let (z0, z1) = (z - sz / 2.0, z + sz / 2.0);
    quad(out, [x0, y1, z0], [x1, y1, z0], [x0, y1, z1], [x1, y1, z1], color);
    quad(out, [x0, y0, z1], [x1, y0, z1], [x0, y1, z1], [x1, y1, z1], darken(color, 0.85));
    quad(out, [x1, y0, z0], [x0, y0, z0], [x1, y1, z0], [x0, y1, z0], darken(color, 0.85));
    quad(out, [x0, y0, z0], [x0, y0, z1], [x0, y1, z0], [x0, y1, z1], darken(color, 0.72));
    quad(out, [x1, y0, z1], [x1, y0, z0], [x1, y1, z1], [x1, y1, z0], darken(color, 0.72));
}

/// Scale RGB channels clamped to `[0, 1]`.
pub(crate) fn darken(c: [f32; 3], k: f32) -> [f32; 3] {
    [(c[0] * k).clamp(0.0, 1.0), (c[1] * k).clamp(0.0, 1.0), (c[2] * k).clamp(0.0, 1.0)]
}

/// Build the static mesh for Sunset Oval (compatibility helper).
pub fn build_track_mesh() -> Vec<KartVertex> {
    let t = track::track_by_id(0);
    build_track_mesh_for(&t)
}

/// Build the full 3D static mesh for any circuit or Battle Arena.
pub fn build_track_mesh_for(track: &Track) -> Vec<KartVertex> {
    let mut out = Vec::new();
    if track.is_arena {
        build_arena_mesh(&mut out, track);
        return out;
    }

    let mesh_step = if track.is_point_to_point() { 7.0 } else { MESH_STEP };
    let steps = (track.length / mesh_step).ceil() as usize;
    let hw = track.half_width;
    let curb_w = 1.0;

    for i in 0..steps {
        let s0 = i as f32 * mesh_step;
        let s1 = ((i + 1) as f32 * mesh_step).min(track.length);
        let p0 = track.point_at(s0);
        let p1 = track.point_at(s1);
        let biome = track.biome_at(s0);
        let is_checker = s0 < mesh_step * 2.0
            || (track.is_point_to_point() && s1 >= track.length - mesh_step * 2.0);

        if is_checker {
            let cols = 6usize;
            for c in 0..cols {
                let l0 = -hw + (2.0 * hw) * (c as f32 / cols as f32);
                let l1 = -hw + (2.0 * hw) * ((c + 1) as f32 / cols as f32);
                let col = if (i + c) % 2 == 0 { CHECKER_A } else { CHECKER_B };
                quad(
                    &mut out,
                    [p0.x + p0.nx * l0, p0.y, p0.z + p0.nz * l0],
                    [p0.x + p0.nx * l1, p0.y, p0.z + p0.nz * l1],
                    [p1.x + p1.nx * l0, p1.y, p1.z + p1.nz * l0],
                    [p1.x + p1.nx * l1, p1.y, p1.z + p1.nz * l1],
                    col,
                );
            }
        } else {
            let road_col = if biome.rainbow_road {
                rainbow_road_color(i)
            } else if i % 2 == 0 {
                biome.asphalt
            } else {
                biome.asphalt_alt
            };
            quad(
                &mut out,
                [p0.x - p0.nx * hw, p0.y, p0.z - p0.nz * hw],
                [p0.x + p0.nx * hw, p0.y, p0.z + p0.nz * hw],
                [p1.x - p1.nx * hw, p1.y, p1.z - p1.nz * hw],
                [p1.x + p1.nx * hw, p1.y, p1.z + p1.nz * hw],
                road_col,
            );
            if i % 3 == 0 {
                let sw = 0.28;
                quad(
                    &mut out,
                    [p0.x - p0.nx * sw, p0.y + 0.02, p0.z - p0.nz * sw],
                    [p0.x + p0.nx * sw, p0.y + 0.02, p0.z + p0.nz * sw],
                    [p1.x - p1.nx * sw, p1.y + 0.02, p1.z - p1.nz * sw],
                    [p1.x + p1.nx * sw, p1.y + 0.02, p1.z + p1.nz * sw],
                    biome.stripe,
                );
            }
        }

        let curb_col = if i % 2 == 0 { biome.curb_a } else { biome.curb_b };
        for side in [-1.0f32, 1.0] {
            let c0 = hw;
            let c1 = hw + curb_w;
            quad(
                &mut out,
                [p0.x + p0.nx * side * c0, p0.y + 0.02, p0.z + p0.nz * side * c0],
                [p0.x + p0.nx * side * c1, p0.y + 0.02, p0.z + p0.nz * side * c1],
                [p1.x + p1.nx * side * c0, p1.y + 0.02, p1.z + p1.nz * side * c0],
                [p1.x + p1.nx * side * c1, p1.y + 0.02, p1.z + p1.nz * side * c1],
                curb_col,
            );
        }

        for side in [-1.0f32, 1.0] {
            for band in 0..2 {
                let g0 = hw + curb_w + band as f32 * GRASS_EXTENT / 2.0;
                let g1 = hw + curb_w + (band + 1) as f32 * GRASS_EXTENT / 2.0;
                let c0 = [p0.x + p0.nx * side * g0, p0.y - 0.05, p0.z + p0.nz * side * g0];
                let d0 = [p0.x + p0.nx * side * g1, p0.y - 0.05, p0.z + p0.nz * side * g1];
                let c1 = [p1.x + p1.nx * side * g0, p1.y - 0.05, p1.z + p1.nz * side * g0];
                let d1 = [p1.x + p1.nx * side * g1, p1.y - 0.05, p1.z + p1.nz * side * g1];
                let g = if (i + band + usize::from(side > 0.0)) % 2 == 0 {
                    biome.ground_a
                } else {
                    biome.ground_b
                };
                if side > 0.0 {
                    quad(&mut out, c0, d0, c1, d1, g);
                } else {
                    quad(&mut out, d0, c0, d1, c1, g);
                }
            }
        }

        let wall_lat = hw + track::OUTER_WALL_MARGIN + 0.6;
        for side in [-1.0f32, 1.0] {
            // Leave the main guardrail open across every SplitBranch fork/merge zone on that side!
            let split_open_side = track.splits.iter().any(|b| {
                s0 >= b.start_s - 6.0 && s1 <= b.end_s + 6.0 && b.lateral_offset * side > 0.0
            });
            if split_open_side {
                continue;
            }
            let e0 = [p0.x + p0.nx * side * wall_lat, p0.y, p0.z + p0.nz * side * wall_lat];
            let e1 = [p1.x + p1.nx * side * wall_lat, p1.y, p1.z + p1.nz * side * wall_lat];
            quad(
                &mut out,
                e0,
                e1,
                [e0[0], p0.y + WALL_HEIGHT, e0[2]],
                [e1[0], p1.y + WALL_HEIGHT, e1[2]],
                curb_col,
            );
        }
    }

    // Always-on glowing chevron boost pads (lap-gated overdrive pads render dynamically).
    for pad in &track.boost_pads {
        if (pad.lap_mask & 0b111) != 0b111 {
            continue;
        }
        let stripes = 4usize;
        let seg_len = pad.length / stripes as f32;
        let hw_pad = pad.width * 0.5;
        for k in 0..stripes {
            let sa = track.advance(pad.track_s, -pad.length * 0.5 + k as f32 * seg_len);
            let sb = track.advance(sa, seg_len * 0.85);
            let pa = track.point_at(sa);
            let pb = track.point_at(sb);
            let col = if k % 2 == 0 { BOOST_PAD_A } else { BOOST_PAD_B };
            let (l0, l1) = (pad.lane - hw_pad, pad.lane + hw_pad);
            quad(
                &mut out,
                [pa.x + pa.nx * l0, pa.y + 0.04, pa.z + pa.nz * l0],
                [pa.x + pa.nx * l1, pa.y + 0.04, pa.z + pa.nz * l1],
                [pb.x + pb.nx * l0, pb.y + 0.04, pb.z + pb.nz * l0],
                [pb.x + pb.nx * l1, pb.y + 0.04, pb.z + pb.nz * l1],
                col,
            );
        }
    }

    build_split_branches_mesh(&mut out, track);
    build_point_to_point_gates(&mut out, track);
    build_ramps_mesh(&mut out, track);
    build_mag_zones_mesh(&mut out, track);
    mesh_props::build_start_gantry(&mut out, track);
    mesh_props::build_scenery_props(&mut out, track);
    out
}

/// Compatibility wrapper for `build_item_box_mesh` (single box at `y = 0`).
pub fn build_box_mesh_3d(out: &mut Vec<KartVertex>, x: f32, y: f32, z: f32, ticks: u64) {
    build_item_box_mesh(out, x, y, z, false, ticks);
}

/// Compatibility wrapper for `build_box_mesh_3d` at `y = 0`.
pub fn build_box_mesh(out: &mut Vec<KartVertex>, x: f32, z: f32, ticks: u64) {
    build_item_box_mesh(out, x, 0.0, z, false, ticks);
}

/// Compatibility wrapper for `build_shell_kind_mesh`.
pub fn build_shell_mesh_3d(
    out: &mut Vec<KartVertex>,
    x: f32,
    y: f32,
    z: f32,
    homing: bool,
    ticks: u64,
) {
    let kind = if homing { ShellKind::Red } else { ShellKind::Green };
    build_shell_kind_mesh(out, x, y, z, kind, ticks);
}

/// Compatibility wrapper for `build_shell_mesh_3d` (green shell at `y = 0`).
pub fn build_shell_mesh(out: &mut Vec<KartVertex>, x: f32, z: f32, ticks: u64) {
    build_shell_kind_mesh(out, x, 0.0, z, ShellKind::Green, ticks);
}

#[cfg(test)]
mod mesh_tests;
