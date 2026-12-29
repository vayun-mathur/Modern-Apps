//! Procedural 3D Scraplanders species cockpit driver meshes (`0..15`).
//!
//! Slots `0..5` live here (Kado, Mida, Korva, Pando, Vadi); slots `5..10` live in
//! `mesh_scrap_drivers_b` and slots `10..15` in `mesh_scrap_drivers_c`. Every driver
//! uses the shared vinyl-toy proportion grammar from `mesh_driver_prims`.

use crate::build_parts::{DriverSpec, DriverSpecies, WeightClass};
use crate::mesh::KartVertex;
use crate::mesh_driver_prims::{
    emit_box, emit_eye_pair, emit_front_quad, emit_hex_disc_x, emit_hex_disc_z, emit_prism,
    emit_ring_y, emit_vinyl_head, emit_z_wedge, ghost_tint, DriverCtx,
};
use crate::mesh_scrap_drivers_b::{
    emit_badger, emit_grid_patrol_hound, emit_persian_cat, emit_red_fox, emit_scraplands_critter,
};
use crate::mesh_scrap_drivers_c::{
    emit_barn_owl, emit_grid_cleaner_droid, emit_grid_pinstripe_runner, emit_scrap_mech,
    emit_spire_sentinel,
};

/// Build the procedural 3D Scraplanders character seated behind the steering wheel,
/// articulated by the live physics-driven [`crate::driver_anim::DriverAnimPose`].
pub fn build_scrap_driver_mesh<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    driver: &DriverSpec,
    is_ghost: bool,
    steer: f32,
    pose: crate::driver_anim::DriverAnimPose,
) {
    let lean = steer.clamp(-1.0, 1.0) * 0.06;
    let (w_scale, h_scale) = match driver.weight_class {
        WeightClass::Light => (0.90, 0.94),
        WeightClass::Medium => (1.00, 1.00),
        WeightClass::Heavy => (1.14, 1.06),
    };
    let torso_w = 0.74 * w_scale;
    let torso_h = 0.50 * h_scale;
    let head_y = 0.78 + torso_h + 0.04;
    let head_z = -0.10;
    let torso_pivot = [0.0, 0.78, -0.16];
    let torso_put = |lx: f32, ly: f32, lz: f32| -> [f32; 3] {
        let p = crate::driver_anim::rotate_proc_point(
            [lx, ly + pose.torso_bounce, lz],
            torso_pivot,
            pose.torso_yaw,
            pose.torso_pitch,
            pose.torso_roll,
        );
        put(p[0], p[1], p[2])
    };
    let arm_x = torso_w * 0.5 + 0.09;
    let arm_l_pivot = [-arm_x, 0.98, -0.10];
    let arm_r_pivot = [arm_x, 0.98, -0.10];
    let arm_l_put = |lx: f32, ly: f32, lz: f32| -> [f32; 3] {
        let p = crate::driver_anim::rotate_proc_arm(
            [lx, ly, lz],
            arm_l_pivot,
            pose.arm_l_pitch,
            pose.arm_l_yaw,
            pose.arm_l_roll,
        );
        torso_put(p[0], p[1], p[2])
    };
    let arm_r_put = |lx: f32, ly: f32, lz: f32| -> [f32; 3] {
        let p = crate::driver_anim::rotate_proc_arm(
            [lx, ly, lz],
            arm_r_pivot,
            pose.arm_r_pitch,
            pose.arm_r_yaw,
            pose.arm_r_roll,
        );
        torso_put(p[0], p[1], p[2])
    };
    let head_pivot = [0.0, head_y, head_z];
    let species_put = |lx: f32, ly: f32, lz: f32| -> [f32; 3] {
        // Points above the collar articulate with the head; trailing scarf/back tails sway;
        // torso-level armor/coats/backpacks stay anchored to the torso!
        let p = if ly >= head_y - 0.06 {
            crate::driver_anim::rotate_proc_point(
                [lx, ly, lz],
                head_pivot,
                pose.head_yaw,
                pose.head_pitch,
                pose.head_roll,
            )
        } else if lz < -0.24 && ly >= head_y - 0.24 {
            crate::driver_anim::rotate_proc_point(
                [lx, ly, lz],
                [0.0, head_y - 0.08, -0.22],
                pose.tail_yaw,
                -pose.tail_pitch,
                0.0,
            )
        } else {
            [lx, ly, lz]
        };
        torso_put(p[0], p[1], p[2])
    };

    let ctx = DriverCtx {
        lean,
        head_y,
        head_z,
        torso_w,
        torso_h,
        accent: ghost_tint(driver.accent, is_ghost),
        secondary: ghost_tint(driver.secondary, is_ghost),
        is_ghost,
    };

    // Unified chunky vinyl-toy cockpit torso + articulated left/right steering arms.
    emit_box(out, &torso_put, [lean * 0.5, 0.78, -0.16], [torso_w, torso_h, 0.56], ctx.accent);
    emit_box(
        out,
        &torso_put,
        [lean * 0.5, 0.78 + torso_h - 0.09, -0.16],
        [torso_w + 0.05, 0.095, 0.58],
        ctx.secondary,
    );
    emit_box(out, &arm_l_put, [-arm_x + lean * 0.4, 0.96, 0.15], [0.17, 0.16, 0.54], ctx.accent);
    emit_box(out, &arm_l_put, [-0.24 + lean, 0.96, 0.43], [0.14, 0.13, 0.14], ctx.secondary);
    emit_box(out, &arm_r_put, [arm_x + lean * 0.4, 0.96, 0.15], [0.17, 0.16, 0.54], ctx.accent);
    emit_box(out, &arm_r_put, [0.24 + lean, 0.96, 0.43], [0.14, 0.13, 0.14], ctx.secondary);

    match driver.species {
        DriverSpecies::Raccoon => emit_raccoon(out, &species_put, &ctx),
        DriverSpecies::LabRat => emit_lab_rat(out, &species_put, &ctx),
        DriverSpecies::Crow => emit_crow(out, &species_put, &ctx),
        DriverSpecies::Pigeon => emit_pigeon(out, &species_put, &ctx),
        DriverSpecies::Opossum => emit_opossum(out, &species_put, &ctx),
        DriverSpecies::PersianCat => emit_persian_cat(out, &species_put, &ctx),
        DriverSpecies::Badger => emit_badger(out, &species_put, &ctx),
        DriverSpecies::RedFox => emit_red_fox(out, &species_put, &ctx),
        DriverSpecies::GridPatrolHound => emit_grid_patrol_hound(out, &species_put, &ctx),
        DriverSpecies::ScraplandsCritter => emit_scraplands_critter(out, &species_put, &ctx),
        DriverSpecies::BarnOwl => emit_barn_owl(out, &species_put, &ctx),
        DriverSpecies::GridPinstripeRunner => emit_grid_pinstripe_runner(out, &species_put, &ctx),
        DriverSpecies::GridCleanerDroid => emit_grid_cleaner_droid(out, &species_put, &ctx),
        DriverSpecies::ScrapMech => emit_scrap_mech(out, &species_put, &ctx),
        DriverSpecies::SpireSentinel => emit_spire_sentinel(out, &species_put, &ctx),
        DriverSpecies::YuuAvatar => emit_raccoon(out, &species_put, &ctx),
    }
}

