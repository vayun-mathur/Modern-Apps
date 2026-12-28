//! Trackside 3D scenery props and start/finish gantry arch.
//!
//! Flat-shaded low-poly silhouettes built from quads/boxes/pyramids so every
//! circuit has unmistakable visual landmarks while keeping static vertex counts
//! lightweight for mobile Vulkan and GLES GPUs.

use crate::mesh::{box_at, darken, quad, KartVertex};
use crate::track::{PropKind, Track, TrackPoint};

/// Emit a 4-sided pyramid with base centred at `base` (`[x, y, z]`), width `w`, height `h`.
fn pyramid_at(out: &mut Vec<KartVertex>, base: [f32; 3], w: f32, h: f32, color: [f32; 3]) {
    let (x, y, z) = (base[0], base[1], base[2]);
    let hw = w * 0.5;
    let apex = [x, y + h, z];
    let c0 = [x - hw, y, z - hw];
    let c1 = [x + hw, y, z - hw];
    let c2 = [x + hw, y, z + hw];
    let c3 = [x - hw, y, z + hw];
    let faces = [
        ([c0, c1, apex], color),
        ([c1, c2, apex], darken(color, 0.86)),
        ([c2, c3, apex], darken(color, 0.78)),
        ([c3, c0, apex], darken(color, 0.90)),
    ];
    for (tri, col) in faces {
        let n = crate::mesh::tri_normal(tri[0], tri[1], tri[2]);
        for pos in tri {
            out.push(KartVertex::flat(pos, n, col));
        }
    }
}

/// Emit the overhead start/finish banner gantry spanning the asphalt at `s = 0`.
pub fn build_start_gantry(out: &mut Vec<KartVertex>, track: &Track) {
    let p = track.point_at(0.0);
    let span = track.half_width + 1.4;
    let pillar_h = 6.8;
    let banner_h = 1.6;
    let post_col = [0.85, 0.86, 0.90];
    let banner_a = [0.95, 0.95, 0.95];
    let banner_b = [0.10, 0.10, 0.12];
    let accent = track.theme.curb_a;

    // Left and right support pillars.
    for side in [-1.0f32, 1.0] {
        let px = p.x + p.nx * side * span;
        let pz = p.z + p.nz * side * span;
        box_at(out, [px, p.y, pz], [0.9, pillar_h, 0.9], post_col);
        box_at(out, [px, p.y + pillar_h, pz], [1.2, 0.5, 1.2], accent);
    }

    // Overhead checkered beam (8 alternating segments across the road).
    let segs = 8usize;
    let y_bot = p.y + pillar_h - banner_h;
    let y_top = p.y + pillar_h;
    let depth = 0.45;
    for i in 0..segs {
        let f0 = -span + (2.0 * span) * (i as f32 / segs as f32);
        let f1 = -span + (2.0 * span) * ((i + 1) as f32 / segs as f32);
        let col = if i % 2 == 0 { banner_a } else { banner_b };
        for d in [-depth, depth] {
            let a0 = [p.x + p.nx * f0 + p.tx * d, y_bot, p.z + p.nz * f0 + p.tz * d];
            let b0 = [p.x + p.nx * f1 + p.tx * d, y_bot, p.z + p.nz * f1 + p.tz * d];
            let a1 = [p.x + p.nx * f0 + p.tx * d, y_top, p.z + p.nz * f0 + p.tz * d];
            let b1 = [p.x + p.nx * f1 + p.tx * d, y_top, p.z + p.nz * f1 + p.tz * d];
            quad(out, a0, b0, a1, b1, col);
        }
        // Accent top trim strip.
        let t0 = [p.x + p.nx * f0 - p.tx * depth, y_top, p.z + p.nz * f0 - p.tz * depth];
        let t1 = [p.x + p.nx * f1 - p.tx * depth, y_top, p.z + p.nz * f1 - p.tz * depth];
        let t2 = [p.x + p.nx * f0 + p.tx * depth, y_top, p.z + p.nz * f0 + p.tz * depth];
        let t3 = [p.x + p.nx * f1 + p.tx * depth, y_top, p.z + p.nz * f1 + p.tz * depth];
        quad(out, t0, t1, t2, t3, accent);
    }
}

/// Emit themed trackside scenery props spaced along both sides of `track`.
pub fn build_scenery_props(out: &mut Vec<KartVertex>, track: &Track) {
    let spacing = if track.is_point_to_point() { 54.0 } else { 38.0 };
    let count = (track.length / spacing).floor() as usize;
    let offset_base = track.half_width + 11.0;
    for i in 0..count {
        let s = i as f32 * spacing + 14.0;
        if s >= track.length - 12.0 {
            continue;
        }
        let side = if i % 2 == 0 { 1.0 } else { -1.0 };
        let hits_split = track
            .splits
            .iter()
            .any(|b| s >= b.start_s - 12.0 && s <= b.end_s + 12.0 && b.lateral_offset * side > 0.0);
        if hits_split {
            continue;
        }
        let p = track.point_at(s);
        let biome = track.biome_at(s);
        let extra = ((i * 7) % 5) as f32 * 2.2;
        let lat = side * (offset_base + extra);
        emit_prop(out, &p, lat, biome.prop_kind, biome.prop_primary, biome.prop_secondary, i);
    }
}

