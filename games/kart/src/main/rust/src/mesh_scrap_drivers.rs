//! Procedural 3D Scraplanders species cockpit driver meshes (`0..15`).
//!
//! Each of the 15 original Scraplanders drivers receives distinct, recognizable 3D
//! animal or mech head geometry, ears/beaks/snouts, and iconic back/brow accessories
//! visible from both the rear chase camera and oncoming/look-back angles.

use crate::build_parts::{DriverSpec, DriverSpecies, WeightClass};
use crate::mesh::{darken, quad, KartVertex};
use crate::mesh_scrap_drivers_b::{
    emit_armadillo, emit_barn_owl, emit_bulldog, emit_ferret, emit_scrap_mech, emit_squirrel,
    emit_tuxedo_cat,
};

fn tint(col: [f32; 3], is_ghost: bool) -> [f32; 3] {
    if !is_ghost {
        return col;
    }
    [col[0] * 0.35 + 0.48, col[1] * 0.35 + 0.62, col[2] * 0.35 + 0.65]
}

/// Shared cockpit geometry coordinates & palette for one Scraplanders driver.
pub(crate) struct DriverCtx {
    pub lean: f32,
    pub head_y: f32,
    pub head_z: f32,
    pub torso_w: f32,
    pub torso_h: f32,
    pub accent: [f32; 3],
    pub secondary: [f32; 3],
    pub is_ghost: bool,
}

impl DriverCtx {
    pub(crate) fn col(&self, rgb: [f32; 3]) -> [f32; 3] {
        tint(rgb, self.is_ghost)
    }
}

/// Build the procedural 3D Scraplanders character seated behind the steering wheel.
pub fn build_scrap_driver_mesh<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    driver: &DriverSpec,
    is_ghost: bool,
    steer: f32,
) {
    let lean = steer.clamp(-1.0, 1.0) * 0.06;
    let (w_scale, h_scale) = match driver.weight_class {
        WeightClass::Light => (0.88, 0.92),
        WeightClass::Medium => (1.00, 1.00),
        WeightClass::Heavy => (1.16, 1.08),
    };
    let torso_w = 0.74 * w_scale;
    let torso_h = 0.50 * h_scale;
    let ctx = DriverCtx {
        lean,
        head_y: 0.78 + torso_h + 0.04,
        head_z: -0.10,
        torso_w,
        torso_h,
        accent: tint(driver.accent, is_ghost),
        secondary: tint(driver.secondary, is_ghost),
        is_ghost,
    };

    // Shared cockpit torso + arms reaching forward to the steering wheel.
    emit_box(out, put, [lean * 0.5, 0.78, -0.16], [torso_w, torso_h, 0.58], ctx.accent);
    emit_box(
        out,
        put,
        [lean * 0.5, 0.78 + torso_h - 0.10, -0.16],
        [torso_w + 0.05, 0.10, 0.60],
        ctx.secondary,
    );
    let arm_x = torso_w * 0.5 + 0.09;
    emit_box(out, put, [-arm_x + lean * 0.4, 0.96, 0.15], [0.17, 0.16, 0.54], ctx.accent);
    emit_box(out, put, [arm_x + lean * 0.4, 0.96, 0.15], [0.17, 0.16, 0.54], ctx.accent);
    emit_box(out, put, [-0.24 + lean, 0.96, 0.43], [0.14, 0.13, 0.14], ctx.secondary);
    emit_box(out, put, [0.24 + lean, 0.96, 0.43], [0.14, 0.13, 0.14], ctx.secondary);

    match driver.species {
        DriverSpecies::Raccoon => emit_raccoon(out, put, &ctx),
        DriverSpecies::LabRat => emit_lab_rat(out, put, &ctx),
        DriverSpecies::Crow => emit_crow(out, put, &ctx),
        DriverSpecies::Pigeon => emit_pigeon(out, put, &ctx),
        DriverSpecies::Opossum => emit_opossum(out, put, &ctx),
        DriverSpecies::PersianCat => emit_persian_cat(out, put, &ctx),
        DriverSpecies::Badger => emit_badger(out, put, &ctx),
        DriverSpecies::RedFox => emit_red_fox(out, put, &ctx),
        DriverSpecies::Bulldog => emit_bulldog(out, put, &ctx),
        DriverSpecies::Squirrel => emit_squirrel(out, put, &ctx),
        DriverSpecies::BarnOwl => emit_barn_owl(out, put, &ctx),
        DriverSpecies::TuxedoCat => emit_tuxedo_cat(out, put, &ctx),
        DriverSpecies::Ferret => emit_ferret(out, put, &ctx),
        DriverSpecies::ScrapMech => emit_scrap_mech(out, put, &ctx),
        DriverSpecies::Armadillo => emit_armadillo(out, put, &ctx),
        DriverSpecies::YuuAvatar => emit_raccoon(out, put, &ctx),
    }
}