/// Slot 0 — Kado (Raccoon, Individual): gray-brown fur, bold charcoal bandit mask with bright
/// white eye dots, dark snout + nose, pointed banded ears, teal scarf, and curved trash-lid shield.
fn emit_raccoon<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (fur, mask, pale, teal, steel) = (
        c.col([0.55, 0.50, 0.45]),
        c.col([0.12, 0.12, 0.15]),
        c.col([0.90, 0.88, 0.84]),
        c.secondary,
        c.col([0.62, 0.66, 0.72]),
    );
    // Teal wrap-around scarf + fluttering tail.
    emit_ring_y(out, put, [x, y - 0.08, z - 0.02], 0.34, 0.32, 0.11, teal);
    emit_prism(
        out,
        put,
        [x - 0.24, y - 0.06, z - 0.26],
        [0.14, 0.10],
        [-0.08, -0.14, -0.22],
        [0.12, 0.06],
        teal,
    );
    // Gray-brown vinyl raccoon head + pale cheek fluff.
    emit_vinyl_head(out, put, [x, y, z], [0.60, 0.48, 0.56], fur);
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.26, y + 0.04, z + 0.08],
            [0.12, 0.26],
            [s * 0.06, 0.16, 0.02],
            [0.08, 0.20],
            pale,
        );
    }
    // Bold dark-charcoal bandit eye mask + pale brow highlight + bright white eye dots.
    emit_box(out, put, [x, y + 0.20, z + 0.25], [0.58, 0.17, 0.12], mask);
    emit_box(out, put, [x, y + 0.37, z + 0.24], [0.46, 0.05, 0.09], pale);
    for s in [-1.0f32, 1.0] {
        let ex = x + s * 0.14;
        emit_box(out, put, [ex, y + 0.24, z + 0.30], [0.11, 0.10, 0.04], c.col([0.99, 0.99, 1.0]));
        emit_front_quad(out, put, [ex + s * 0.012, y + 0.285, z + 0.326], 0.042, 0.048, mask);
        emit_front_quad(
            out,
            put,
            [ex - 0.022, y + 0.312, z + 0.332],
            0.030,
            0.030,
            c.col([1.0, 1.0, 1.0]),
        );
    }
    // Tapered pale snout + dark nose bridge & nose tip.
    emit_z_wedge(out, put, [x, y + 0.05, z + 0.22], [0.28, 0.17, 0.26], [0.50, 0.55], 0.01, pale);
    emit_box(out, put, [x, y + 0.13, z + 0.48], [0.11, 0.08, 0.07], mask);
    // Pointed banded raccoon ears.
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.21, y + 0.42, z - 0.02],
            [0.18, 0.14],
            [s * 0.06, 0.25, 0.0],
            [0.04, 0.04],
            mask,
        );
        emit_prism(
            out,
            put,
            [x + s * 0.21, y + 0.44, z + 0.04],
            [0.10, 0.05],
            [s * 0.04, 0.17, 0.0],
            [0.02, 0.02],
            pale,
        );
        emit_front_quad(out, put, [x + s * 0.23, y + 0.56, z + 0.06], 0.10, 0.035, fur);
    }
    // Curved round trash-lid shield emblem strapped high on Kado's back (peeks over shoulders!).
    emit_hex_disc_z(out, put, [x * 0.5, 1.32, -0.49], [0.42, 0.40], 0.09, true, steel);
    emit_hex_disc_z(out, put, [x * 0.5, 1.32, -0.54], [0.26, 0.25], 0.06, false, teal);
    emit_box(out, put, [x * 0.5, 1.26, -0.58], [0.14, 0.12, 0.06], c.accent);
    emit_box(out, put, [x * 0.5, 1.68, -0.49], [0.18, 0.07, 0.06], steel);
}

