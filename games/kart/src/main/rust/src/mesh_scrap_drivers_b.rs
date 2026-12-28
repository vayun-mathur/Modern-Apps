//! Procedural 3D Scraplanders species cockpit driver meshes (slots `5..10`:
//! Madrin, Rudo, Tavi, Gorda, and Tiku).

use crate::mesh::KartVertex;
use crate::mesh_driver_prims::{
    emit_box, emit_dome, emit_eye_pair, emit_front_quad, emit_hex_disc_z, emit_prism, emit_ring_y,
    emit_vinyl_head, emit_z_wedge, DriverCtx,
};

/// Slot 5 — Madrin (Persian Cat, Individual, Grid/Spire palette): plush pure-white broad feline
/// head, flat cute pink nose, tufted white cat ears, sleek narrowed eyes, and glowing electric-blue
/// high-tech collar ring.
pub(crate) fn emit_persian_cat<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (white, pink, glow, chrome, dark) = (
        c.col([0.97, 0.98, 1.00]),
        c.col([0.96, 0.62, 0.74]),
        c.col([0.14, 0.88, 1.00]),
        c.col([0.24, 0.28, 0.36]),
        c.col([0.07, 0.09, 0.14]),
    );
    // Glowing electric-blue high-tech collar ring on slate-chrome base.
    emit_box(out, put, [x, y - 0.10, z - 0.02], [0.66, 0.08, 0.60], chrome);
    emit_ring_y(out, put, [x, y - 0.04, z - 0.02], 0.38, 0.35, 0.09, glow);
    emit_box(out, put, [x, y - 0.06, z + 0.34], [0.14, 0.12, 0.07], glow);
    // Plush pure-white broad feline head + fluffy cheek ruffs.
    emit_vinyl_head(out, put, [x, y + 0.02, z], [0.64, 0.48, 0.56], white);
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.31, y + 0.06, z + 0.04],
            [0.14, 0.30],
            [s * 0.06, 0.20, 0.02],
            [0.08, 0.22],
            white,
        );
    }
    // Flat plush muzzle + cute flat pink Persian nose.
    emit_box(out, put, [x, y + 0.10, z + 0.28], [0.24, 0.13, 0.10], white);
    emit_box(out, put, [x, y + 0.15, z + 0.33], [0.11, 0.07, 0.06], pink);
    // Sleek narrowed glowing ice-blue cat eyes with vertical dark slit pupils & lashes.
    for s in [-1.0f32, 1.0] {
        let ex = x + s * 0.15;
        emit_box(out, put, [ex, y + 0.25, z + 0.28], [0.14, 0.075, 0.045], glow);
        emit_box(out, put, [ex, y + 0.32, z + 0.29], [0.16, 0.032, 0.045], dark);
        emit_front_quad(out, put, [ex, y + 0.285, z + 0.308], 0.036, 0.072, dark);
        emit_front_quad(out, put, [ex - 0.035, y + 0.30, z + 0.314], 0.03, 0.03, white);
    }
    // Tufted white cat ears with pink inner triangles & fluffy ear tufts.
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.22, y + 0.44, z - 0.02],
            [0.19, 0.14],
            [s * 0.05, 0.24, 0.0],
            [0.04, 0.04],
            white,
        );
        emit_prism(
            out,
            put,
            [x + s * 0.22, y + 0.46, z + 0.04],
            [0.11, 0.05],
            [s * 0.03, 0.15, 0.0],
            [0.02, 0.02],
            pink,
        );
        emit_prism(
            out,
            put,
            [x + s * 0.27, y + 0.65, z - 0.02],
            [0.06, 0.06],
            [s * 0.04, 0.09, 0.0],
            [0.02, 0.02],
            white,
        );
    }
}