pub(crate) fn emit_eyes<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    x: f32,
    y: f32,
    z: f32,
    spread: f32,
    col: [f32; 3],
) {
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * spread, y, z], [0.09, 0.08, 0.05], col);
    }
}

fn emit_raccoon<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (fur, mask, pale, steel) = (
        c.col([0.52, 0.48, 0.45]),
        c.col([0.14, 0.14, 0.16]),
        c.col([0.86, 0.84, 0.80]),
        c.col([0.62, 0.66, 0.70]),
    );
    emit_box(out, put, [x, y, z], [0.60, 0.48, 0.56], fur);
    emit_box(out, put, [x, y + 0.20, z + 0.24], [0.62, 0.16, 0.14], mask);
    emit_eyes(out, put, x, y + 0.24, z + 0.30, 0.14, c.col([0.96, 0.90, 0.35]));
    emit_wedge(out, put, [x, y + 0.06, z + 0.38], [0.30, 0.18, 0.28], 0.45, pale);
    emit_box(out, put, [x, y + 0.12, z + 0.52], [0.10, 0.08, 0.08], mask);
    for s in [-1.0f32, 1.0] {
        emit_wedge(out, put, [x + s * 0.22, y + 0.46, z - 0.02], [0.18, 0.24, 0.14], 0.22, mask);
        emit_wedge(out, put, [x + s * 0.22, y + 0.48, z + 0.03], [0.10, 0.16, 0.06], 0.25, pale);
    }
    // Iconic trash-lid shield crest strapped to Kado's back.
    emit_box(out, put, [x * 0.5, 0.86, -0.50], [0.62, 0.54, 0.10], steel);
    emit_box(out, put, [x * 0.5, 0.96, -0.56], [0.38, 0.34, 0.08], c.secondary);
    emit_box(out, put, [x * 0.5, 1.06, -0.60], [0.16, 0.14, 0.06], c.accent);
}

fn emit_lab_rat<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (fur, pink, visor) =
        (c.col([0.92, 0.92, 0.90]), c.col([0.94, 0.62, 0.68]), c.col([0.18, 0.92, 0.86]));
    emit_box(
        out,
        put,
        [x * 0.5, 0.78, -0.15],
        [c.torso_w + 0.04, c.torso_h * 0.85, 0.60],
        c.secondary,
    );
    emit_box(out, put, [x, y, z], [0.50, 0.44, 0.54], fur);
    emit_wedge(out, put, [x, y + 0.06, z + 0.40], [0.24, 0.18, 0.32], 0.30, fur);
    emit_box(out, put, [x, y + 0.10, z + 0.56], [0.09, 0.08, 0.08], pink);
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.30, y + 0.34, z - 0.06], [0.28, 0.28, 0.10], fur);
        emit_box(out, put, [x + s * 0.30, y + 0.38, z - 0.01], [0.18, 0.18, 0.06], pink);
    }
    emit_box(out, put, [x, y + 0.22, z + 0.24], [0.54, 0.15, 0.14], visor);
    emit_box(out, put, [x, y + 0.26, z - 0.06], [0.54, 0.08, 0.54], c.accent);
}