/// Slot 1 — Mida (Lab Rat, Individual): bright white snouted head with pink nose, two BIG round
/// pink-lined ears, crisp mint surgical mask, and medical cross visor cap.
fn emit_lab_rat<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (white, pink, mint, cross_red, dark) = (
        c.col([0.96, 0.97, 0.96]),
        c.col([0.96, 0.58, 0.68]),
        c.col([0.20, 0.86, 0.80]),
        c.col([0.92, 0.20, 0.24]),
        c.col([0.10, 0.08, 0.12]),
    );
    // Crisp white lab coat overlay over torso.
    emit_box(out, put, [x * 0.5, 0.78, -0.15], [c.torso_w + 0.04, c.torso_h * 0.86, 0.58], white);
    // Bright white vinyl rat head + tapered snout + bright pink nose.
    emit_vinyl_head(out, put, [x, y, z], [0.54, 0.46, 0.54], white);
    emit_z_wedge(out, put, [x, y + 0.06, z + 0.22], [0.24, 0.17, 0.30], [0.36, 0.42], 0.0, white);
    emit_box(out, put, [x, y + 0.11, z + 0.52], [0.10, 0.08, 0.08], pink);
    // Two BIG unmistakable round pink-lined rat ears!
    for s in [-1.0f32, 1.0] {
        emit_hex_disc_z(
            out,
            put,
            [x + s * 0.32, y + 0.42, z - 0.04],
            [0.21, 0.21],
            0.09,
            true,
            white,
        );
        emit_hex_disc_z(
            out,
            put,
            [x + s * 0.32, y + 0.42, z + 0.015],
            [0.14, 0.14],
            0.04,
            false,
            pink,
        );
    }
    // Expressive dark rat eyes with specular dots.
    emit_eye_pair(out, put, [x, y + 0.24, z + 0.27], 0.13, 0.10, dark, c.col([0.99, 0.99, 1.0]));
    // Crisp mint surgical mask wrapped across lower snout & cheeks + ear loops.
    emit_box(out, put, [x, y + 0.05, z + 0.31], [0.34, 0.14, 0.15], mint);
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.24, y + 0.10, z + 0.16], [0.08, 0.06, 0.24], mint);
    }
    // Medic cap + mint visor brim + bold red medical cross (+) emblem on front!
    emit_box(out, put, [x, y + 0.44, z - 0.02], [0.46, 0.12, 0.44], white);
    emit_box(out, put, [x, y + 0.40, z + 0.26], [0.48, 0.06, 0.20], mint);
    emit_front_quad(out, put, [x, y + 0.50, z + 0.215], 0.11, 0.036, cross_red);
    emit_front_quad(out, put, [x, y + 0.50, z + 0.218], 0.036, 0.11, cross_red);
}