/// Slot 6 — Rudo (Badger, Individual): bold black-and-white vertical facial stripes down a sturdy
/// wide snout, rounded ears, and heavy iron mechanic goggles.
pub(crate) fn emit_badger<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (white, dark, iron, lens) = (
        c.col([0.94, 0.93, 0.89]),
        c.col([0.11, 0.11, 0.14]),
        c.col([0.42, 0.46, 0.52]),
        c.col([0.96, 0.68, 0.16]),
    );
    // Sturdy wide white badger head.
    emit_vinyl_head(out, put, [x, y, z], [0.68, 0.50, 0.58], white);
    // Bold vertical black facial stripes flanking a crisp white central blaze!
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.19, y + 0.04, z + 0.02], [0.16, 0.46, 0.58], dark);
    }
    emit_box(out, put, [x, y + 0.06, z + 0.26], [0.14, 0.44, 0.09], white);
    // Sturdy wide tapered badger snout + chunky charcoal nose pad.
    emit_z_wedge(out, put, [x, y + 0.05, z + 0.24], [0.36, 0.20, 0.26], [0.54, 0.58], 0.0, white);
    emit_box(out, put, [x, y + 0.13, z + 0.50], [0.15, 0.10, 0.08], dark);
    // Low-set rounded badger ears (dark center with white rim).
    for s in [-1.0f32, 1.0] {
        emit_hex_disc_z(
            out,
            put,
            [x + s * 0.29, y + 0.47, z - 0.04],
            [0.12, 0.11],
            0.09,
            true,
            white,
        );
        emit_hex_disc_z(
            out,
            put,
            [x + s * 0.29, y + 0.47, z + 0.01],
            [0.08, 0.075],
            0.04,
            false,
            dark,
        );
    }
    // Heavy riveted iron mechanic goggles across brow/eyes + warm amber lenses.
    emit_box(out, put, [x, y + 0.30, z + 0.02], [0.72, 0.10, 0.60], iron);
    for s in [-1.0f32, 1.0] {
        let gx = x + s * 0.18;
        emit_hex_disc_z(out, put, [gx, y + 0.33, z + 0.31], [0.12, 0.115], 0.10, false, iron);
        emit_hex_disc_z(out, put, [gx, y + 0.33, z + 0.35], [0.08, 0.075], 0.04, false, lens);
        emit_front_quad(
            out,
            put,
            [gx - 0.025, y + 0.355, z + 0.376],
            0.036,
            0.036,
            c.col([1.0, 0.98, 0.90]),
        );
    }
    // Heavy iron wrench strapped behind shoulders.
    emit_box(out, put, [x * 0.5, 0.92, -0.49], [0.16, 0.56, 0.09], iron);
    emit_box(out, put, [x * 0.5, 1.44, -0.49], [0.30, 0.14, 0.09], iron);
}