fn emit_crow<F: Fn(f32, f32, f32) -> [f32; 3]>(out: &mut Vec<KartVertex>, put: &F, c: &DriverCtx) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (plum, beak, lens) =
        (c.col([0.16, 0.12, 0.24]), c.col([0.92, 0.72, 0.18]), c.col([0.28, 0.90, 0.96]));
    emit_box(out, put, [x, y, z], [0.50, 0.46, 0.54], plum);
    emit_wedge(out, put, [x, y + 0.42, z - 0.14], [0.24, 0.22, 0.42], 0.35, c.accent);
    emit_box(out, put, [x, y + 0.28, z - 0.34], [0.26, 0.20, 0.16], plum);
    emit_wedge(out, put, [x, y + 0.08, z + 0.44], [0.20, 0.18, 0.40], 0.18, beak);
    emit_box(out, put, [x, y + 0.26, z - 0.04], [0.54, 0.09, 0.56], c.secondary);
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.14, y + 0.22, z + 0.27], [0.16, 0.15, 0.09], c.secondary);
        emit_box(out, put, [x + s * 0.14, y + 0.24, z + 0.30], [0.10, 0.10, 0.06], lens);
    }
}

fn emit_pigeon<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (grey, neck, beak) =
        (c.col([0.52, 0.56, 0.62]), c.col([0.14, 0.62, 0.58]), c.col([0.86, 0.58, 0.24]));
    emit_box(out, put, [x, y - 0.06, z], [0.58, 0.16, 0.56], neck);
    emit_box(out, put, [x, y + 0.04, z], [0.58, 0.46, 0.56], grey);
    emit_wedge(out, put, [x, y + 0.12, z + 0.38], [0.22, 0.16, 0.28], 0.25, beak);
    emit_eyes(out, put, x, y + 0.26, z + 0.27, 0.16, c.col([0.98, 0.62, 0.14]));
    emit_box(out, put, [x, y + 0.50, z - 0.02], [0.80, 0.11, 0.16], c.accent);
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.38, y + 0.16, z - 0.02], [0.20, 0.32, 0.28], c.accent);
        emit_box(out, put, [x + s * 0.46, y + 0.22, z - 0.02], [0.06, 0.18, 0.18], c.secondary);
    }
    emit_box(out, put, [x + 0.44, y + 0.48, z - 0.06], [0.06, 0.52, 0.06], c.secondary);
    emit_box(out, put, [x + 0.44, y + 0.98, z - 0.06], [0.12, 0.12, 0.12], c.accent);
}

fn emit_opossum<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (pale, dark, pink) =
        (c.col([0.86, 0.86, 0.88]), c.col([0.22, 0.22, 0.26]), c.col([0.94, 0.56, 0.64]));
    emit_box(out, put, [x, y - 0.08, z - 0.14], [0.68, 0.62, 0.52], c.secondary);
    emit_box(out, put, [x, y + 0.48, z - 0.06], [0.64, 0.12, 0.62], c.secondary);
    emit_box(out, put, [x, y + 0.46, z + 0.22], [0.64, 0.08, 0.08], c.accent);
    emit_box(out, put, [x, y + 0.04, z + 0.06], [0.46, 0.42, 0.44], pale);
    emit_wedge(out, put, [x, y + 0.08, z + 0.40], [0.24, 0.18, 0.34], 0.24, pale);
    emit_box(out, put, [x, y + 0.12, z + 0.57], [0.09, 0.08, 0.08], pink);
    emit_eyes(out, put, x, y + 0.26, z + 0.28, 0.12, dark);
    for s in [-1.0f32, 1.0] {
        emit_wedge(out, put, [x + s * 0.24, y + 0.56, z - 0.04], [0.16, 0.20, 0.10], 0.35, dark);
    }
}

fn emit_persian_cat<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (white, pink, glow) =
        (c.col([0.96, 0.97, 0.99]), c.col([0.96, 0.70, 0.78]), c.col([0.22, 0.88, 1.00]));
    emit_box(out, put, [x, y - 0.08, z - 0.02], [0.68, 0.14, 0.64], glow);
    emit_box(out, put, [x, y + 0.02, z], [0.62, 0.48, 0.56], white);
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.34, y + 0.06, z + 0.04], [0.14, 0.24, 0.32], white);
        emit_wedge(out, put, [x + s * 0.22, y + 0.48, z - 0.02], [0.18, 0.22, 0.14], 0.20, white);
        emit_wedge(out, put, [x + s * 0.22, y + 0.49, z + 0.03], [0.10, 0.14, 0.06], 0.22, pink);
    }
    emit_eyes(out, put, x, y + 0.26, z + 0.28, 0.15, glow);
    emit_box(out, put, [x, y + 0.14, z + 0.30], [0.12, 0.08, 0.08], pink);
}