fn emit_prop(
    out: &mut Vec<KartVertex>,
    p: &TrackPoint,
    lat: f32,
    kind: PropKind,
    primary: [f32; 3],
    secondary: [f32; 3],
    seed: usize,
) {
    let x = p.x + p.nx * lat;
    let y = p.y - 0.05;
    let z = p.z + p.nz * lat;
    let scale = 0.85 + (seed % 4) as f32 * 0.14;
    match kind {
        PropKind::Pine => {
            box_at(out, [x, y, z], [0.8 * scale, 2.2 * scale, 0.8 * scale], secondary);
            pyramid_at(out, [x, y + 1.8 * scale, z], 4.2 * scale, 4.4 * scale, primary);
            pyramid_at(
                out,
                [x, y + 4.0 * scale, z],
                3.0 * scale,
                3.4 * scale,
                darken(primary, 1.12),
            );
        }
        PropKind::SnowPine => {
            box_at(out, [x, y, z], [0.8 * scale, 2.0 * scale, 0.8 * scale], [0.35, 0.24, 0.16]);
            pyramid_at(out, [x, y + 1.6 * scale, z], 4.4 * scale, 4.2 * scale, primary);
            pyramid_at(out, [x, y + 4.2 * scale, z], 2.8 * scale, 3.0 * scale, secondary);
        }
        PropKind::Palm => {
            box_at(out, [x, y, z], [0.75 * scale, 5.4 * scale, 0.75 * scale], secondary);
            let top = y + 5.2 * scale;
            box_at(out, [x, top, z], [4.6 * scale, 0.65 * scale, 1.3 * scale], primary);
            box_at(
                out,
                [x, top, z],
                [1.3 * scale, 0.65 * scale, 4.6 * scale],
                darken(primary, 0.92),
            );
        }
        PropKind::Cactus => {
            box_at(out, [x, y, z], [1.1 * scale, 4.6 * scale, 1.1 * scale], primary);
            box_at(
                out,
                [x + 1.1 * scale, y + 2.0 * scale, z],
                [1.2 * scale, 0.8 * scale, 0.8 * scale],
                primary,
            );
            box_at(
                out,
                [x + 1.5 * scale, y + 2.4 * scale, z],
                [0.75 * scale, 1.7 * scale, 0.75 * scale],
                darken(primary, 0.92),
            );
            // Red mesa rock beside every third cactus.
            if seed % 3 == 0 {
                box_at(out, [x - 3.5, y, z], [3.6, 5.5 * scale, 3.6], secondary);
            }
        }
        PropKind::Sakura => {
            box_at(out, [x, y, z], [0.9 * scale, 3.0 * scale, 0.9 * scale], secondary);
            box_at(out, [x, y + 2.8 * scale, z], [4.4 * scale, 2.4 * scale, 4.4 * scale], primary);
            box_at(
                out,
                [x, y + 4.8 * scale, z],
                [2.8 * scale, 1.4 * scale, 2.8 * scale],
                [0.99, 0.80, 0.88],
            );
        }
        PropKind::Tower => {
            box_at(out, [x, y, z], [2.4 * scale, 3.5 * scale, 2.4 * scale], secondary);
            box_at(out, [x, y + 3.5 * scale, z], [2.0 * scale, 2.8 * scale, 2.0 * scale], primary);
            box_at(
                out,
                [x, y + 6.3 * scale, z],
                [1.6 * scale, 1.2 * scale, 1.6 * scale],
                [1.0, 0.94, 0.60],
            );
        }
        PropKind::Volcano => {
            pyramid_at(out, [x, y, z], 5.2 * scale, 7.6 * scale, primary);
            box_at(
                out,
                [x, y + 6.2 * scale, z],
                [1.3 * scale, 1.2 * scale, 1.3 * scale],
                secondary,
            );
        }
        PropKind::NeonPylon => {
            let col = if seed % 2 == 0 { primary } else { secondary };
            box_at(out, [x, y, z], [1.0, 7.5 * scale, 1.0], [0.16, 0.16, 0.24]);
            box_at(out, [x, y + 2.2 * scale, z], [1.3, 0.7, 1.3], col);
            box_at(out, [x, y + 5.6 * scale, z], [1.5, 1.4, 1.5], col);
        }
        PropKind::Crystal => {
            let col = if seed % 2 == 0 { primary } else { secondary };
            pyramid_at(out, [x, y + 1.2, z], 2.8 * scale, 6.2 * scale, col);
            box_at(out, [x, y, z], [2.4 * scale, 1.2, 2.4 * scale], darken(col, 0.7));
        }
        PropKind::PrismArch => {
            let col = if seed % 2 == 0 { primary } else { secondary };
            box_at(out, [x, y, z], [1.4 * scale, 7.2 * scale, 1.4 * scale], col);
            pyramid_at(out, [x, y + 7.2 * scale, z], 2.4 * scale, 2.8 * scale, [1.0, 0.92, 0.30]);
        }
        PropKind::SolarRing => {
            box_at(out, [x, y, z], [1.8 * scale, 5.2 * scale, 1.8 * scale], secondary);
            box_at(out, [x, y + 5.2 * scale, z], [3.6 * scale, 3.2 * scale, 0.9 * scale], primary);
        }
    }
}