/// Slot 7 — Tavi (Red Fox, Individual): vivid orange-crimson fox head with white cheek fluff,
/// pointed dark-tipped snout, tall triangular black-tipped fox ears, and fluttering amber scarf.
pub(crate) fn emit_red_fox<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (fox_red, cream, dark, amber) = (
        c.col([0.92, 0.34, 0.12]),
        c.col([0.97, 0.94, 0.86]),
        c.col([0.12, 0.11, 0.14]),
        c.col([0.98, 0.72, 0.16]),
    );
    // Fluttering golden-amber racer scarf around neck + dynamic streaming tail!
    emit_ring_y(out, put, [x, y - 0.08, z - 0.02], 0.33, 0.31, 0.11, amber);
    emit_prism(
        out,
        put,
        [x + 0.18, y - 0.08, z - 0.28],
        [0.18, 0.10],
        [0.12, -0.06, -0.26],
        [0.16, 0.07],
        amber,
    );
    emit_prism(
        out,
        put,
        [x + 0.30, y - 0.14, z - 0.52],
        [0.15, 0.07],
        [0.10, -0.04, -0.22],
        [0.09, 0.05],
        c.accent,
    );
    // Vivid orange-crimson vinyl fox head + flaring white cheek fluff!
    emit_vinyl_head(out, put, [x, y + 0.02, z], [0.56, 0.46, 0.54], fox_red);
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.25, y + 0.04, z + 0.08],
            [0.14, 0.28],
            [s * 0.11, 0.14, 0.04],
            [0.04, 0.18],
            cream,
        );
    }
    // Sharp pointed fox snout (vivid orange upper + cream jaw) + dark tip nose.
    emit_z_wedge(
        out,
        put,
        [x, y + 0.10, z + 0.22],
        [0.24, 0.13, 0.34],
        [0.28, 0.34],
        0.01,
        fox_red,
    );
    emit_z_wedge(out, put, [x, y + 0.04, z + 0.22], [0.22, 0.07, 0.30], [0.30, 0.38], 0.01, cream);
    emit_box(out, put, [x, y + 0.14, z + 0.56], [0.09, 0.08, 0.07], dark);
    // Expressive fox eyes with golden-amber glint & crisp white specular dots.
    emit_eye_pair(out, put, [x, y + 0.25, z + 0.27], 0.14, 0.10, dark, c.col([0.99, 0.99, 1.0]));
    for s in [-1.0f32, 1.0] {
        emit_front_quad(out, put, [x + s * 0.14, y + 0.27, z + 0.295], 0.05, 0.035, amber);
    }
    // TALL unmistakable triangular black-tipped fox ears!
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.19, y + 0.44, z - 0.02],
            [0.20, 0.14],
            [s * 0.07, 0.28, 0.0],
            [0.09, 0.08],
            fox_red,
        );
        emit_prism(
            out,
            put,
            [x + s * 0.19, y + 0.46, z + 0.04],
            [0.11, 0.05],
            [s * 0.05, 0.22, 0.0],
            [0.03, 0.02],
            cream,
        );
        emit_prism(
            out,
            put,
            [x + s * 0.26, y + 0.72, z - 0.02],
            [0.10, 0.09],
            [s * 0.03, 0.15, 0.0],
            [0.02, 0.02],
            dark,
        );
    }
}

/// Slot 8 — Gorda (Grid Patrol Hound, Act II armored hound species, Grid/Spire palette): broad
/// muscular cobalt-armored robo-hound head, metallic jaw/snout, chrome ears, glowing blue visor.
pub(crate) fn emit_grid_patrol_hound<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (cobalt, chrome, dark_metal, visor_blue, glint) = (
        c.col([0.14, 0.48, 0.88]),
        c.col([0.82, 0.86, 0.91]),
        c.col([0.14, 0.17, 0.23]),
        c.col([0.14, 0.90, 1.00]),
        c.col([0.82, 0.98, 1.00]),
    );
    // Broad muscular cobalt & chrome patrol shoulder pauldrons.
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x * 0.5 + s * 0.48, 1.06, -0.14], [0.24, 0.26, 0.56], cobalt);
        emit_box(out, put, [x * 0.5 + s * 0.50, 1.28, -0.14], [0.22, 0.07, 0.50], chrome);
    }
    // Polished chrome patrol collar ring.
    emit_ring_y(out, put, [x, y - 0.08, z - 0.02], 0.39, 0.36, 0.10, chrome);
    // Broad muscular cobalt-armored robo-hound head + chrome cheek plates.
    emit_vinyl_head(out, put, [x, y + 0.02, z], [0.70, 0.50, 0.60], cobalt);
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.34, y + 0.04, z + 0.08], [0.10, 0.24, 0.34], chrome);
    }
    // Heavy angular metallic hound snout + recessed dark nose grill + lower chrome jaw.
    emit_z_wedge(out, put, [x, y + 0.10, z + 0.24], [0.40, 0.17, 0.30], [0.64, 0.72], 0.0, chrome);
    emit_box(out, put, [x, y + 0.03, z + 0.36], [0.32, 0.09, 0.24], dark_metal);
    emit_box(out, put, [x, y + 0.16, z + 0.54], [0.16, 0.09, 0.06], dark_metal);
    // Glowing blue patrol visor stripe across brow.
    emit_box(out, put, [x, y + 0.27, z + 0.28], [0.64, 0.14, 0.10], dark_metal);
    emit_box(out, put, [x, y + 0.30, z + 0.32], [0.56, 0.075, 0.05], visor_blue);
    emit_front_quad(out, put, [x - 0.12, y + 0.34, z + 0.35], 0.14, 0.035, glint);
    // Swept-back angular chrome robo-hound ears with glowing cyan inner accents.
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.26, y + 0.46, z - 0.02],
            [0.18, 0.16],
            [s * 0.10, 0.24, -0.10],
            [0.06, 0.06],
            chrome,
        );
        emit_prism(
            out,
            put,
            [x + s * 0.26, y + 0.48, z + 0.05],
            [0.09, 0.05],
            [s * 0.06, 0.15, -0.05],
            [0.03, 0.02],
            visor_blue,
        );
    }
}