/// Slot 2 — Korva (Crow, Individual): sleek glossy black-violet bird head, long sharp golden-black
/// curved beak, feathered head crest, and amber optic goggles.
fn emit_crow<F: Fn(f32, f32, f32) -> [f32; 3]>(out: &mut Vec<KartVertex>, put: &F, c: &DriverCtx) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (plum, sheen, beak_gold, beak_dark, amber, brass) = (
        c.col([0.13, 0.10, 0.21]),
        c.col([0.36, 0.22, 0.62]),
        c.col([0.92, 0.72, 0.20]),
        c.col([0.16, 0.14, 0.18]),
        c.col([1.00, 0.70, 0.14]),
        c.col([0.84, 0.66, 0.24]),
    );
    // Feathered violet collar ruff.
    emit_box(out, put, [x, y - 0.06, z - 0.02], [0.60, 0.11, 0.56], sheen);
    // Sleek glossy black-violet bird head.
    emit_vinyl_head(out, put, [x, y, z], [0.52, 0.46, 0.54], plum);
    // Sweeping feathered head crest (3 layered violet-black spikes).
    emit_prism(
        out,
        put,
        [x, y + 0.43, z - 0.04],
        [0.16, 0.24],
        [0.0, 0.22, -0.22],
        [0.05, 0.08],
        sheen,
    );
    emit_prism(
        out,
        put,
        [x, y + 0.38, z - 0.16],
        [0.20, 0.18],
        [0.0, 0.14, -0.26],
        [0.06, 0.06],
        plum,
    );
    emit_prism(
        out,
        put,
        [x, y + 0.26, z - 0.24],
        [0.24, 0.14],
        [0.0, 0.06, -0.20],
        [0.08, 0.05],
        sheen,
    );
    // Long sharp golden-black curved crow beak (upper golden base -> dark hooked tip + lower jaw).
    emit_z_wedge(
        out,
        put,
        [x, y + 0.10, z + 0.22],
        [0.20, 0.16, 0.24],
        [0.62, 0.65],
        -0.02,
        beak_gold,
    );
    emit_z_wedge(
        out,
        put,
        [x, y + 0.11, z + 0.44],
        [0.13, 0.10, 0.22],
        [0.16, 0.22],
        -0.08,
        beak_dark,
    );
    emit_z_wedge(
        out,
        put,
        [x, y + 0.06, z + 0.24],
        [0.15, 0.07, 0.28],
        [0.25, 0.30],
        -0.02,
        beak_dark,
    );
    // Amber optic goggles with brass strap & twin glowing round lenses.
    emit_box(out, put, [x, y + 0.28, z - 0.02], [0.56, 0.08, 0.56], brass);
    for s in [-1.0f32, 1.0] {
        let gx = x + s * 0.14;
        emit_hex_disc_z(out, put, [gx, y + 0.30, z + 0.28], [0.11, 0.11], 0.09, false, brass);
        emit_hex_disc_z(out, put, [gx, y + 0.30, z + 0.315], [0.075, 0.075], 0.04, false, amber);
        emit_front_quad(
            out,
            put,
            [gx - 0.025, y + 0.325, z + 0.34],
            0.036,
            0.036,
            c.col([1.0, 0.98, 0.90]),
        );
    }
}

