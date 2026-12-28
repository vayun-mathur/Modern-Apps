//! Procedural 3D Scraplanders species meshes (slots `8..15`: Bulldog through Armadillo).

use crate::mesh::KartVertex;
use crate::mesh_scrap_drivers::{emit_box, emit_eyes, emit_wedge, DriverCtx};

pub(crate) fn emit_bulldog<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (tan, dark) = (c.col([0.66, 0.48, 0.34]), c.col([0.20, 0.16, 0.14]));
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x * 0.5 + s * 0.48, 1.08, -0.14], [0.24, 0.26, 0.56], c.accent);
    }
    emit_box(out, put, [x, y - 0.08, z], [0.74, 0.14, 0.66], c.secondary);
    emit_box(out, put, [x, y + 0.02, z], [0.72, 0.48, 0.58], tan);
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.36, y - 0.04, z + 0.12], [0.18, 0.24, 0.36], tan);
        emit_box(out, put, [x + s * 0.34, y + 0.44, z - 0.04], [0.16, 0.12, 0.14], dark);
    }
    emit_box(out, put, [x, y + 0.06, z + 0.32], [0.38, 0.22, 0.16], dark);
    emit_eyes(out, put, x, y + 0.30, z + 0.29, 0.17, c.col([0.96, 0.96, 0.98]));
}

pub(crate) fn emit_squirrel<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (fur, cream, copper) = (c.col([0.68, 0.44, 0.24]), c.col([0.94, 0.88, 0.76]), c.secondary);
    emit_box(out, put, [x, y, z], [0.50, 0.44, 0.50], fur);
    emit_box(out, put, [x, y + 0.04, z + 0.26], [0.24, 0.16, 0.14], cream);
    for s in [-1.0f32, 1.0] {
        emit_wedge(out, put, [x + s * 0.19, y + 0.42, z - 0.02], [0.15, 0.26, 0.12], 0.25, fur);
        emit_box(out, put, [x + s * 0.19, y + 0.64, z - 0.02], [0.10, 0.10, 0.08], c.accent);
        emit_box(out, put, [x + s * 0.14, y + 0.24, z + 0.26], [0.16, 0.16, 0.10], copper);
        emit_box(out, put, [x + s * 0.14, y + 0.27, z + 0.29], [0.10, 0.10, 0.06], c.accent);
    }
    emit_box(out, put, [x * 0.5, 0.84, -0.58], [0.32, 0.56, 0.28], fur);
    emit_box(out, put, [x * 0.5, 1.32, -0.50], [0.34, 0.26, 0.34], cream);
}

pub(crate) fn emit_barn_owl<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (feather, disc, dark) =
        (c.col([0.76, 0.56, 0.26]), c.col([0.96, 0.94, 0.88]), c.col([0.16, 0.16, 0.20]));
    emit_box(out, put, [x * 0.5, 0.82, -0.44], [c.torso_w + 0.08, 0.48, 0.16], c.secondary);
    emit_box(out, put, [x, y, z], [0.58, 0.50, 0.54], feather);
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.13, y + 0.16, z + 0.25], [0.24, 0.24, 0.08], disc);
        emit_wedge(
            out,
            put,
            [x + s * 0.24, y + 0.46, z - 0.04],
            [0.16, 0.24, 0.14],
            0.20,
            c.accent,
        );
    }
    emit_wedge(out, put, [x, y + 0.04, z + 0.25], [0.32, 0.16, 0.08], 0.30, disc);
    emit_eyes(out, put, x, y + 0.24, z + 0.29, 0.14, dark);
    emit_wedge(out, put, [x, y + 0.12, z + 0.33], [0.12, 0.12, 0.14], 0.20, dark);
}

