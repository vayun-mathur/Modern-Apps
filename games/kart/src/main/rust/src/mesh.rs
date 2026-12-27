//! Track + kart + item meshes: flat-shaded vertex-color triangles, no textures.
//!
//! Static circuit geometry (`build_track_mesh_for`) is swept in 3D along any
//! [`Track`] centerline: elevated asphalt with alternating speed strips, dashed
//! centerline markings, rumble curbs, outer guardrails, themed terrain skirts,
//! glowing boost pads, overhead start/finish gantry, and trackside props.
//! Dynamic geometry (detailed karts with spoiler/helmet/sparks/boost flames,
//! spinning item boxes, green/red shells, and banana peels) uploads every frame.

use crate::mesh_props;
use crate::track::{self, Track};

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

/// Build the full 3D static mesh for any [`Track`]: asphalt, start checker,
/// dashed centerline, rumble curbs, outer guardrails, terrain skirts, boost
/// pads, start/finish gantry arch, and trackside scenery props.
pub fn build_track_mesh_for(track: &Track) -> Vec<KartVertex> {
    let mut out = Vec::new();
    let steps = (track.length / MESH_STEP).ceil() as usize;
    let hw = track.half_width;
    let curb_w = 1.0;
    let theme = track.theme;

    for i in 0..steps {
        let s0 = i as f32 * MESH_STEP;
        let s1 = ((i + 1) as f32 * MESH_STEP).min(track.length);
        let p0 = track.point_at(s0);
        let p1 = track.point_at(s1);

        // Asphalt quad (checkerboard at the start/finish line, alternating subtle tone elsewhere).
        if s0 < MESH_STEP * 2.0 {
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
            let road_col = if i % 2 == 0 { theme.asphalt } else { theme.asphalt_alt };
            quad(
                &mut out,
                [p0.x - p0.nx * hw, p0.y, p0.z - p0.nz * hw],
                [p0.x + p0.nx * hw, p0.y, p0.z + p0.nz * hw],
                [p1.x - p1.nx * hw, p1.y, p1.z - p1.nz * hw],
                [p1.x + p1.nx * hw, p1.y, p1.z + p1.nz * hw],
                road_col,
            );
            // Dashed center lane stripe every other quad.
            if i % 3 == 0 {
                let sw = 0.28;
                quad(
                    &mut out,
                    [p0.x - p0.nx * sw, p0.y + 0.02, p0.z - p0.nz * sw],
                    [p0.x + p0.nx * sw, p0.y + 0.02, p0.z + p0.nz * sw],
                    [p1.x - p1.nx * sw, p1.y + 0.02, p1.z - p1.nz * sw],
                    [p1.x + p1.nx * sw, p1.y + 0.02, p1.z + p1.nz * sw],
                    theme.stripe,
                );
            }
        }

        // Rumble curbs (flat alternating red/white strips along asphalt edges).
        let curb_col = if i % 2 == 0 { theme.curb_a } else { theme.curb_b };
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

        // Terrain skirts: 2 bands per side, checkerboarded for strong speed sense.
        for side in [-1.0f32, 1.0] {
            for band in 0..2 {
                let g0 = hw + curb_w + band as f32 * GRASS_EXTENT / 2.0;
                let g1 = hw + curb_w + (band + 1) as f32 * GRASS_EXTENT / 2.0;
                let c0 = [p0.x + p0.nx * side * g0, p0.y - 0.05, p0.z + p0.nz * side * g0];
                let d0 = [p0.x + p0.nx * side * g1, p0.y - 0.05, p0.z + p0.nz * side * g1];
                let c1 = [p1.x + p1.nx * side * g0, p1.y - 0.05, p1.z + p1.nz * side * g0];
                let d1 = [p1.x + p1.nx * side * g1, p1.y - 0.05, p1.z + p1.nz * side * g1];
                let g = if (i + band + usize::from(side > 0.0)) % 2 == 0 {
                    theme.ground_a
                } else {
                    theme.ground_b
                };
                if side > 0.0 {
                    quad(&mut out, c0, d0, c1, d1, g);
                } else {
                    quad(&mut out, d0, c0, d1, c1, g);
                }
            }
        }

        // Outer safety guardrails beyond the off-road shoulder.
        let wall_lat = hw + track::OUTER_WALL_MARGIN + 0.6;
        for side in [-1.0f32, 1.0] {
            let e0 = [p0.x + p0.nx * side * wall_lat, p0.y, p0.z + p0.nz * side * wall_lat];
            let e1 = [p1.x + p1.nx * side * wall_lat, p1.y, p1.z + p1.nz * side * wall_lat];
            let f0 = [e0[0], p0.y + WALL_HEIGHT, e0[2]];
            let f1 = [e1[0], p1.y + WALL_HEIGHT, e1[2]];
            quad(&mut out, e0, e1, f0, f1, curb_col);
        }
    }

    // Glowing chevron boost pads embedded on the track.
    for pad in &track.boost_pads {
        let stripes = 4usize;
        let seg_len = pad.length / stripes as f32;
        let hw_pad = pad.width * 0.5;
        for k in 0..stripes {
            let sa = track.advance(pad.track_s, -pad.length * 0.5 + k as f32 * seg_len);
            let sb = track.advance(sa, seg_len * 0.85);
            let pa = track.point_at(sa);
            let pb = track.point_at(sb);
            let col = if k % 2 == 0 { BOOST_PAD_A } else { BOOST_PAD_B };
            let l0 = pad.lane - hw_pad;
            let l1 = pad.lane + hw_pad;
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

    mesh_props::build_start_gantry(&mut out, track);
    mesh_props::build_scenery_props(&mut out, track);
    out
}

/// Placement, identity, and animation state for one kart in [`build_kart_mesh`].
#[derive(Clone, Copy, Debug)]
pub struct KartMeshSpec {
    /// World X of the kart centre.
    pub x: f32,
    /// World Y elevation of the track underneath.
    pub y: f32,
    /// World Z of the kart centre.
    pub z: f32,
    /// Heading in radians.
    pub yaw: f32,
    /// Seat index (selects body colour).
    pub seat: usize,
    /// AI karts use a slightly darkened body colour.
    pub ai: bool,
    /// Extra rotation in radians (spin-out animation).
    pub spin: f32,
    /// Active speed boost (stretch + exhaust flames).
    pub boost: bool,
    /// Active drift mini-turbo tier (0 = none, 1 = blue sparks, 2 = orange sparks).
    pub drift_tier: u8,
    /// Active Invincibility Star (rainbow cycling glow).
    pub star: bool,
    /// Visual front-wheel steering angle `-1..1`.
    pub steer: f32,
    /// Frame tick counter for animated sparks/flames/star shimmer.
    pub ticks: u64,
}

/// Build one detailed 3D kart mesh from `spec` into `out`.
pub fn build_kart_mesh(out: &mut Vec<KartVertex>, spec: KartMeshSpec) {
    let KartMeshSpec { x, y, z, yaw, seat, ai, spin, boost, drift_tier, star, steer, ticks } = spec;
    let mut color =
        if star { star_rainbow_color(ticks) } else { KART_COLORS[seat % KART_COLORS.len()] };
    if ai && !star {
        color = darken(color, AI_DARKEN);
    }
    let yaw = yaw + spin;
    let (fx, fz) = (yaw.sin(), -yaw.cos());
    let (rx, rz) = (-fz, fx);
    let put = |lx: f32, ly: f32, lz: f32| -> [f32; 3] {
        [x + rx * lx + fx * lz, y + ly, z + rz * lx + fz * lz]
    };
    let stretch = if boost || star { 1.10 } else { 1.0 };

    // Main chassis body.
    emit_oriented_box(out, &put, [0.0, 0.30, -0.05], [1.62, 0.50, 2.30 * stretch], color);
    // Tapered front nose bumper.
    emit_oriented_box(
        out,
        &put,
        [0.0, 0.28, 1.32 * stretch],
        [1.10, 0.34, 0.65],
        darken(color, 0.92),
    );
    // Rear spoiler wing & twin uprights.
    let wing_col = if star { [1.0, 0.96, 0.35] } else { [0.94, 0.94, 0.96] };
    emit_oriented_box(out, &put, [0.0, 1.08, -1.10 * stretch], [1.68, 0.14, 0.42], wing_col);
    emit_oriented_box(
        out,
        &put,
        [-0.55, 0.78, -1.05 * stretch],
        [0.16, 0.32, 0.24],
        [0.16, 0.16, 0.18],
    );
    emit_oriented_box(
        out,
        &put,
        [0.55, 0.78, -1.05 * stretch],
        [0.16, 0.32, 0.24],
        [0.16, 0.16, 0.18],
    );

    // Driver torso + helmet.
    let suit = darken(color, 0.58);
    emit_oriented_box(out, &put, [0.0, 0.80, -0.15], [0.76, 0.52, 0.68], suit);
    let helmet = if ai { [0.90, 0.90, 0.92] } else { [0.98, 0.96, 0.92] };
    emit_oriented_box(out, &put, [0.0, 1.30, -0.10], [0.58, 0.48, 0.58], helmet);
    // Visor across the front of the helmet.
    emit_oriented_box(out, &put, [0.0, 1.44, 0.18], [0.46, 0.18, 0.10], [0.10, 0.16, 0.28]);

    // Four wheels (front wheels slightly narrower + offset laterally with visual steering).
    let wheel = [0.10, 0.10, 0.11];
    let steer_shift = steer.clamp(-1.0, 1.0) * 0.10;
    for &(wx, wz, is_front) in
        &[(-0.88, -0.82, false), (0.88, -0.82, false), (-0.84, 0.88, true), (0.84, 0.88, true)]
    {
        let sx = if is_front { 0.38 } else { 0.48 };
        let sy = if is_front { 0.48 } else { 0.56 };
        let c = put(wx + if is_front { steer_shift } else { 0.0 }, 0.0, wz * stretch);
        box_at(out, c, [sx, sy, 0.48], wheel);
    }

    // Twin boost exhaust flames behind rear pipes when boosting or Star active.
    if boost || star {
        let flicker = 0.75 + 0.35 * ((ticks as f32 * 0.9).sin().abs());
        let flame = if star { [1.0, 0.95, 0.35] } else { [1.0, 0.54, 0.10] };
        for ex in [-0.36f32, 0.36] {
            let c = put(ex, 0.36, -1.45 * stretch);
            box_at(out, c, [0.28, 0.28, 0.65 * flicker], flame);
        }
    }

    // Drift mini-turbo spark plumes behind the rear wheels.
    if drift_tier > 0 {
        let spark_col = if drift_tier >= 2 { [1.0, 0.56, 0.08] } else { [0.16, 0.82, 1.0] };
        let pulse = 0.22 + 0.16 * ((ticks as f32 * 0.7).sin().abs());
        for sx in [-0.90f32, 0.90] {
            let c = put(sx, 0.12, -1.25 * stretch);
            box_at(out, c, [pulse, pulse, pulse * 1.4], spark_col);
        }
    }
}

/// Emit an oriented box in kart-local coordinates using closure `put(lx, ly, lz)`.
fn emit_oriented_box<F>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    size: [f32; 3],
    color: [f32; 3],
) where
    F: Fn(f32, f32, f32) -> [f32; 3],
{
    let (cx, cy, cz) = (center[0], center[1], center[2]);
    let (hx, sy, hz) = (size[0] * 0.5, size[1], size[2] * 0.5);
    let b0 = put(cx - hx, cy, cz - hz);
    let b1 = put(cx + hx, cy, cz - hz);
    let b2 = put(cx - hx, cy, cz + hz);
    let b3 = put(cx + hx, cy, cz + hz);
    let t0 = put(cx - hx, cy + sy, cz - hz);
    let t1 = put(cx + hx, cy + sy, cz - hz);
    let t2 = put(cx - hx, cy + sy, cz + hz);
    let t3 = put(cx + hx, cy + sy, cz + hz);
    quad(out, t0, t1, t2, t3, color);
    quad(out, b2, b3, t2, t3, darken(color, 0.90));
    quad(out, b1, b0, t1, t0, darken(color, 0.85));
    quad(out, b0, b2, t0, t2, darken(color, 0.76));
    quad(out, b3, b1, t3, t1, darken(color, 0.76));
}

fn star_rainbow_color(ticks: u64) -> [f32; 3] {
    let t = ticks as f32 * 0.25;
    [0.55 + 0.45 * t.sin(), 0.55 + 0.45 * (t + 2.094).sin(), 0.55 + 0.45 * (t + 4.188).sin()]
}

/// Build one spinning floating item box at `(x, y, z)`.
pub fn build_box_mesh_3d(out: &mut Vec<KartVertex>, x: f32, y: f32, z: f32, ticks: u64) {
    let bob = y + 0.9 + 0.25 * ((ticks as f32 / 24.0).sin());
    box_at(out, [x, bob, z], [1.25, 1.25, 1.25], BOX_COLOR);
    box_at(out, [x, bob + 0.22, z], [0.72, 0.80, 1.38], [1.0, 0.88, 0.22]);
}

/// Compatibility wrapper for `build_box_mesh_3d` at `y = 0`.
pub fn build_box_mesh(out: &mut Vec<KartVertex>, x: f32, z: f32, ticks: u64) {
    build_box_mesh_3d(out, x, 0.0, z, ticks);
}

/// Build one domed shell projectile (green or red homing) at `(x, y, z)`.
pub fn build_shell_mesh_3d(
    out: &mut Vec<KartVertex>,
    x: f32,
    y: f32,
    z: f32,
    homing: bool,
    _ticks: u64,
) {
    let col = if homing { RED_SHELL_COLOR } else { SHELL_COLOR };
    // White lower rim + colored upper dome.
    box_at(out, [x, y + 0.18, z], [1.05, 0.24, 1.05], [0.95, 0.95, 0.92]);
    box_at(out, [x, y + 0.42, z], [0.85, 0.52, 0.85], col);
}

/// Compatibility wrapper for `build_shell_mesh_3d` (green shell at `y = 0`).
pub fn build_shell_mesh(out: &mut Vec<KartVertex>, x: f32, z: f32, ticks: u64) {
    build_shell_mesh_3d(out, x, 0.0, z, false, ticks);
}

/// Build one banana peel hazard sitting on the road at `(x, y, z)`.
pub fn build_banana_mesh(out: &mut Vec<KartVertex>, x: f32, y: f32, z: f32) {
    box_at(out, [x, y + 0.02, z], [0.95, 0.24, 0.95], BANANA_COLOR);
    box_at(out, [x, y + 0.26, z], [0.56, 0.58, 0.56], BANANA_COLOR);
    box_at(out, [x, y + 0.84, z], [0.22, 0.22, 0.22], [0.35, 0.22, 0.08]);
}

#[cfg(test)]
mod mesh_tests;
#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn all_twelve_track_meshes_are_valid_and_within_vertex_budget() {
        for id in 0..track::TRACK_COUNT {
            let t = track::track_by_id(id);
            let mesh = build_track_mesh_for(&t);
            assert!(!mesh.is_empty(), "track {id} mesh empty");
            assert_eq!(mesh.len() % 3, 0, "track {id} triangle aligned");
            assert!(mesh.len() < 90_000, "track {id} ({}) too large: {} verts", t.name, mesh.len());
            for v in &mesh {
                assert!(v.pos.iter().all(|c| c.is_finite()));
                assert!(v.color.iter().all(|c| (0.0..=1.0).contains(c)));
            }
        }
    }

    #[test]
    fn kart_mesh_has_body_spoiler_driver_wheels_and_effects() {
        let mut plain = Vec::new();
        build_kart_mesh(
            &mut plain,
            KartMeshSpec {
                x: 0.0,
                y: 0.0,
                z: 0.0,
                yaw: 0.0,
                seat: 0,
                ai: false,
                spin: 0.0,
                boost: false,
                drift_tier: 0,
                star: false,
                steer: 0.0,
                ticks: 0,
            },
        );
        assert!(plain.len() >= 250, "verts={}", plain.len());

        let mut decked = Vec::new();
        build_kart_mesh(
            &mut decked,
            KartMeshSpec {
                x: 0.0,
                y: 3.0,
                z: 0.0,
                yaw: 0.5,
                seat: 1,
                ai: false,
                spin: 0.2,
                boost: true,
                drift_tier: 2,
                star: true,
                steer: -0.6,
                ticks: 42,
            },
        );
        assert!(decked.len() > plain.len(), "boost + drift sparks add extra geometry");
    }
}