/// Slot 9 — Tiku (Scraplands Copper Critter, Act I bug/mite species): rounded bronze-copper
/// segmented carapace dome, twin curved glowing-tip antennae, big bright lime compound eyes, and
/// cute pincer mandibles.
pub(crate) fn emit_scraplands_critter<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (copper, dark_bronze, brass, lime, bright_lime, ivory) = (
        c.col([0.78, 0.43, 0.19]),
        c.col([0.44, 0.22, 0.10]),
        c.col([0.88, 0.68, 0.26]),
        c.col([0.50, 0.94, 0.20]),
        c.col([0.86, 1.00, 0.68]),
        c.col([0.92, 0.86, 0.72]),
    );
    // Rounded bronze-copper segmented carapace dome + smoothly curved octagonal segment rings!
    emit_dome(out, put, [x, y, z], [0.64, 0.48, 0.60], copper);
    emit_ring_y(out, put, [x, y + 0.16, z - 0.02], 0.335, 0.31, 0.045, dark_bronze);
    emit_ring_y(out, put, [x, y + 0.30, z - 0.03], 0.285, 0.265, 0.045, brass);
    // Big bright lime compound eyes framed in dark bronze rims with crisp specular glints!
    for s in [-1.0f32, 1.0] {
        let ex = x + s * 0.17;
        emit_hex_disc_z(out, put, [ex, y + 0.22, z + 0.27], [0.15, 0.15], 0.08, false, dark_bronze);
        emit_hex_disc_z(out, put, [ex, y + 0.22, z + 0.305], [0.115, 0.115], 0.05, false, lime);
        emit_front_quad(out, put, [ex - 0.035, y + 0.26, z + 0.338], 0.048, 0.048, bright_lime);
        emit_front_quad(out, put, [ex + 0.035, y + 0.18, z + 0.338], 0.026, 0.026, bright_lime);
    }
    // Cute inward-curving pincer mandibles beneath the face.
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.15, y + 0.02, z + 0.28],
            [0.08, 0.09],
            [-s * 0.07, 0.04, 0.18],
            [0.03, 0.04],
            ivory,
        );
    }
    // Twin 2-segment curved antennae tipped with bright glowing lime orbs!
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.16, y + 0.42, z + 0.08],
            [0.06, 0.06],
            [s * 0.10, 0.20, 0.08],
            [0.05, 0.05],
            dark_bronze,
        );
        emit_prism(
            out,
            put,
            [x + s * 0.26, y + 0.62, z + 0.16],
            [0.05, 0.05],
            [s * 0.10, 0.12, 0.14],
            [0.04, 0.04],
            dark_bronze,
        );
        emit_box(out, put, [x + s * 0.36, y + 0.70, z + 0.30], [0.12, 0.12, 0.12], lime);
    }
    // Segmented copper back carapace shell pack.
    emit_box(out, put, [x * 0.5, 0.86, -0.50], [0.54, 0.44, 0.18], copper);
    emit_box(out, put, [x * 0.5, 1.04, -0.54], [0.48, 0.08, 0.16], brass);
}