pub(crate) fn emit_tuxedo_cat<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (onyx, white) = (c.col([0.11, 0.11, 0.14]), c.col([0.96, 0.96, 0.98]));
    emit_box(out, put, [x, y, z], [0.54, 0.46, 0.54], onyx);
    emit_box(out, put, [x, y + 0.02, z + 0.16], [0.46, 0.18, 0.26], white);
    emit_box(out, put, [x, y + 0.22, z + 0.26], [0.56, 0.14, 0.12], c.accent);
    for s in [-1.0f32, 1.0] {
        emit_wedge(out, put, [x + s * 0.20, y + 0.44, z - 0.02], [0.16, 0.26, 0.12], 0.18, onyx);
        emit_wedge(
            out,
            put,
            [x + s * 0.20, y + 0.46, z + 0.03],
            [0.09, 0.16, 0.05],
            0.20,
            c.accent,
        );
    }
    emit_box(out, put, [x * 0.5, 0.84, -0.46], [0.46, 0.14, 0.08], c.accent);
}

pub(crate) fn emit_ferret<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (cream, sable, fiber) =
        (c.col([0.92, 0.88, 0.80]), c.col([0.34, 0.24, 0.18]), c.col([0.18, 0.96, 0.44]));
    emit_box(out, put, [x, y - 0.08, z - 0.02], [0.58, 0.14, 0.56], fiber);
    emit_box(out, put, [x - 0.12, y - 0.16, z - 0.44], [0.18, 0.12, 0.46], fiber);
    emit_box(out, put, [x, y + 0.02, z], [0.48, 0.42, 0.56], cream);
    emit_box(out, put, [x, y + 0.20, z + 0.24], [0.50, 0.13, 0.12], sable);
    emit_wedge(out, put, [x, y + 0.08, z + 0.42], [0.22, 0.16, 0.34], 0.30, cream);
    emit_eyes(out, put, x, y + 0.23, z + 0.30, 0.12, c.col([0.96, 0.96, 0.98]));
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.22, y + 0.40, z - 0.04], [0.14, 0.14, 0.10], sable);
    }
}

pub(crate) fn emit_scrap_mech<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (copper, steel, glow) = (c.col([0.82, 0.36, 0.16]), c.secondary, c.col([1.00, 0.62, 0.12]));
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x * 0.5 + s * 0.48, 1.08, -0.32], [0.16, 0.48, 0.16], steel);
    }
    emit_box(out, put, [x, y, z], [0.68, 0.54, 0.62], copper);
    emit_box(out, put, [x, y + 0.54, z - 0.02], [0.56, 0.12, 0.48], steel);
    emit_box(out, put, [x, y + 0.22, z + 0.30], [0.54, 0.14, 0.08], c.col([0.12, 0.12, 0.14]));
    emit_box(out, put, [x, y + 0.25, z + 0.33], [0.42, 0.08, 0.06], glow);
    emit_box(out, put, [x, y + 0.18, z - 0.34], [0.44, 0.22, 0.08], steel);
}

pub(crate) fn emit_armadillo<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (plate, skin, neon) = (c.col([0.22, 0.24, 0.28]), c.col([0.52, 0.48, 0.44]), c.accent);
    emit_box(out, put, [x, y, z], [0.62, 0.46, 0.58], skin);
    emit_wedge(out, put, [x, y + 0.06, z + 0.40], [0.28, 0.18, 0.30], 0.32, skin);
    emit_eyes(out, put, x, y + 0.24, z + 0.29, 0.15, neon);
    emit_box(out, put, [x, y + 0.42, z + 0.02], [0.66, 0.18, 0.62], plate);
    emit_box(out, put, [x, y + 0.58, z - 0.06], [0.50, 0.14, 0.54], plate);
    emit_box(out, put, [x, y + 0.54, z - 0.02], [0.58, 0.06, 0.60], neon);
    emit_box(out, put, [x * 0.5, 0.88, -0.50], [0.64, 0.44, 0.16], plate);
    emit_box(out, put, [x * 0.5, 1.06, -0.58], [0.56, 0.07, 0.06], neon);
}