fn emit_badger<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (white, dark, iron) = (c.col([0.92, 0.91, 0.88]), c.col([0.14, 0.14, 0.16]), c.secondary);
    emit_box(out, put, [x, y, z], [0.68, 0.50, 0.60], white);
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.20, y + 0.04, z], [0.18, 0.48, 0.62], dark);
        emit_box(out, put, [x + s * 0.28, y + 0.46, z - 0.04], [0.16, 0.14, 0.12], dark);
    }
    emit_wedge(out, put, [x, y + 0.06, z + 0.38], [0.34, 0.20, 0.26], 0.50, white);
    emit_box(out, put, [x, y + 0.34, z + 0.02], [0.72, 0.10, 0.62], iron);
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.18, y + 0.30, z + 0.33], [0.18, 0.16, 0.10], iron);
        emit_box(out, put, [x + s * 0.18, y + 0.33, z + 0.36], [0.11, 0.10, 0.06], c.accent);
    }
    emit_box(out, put, [x * 0.5, 0.90, -0.50], [0.18, 0.48, 0.10], iron);
}

fn emit_red_fox<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (red, cream, dark) =
        (c.col([0.86, 0.28, 0.16]), c.col([0.96, 0.92, 0.84]), c.col([0.14, 0.12, 0.14]));
    emit_box(out, put, [x, y - 0.08, z - 0.04], [0.60, 0.14, 0.58], c.accent);
    emit_box(out, put, [x + 0.10, y - 0.18, z - 0.44], [0.24, 0.14, 0.42], c.secondary);
    emit_box(out, put, [x, y + 0.02, z], [0.54, 0.44, 0.54], red);
    emit_box(out, put, [x, y + 0.02, z + 0.10], [0.58, 0.16, 0.36], cream);
    emit_wedge(out, put, [x, y + 0.08, z + 0.40], [0.24, 0.18, 0.34], 0.22, red);
    emit_box(out, put, [x, y + 0.12, z + 0.56], [0.09, 0.08, 0.08], dark);
    emit_eyes(out, put, x, y + 0.24, z + 0.27, 0.14, c.secondary);
    for s in [-1.0f32, 1.0] {
        emit_wedge(out, put, [x + s * 0.20, y + 0.44, z - 0.02], [0.20, 0.36, 0.14], 0.16, red);
        emit_wedge(out, put, [x + s * 0.20, y + 0.68, z - 0.02], [0.10, 0.14, 0.10], 0.18, dark);
    }
}

pub(crate) fn emit_box<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    size: [f32; 3],
    color: [f32; 3],
) {
    emit_wedge(out, put, center, size, 1.0, color);
}

/// Tapered prism (wider base, narrower top) for stylized animal ears, beaks, snouts, and crests.
pub(crate) fn emit_wedge<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    size: [f32; 3],
    top_scale: f32,
    color: [f32; 3],
) {
    let (cx, cy, cz) = (center[0], center[1], center[2]);
    let (hx, sy, hz) = (size[0] * 0.5, size[1], size[2] * 0.5);
    let (tx, tz) = (hx * top_scale, hz * top_scale);
    let b0 = put(cx - hx, cy, cz - hz);
    let b1 = put(cx + hx, cy, cz - hz);
    let b2 = put(cx - hx, cy, cz + hz);
    let b3 = put(cx + hx, cy, cz + hz);
    let t0 = put(cx - tx, cy + sy, cz - tz);
    let t1 = put(cx + tx, cy + sy, cz - tz);
    let t2 = put(cx - tx, cy + sy, cz + tz);
    let t3 = put(cx + tx, cy + sy, cz + tz);
    quad(out, t0, t1, t2, t3, color);
    quad(out, b2, b3, t2, t3, darken(color, 0.90));
    quad(out, b1, b0, t1, t0, darken(color, 0.85));
    quad(out, b0, b2, t0, t2, darken(color, 0.76));
    quad(out, b3, b1, t3, t1, darken(color, 0.76));
}