/// Slot 3 — Pando (Pigeon, Individual): plump blue-gray pigeon head with iridescent teal-purple
/// neck collar band, orange beak, and chunky cyan-brass radio headphones + tall antenna.
fn emit_pigeon<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (grey, teal, violet, beak, white, dark) = (
        c.col([0.56, 0.62, 0.70]),
        c.col([0.10, 0.76, 0.68]),
        c.col([0.54, 0.26, 0.80]),
        c.col([0.96, 0.54, 0.14]),
        c.col([0.96, 0.97, 0.98]),
        c.col([0.09, 0.09, 0.12]),
    );
    // Iridescent teal + royal-purple pigeon neck collar bands.
    emit_ring_y(out, put, [x, y - 0.10, z], 0.36, 0.34, 0.09, violet);
    emit_box(out, put, [x, y - 0.02, z], [0.64, 0.09, 0.60], teal);
    // Plump blue-gray vinyl pigeon head.
    emit_vinyl_head(out, put, [x, y + 0.04, z], [0.62, 0.48, 0.58], grey);
    // Tapered orange pigeon beak + white cere bridge.
    emit_z_wedge(out, put, [x, y + 0.14, z + 0.26], [0.20, 0.14, 0.25], [0.24, 0.30], -0.02, beak);
    emit_box(out, put, [x, y + 0.26, z + 0.31], [0.15, 0.06, 0.10], white);
    // Expressive pigeon eyes (warm orange outer iris + dark pupil + specular dot).
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.16, y + 0.27, z + 0.28], [0.13, 0.13, 0.04], beak);
    }
    emit_eye_pair(out, put, [x, y + 0.29, z + 0.30], 0.16, 0.085, dark, white);
    // Chunky cyan-brass radio headphones + tall antenna + glowing signal beacon!
    emit_box(out, put, [x, y + 0.54, z - 0.02], [0.76, 0.10, 0.16], c.accent);
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.36, y + 0.34, z - 0.02], [0.09, 0.24, 0.14], c.accent);
        emit_hex_disc_x(out, put, [x + s * 0.38, y + 0.28, z - 0.02], [0.18, 0.18], 0.14, c.accent);
        emit_hex_disc_x(
            out,
            put,
            [x + s * 0.45, y + 0.28, z - 0.02],
            [0.10, 0.10],
            0.06,
            c.secondary,
        );
    }
    emit_box(out, put, [x + 0.44, y + 0.44, z - 0.05], [0.06, 0.56, 0.06], c.secondary);
    emit_box(out, put, [x + 0.44, y + 0.98, z - 0.05], [0.13, 0.13, 0.13], c.accent);
}

/// Slot 4 — Vadi (Opossum, Individual): pale cream face with pointed pink-tipped snout, dark
/// charcoal rounded ears, and draped reflective silver Mylar shroud/hood.
fn emit_opossum<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (cream, dark, pink, mylar, bright_mylar) = (
        c.col([0.95, 0.92, 0.87]),
        c.col([0.14, 0.14, 0.18]),
        c.col([0.96, 0.54, 0.65]),
        c.col([0.82, 0.87, 0.94]),
        c.col([0.96, 0.98, 1.00]),
    );
    // Draped reflective silver Mylar shroud/hood with sculpted tapered folds & shoulder mantle!
    emit_prism(
        out,
        put,
        [x, y - 0.07, z - 0.18],
        [0.76, 0.42],
        [0.0, 0.57, 0.06],
        [0.54, 0.42],
        mylar,
    );
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.35, y - 0.07, z - 0.04],
            [0.16, 0.44],
            [-s * 0.09, 0.53, 0.04],
            [0.08, 0.38],
            mylar,
        );
    }
    emit_prism(
        out,
        put,
        [x, y + 0.44, z - 0.04],
        [0.62, 0.60],
        [0.0, 0.15, -0.02],
        [0.36, 0.44],
        bright_mylar,
    );
    emit_box(out, put, [x, y + 0.43, z + 0.24], [0.56, 0.05, 0.06], c.accent);
    // Pale cream opossum face tucked cleanly inside the silver Mylar hood.
    emit_vinyl_head(out, put, [x, y + 0.03, z + 0.04], [0.48, 0.42, 0.46], cream);
    // Pointed pink-tipped opossum snout.
    emit_z_wedge(out, put, [x, y + 0.08, z + 0.24], [0.24, 0.17, 0.32], [0.28, 0.34], 0.0, cream);
    emit_box(out, put, [x, y + 0.13, z + 0.55], [0.09, 0.08, 0.08], pink);
    // Nocturnal dark eyes with crisp white specular dots.
    emit_eye_pair(out, put, [x, y + 0.25, z + 0.28], 0.12, 0.10, dark, bright_mylar);
    // Dark charcoal rounded opossum ears peeking out above the Mylar cowl.
    for s in [-1.0f32, 1.0] {
        emit_hex_disc_z(
            out,
            put,
            [x + s * 0.25, y + 0.56, z - 0.02],
            [0.14, 0.15],
            0.08,
            true,
            dark,
        );
        emit_hex_disc_z(
            out,
            put,
            [x + s * 0.25, y + 0.56, z + 0.025],
            [0.08, 0.09],
            0.03,
            false,
            pink,
        );
    }
}
