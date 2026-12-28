//! Procedural 3D Scraplanders species cockpit driver meshes (slots `10..15`:
//! Odan, Zavi, Niru, Dagan, and Zadro).

use crate::mesh::KartVertex;
use crate::mesh_driver_prims::{
    emit_box, emit_dome, emit_eye_pair, emit_front_quad, emit_hex_disc_x, emit_hex_disc_z,
    emit_prism, emit_ring_y, emit_vinyl_head, emit_z_wedge, DriverCtx,
};

/// Slot 10 — Odan (Barn Owl, Individual): warm golden-brown owl head with unmistakable pale white
/// heart-shaped facial disc, large dark round eyes, tiny curved beak, and twin ear tufts.
pub(crate) fn emit_barn_owl<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (feather, rim, disc, dark, beak, white) = (
        c.col([0.78, 0.56, 0.24]),
        c.col([0.52, 0.32, 0.14]),
        c.col([0.98, 0.96, 0.90]),
        c.col([0.08, 0.08, 0.11]),
        c.col([0.36, 0.26, 0.16]),
        c.col([0.99, 0.99, 1.00]),
    );
    // Archivist slate cloak mantle behind shoulders.
    emit_box(out, put, [x * 0.5, 0.82, -0.44], [c.torso_w + 0.08, 0.46, 0.15], c.secondary);
    // Warm golden-brown owl vinyl head.
    emit_vinyl_head(out, put, [x, y, z], [0.60, 0.50, 0.54], feather);
    // Unmistakable heart-shaped facial disc: chestnut outer rim + pale cream-white inner heart!
    for s in [-1.0f32, 1.0] {
        emit_hex_disc_z(
            out,
            put,
            [x + s * 0.13, y + 0.27, z + 0.25],
            [0.17, 0.165],
            0.05,
            false,
            rim,
        );
        emit_hex_disc_z(
            out,
            put,
            [x + s * 0.13, y + 0.27, z + 0.275],
            [0.14, 0.135],
            0.04,
            false,
            disc,
        );
    }
    // Lower V-point completing the heart silhouette.
    emit_prism(
        out,
        put,
        [x, y + 0.03, z + 0.26],
        [0.06, 0.05],
        [0.0, 0.18, 0.0],
        [0.42, 0.05],
        rim,
    );
    emit_prism(
        out,
        put,
        [x, y + 0.055, z + 0.28],
        [0.04, 0.04],
        [0.0, 0.16, 0.0],
        [0.36, 0.04],
        disc,
    );
    // Large dark glossy round barn-owl eyes with crisp white specular dots.
    for s in [-1.0f32, 1.0] {
        let ex = x + s * 0.14;
        emit_hex_disc_z(out, put, [ex, y + 0.28, z + 0.30], [0.075, 0.08], 0.04, false, dark);
        emit_front_quad(out, put, [ex - 0.022, y + 0.305, z + 0.326], 0.034, 0.034, white);
    }
    // Tiny downward-curved owl beak nestled between the heart lobes.
    emit_z_wedge(out, put, [x, y + 0.13, z + 0.28], [0.10, 0.10, 0.14], [0.22, 0.25], -0.05, beak);
    // Twin angled golden-ochre ear tufts with dark tips.
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.23, y + 0.44, z - 0.02],
            [0.14, 0.12],
            [s * 0.09, 0.21, -0.03],
            [0.05, 0.05],
            c.accent,
        );
        emit_prism(
            out,
            put,
            [x + s * 0.32, y + 0.64, z - 0.05],
            [0.06, 0.06],
            [s * 0.04, 0.09, -0.02],
            [0.02, 0.02],
            rim,
        );
    }
}

/// Slot 11 — Zavi (Grid Pinstripe Runner, Act II sleek street-thief rodent species, Grid/Spire
/// palette): charcoal-and-white pinstriped fedora & thief mask, pointed ears, magenta neon trim.
pub(crate) fn emit_grid_pinstripe_runner<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (charcoal, dark, pale_grey, stripe_w, magenta) = (
        c.col([0.16, 0.16, 0.20]),
        c.col([0.08, 0.08, 0.11]),
        c.col([0.84, 0.86, 0.90]),
        c.col([0.96, 0.97, 0.99]),
        c.col([0.96, 0.22, 0.58]),
    );
    // Pinstriped thief jacket collar + neon-magenta lapel trim.
    emit_box(out, put, [x, y - 0.08, z - 0.02], [0.62, 0.10, 0.58], charcoal);
    emit_box(out, put, [x, y - 0.05, z + 0.27], [0.36, 0.07, 0.08], magenta);
    // Sleek charcoal rodent head + pale pointed street-thief snout + dark nose.
    emit_vinyl_head(out, put, [x, y, z], [0.52, 0.44, 0.52], charcoal);
    emit_z_wedge(
        out,
        put,
        [x, y + 0.06, z + 0.22],
        [0.24, 0.16, 0.28],
        [0.36, 0.40],
        0.0,
        pale_grey,
    );
    emit_box(out, put, [x, y + 0.11, z + 0.50], [0.09, 0.07, 0.07], dark);
    // Domino thief mask + expressive eyes with neon-magenta under-trim & white glints.
    emit_box(out, put, [x, y + 0.20, z + 0.24], [0.54, 0.14, 0.10], dark);
    emit_eye_pair(out, put, [x, y + 0.23, z + 0.29], 0.13, 0.085, magenta, stripe_w);
    // Sharp pointed rodent ears poking out prominently beside the fedora brim!
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.26, y + 0.32, z - 0.01],
            [0.16, 0.12],
            [s * 0.17, 0.28, 0.02],
            [0.03, 0.03],
            charcoal,
        );
        emit_prism(
            out,
            put,
            [x + s * 0.27, y + 0.34, z + 0.05],
            [0.09, 0.04],
            [s * 0.13, 0.20, 0.02],
            [0.02, 0.02],
            magenta,
        );
    }
    // Sleek charcoal-and-white pinstriped fedora: wide brim + tapered crown + neon-magenta band!
    emit_box(out, put, [x, y + 0.38, z + 0.04], [0.74, 0.055, 0.68], charcoal);
    emit_box(out, put, [x, y + 0.435, z], [0.50, 0.07, 0.48], magenta);
    emit_prism(
        out,
        put,
        [x, y + 0.50, z],
        [0.48, 0.46],
        [0.0, 0.22, -0.02],
        [0.36, 0.36],
        charcoal,
    );
    // Crisp white vertical pinstripes across the fedora crown & brim!
    for idx in -2i32..=2 {
        let sx = x + idx as f32 * 0.085;
        emit_front_quad(out, put, [sx, y + 0.60, z + 0.235], 0.022, 0.18, stripe_w);
    }
}

/// Slot 12 — Niru (Grid Cleaner Droid, Act II clinical-white sanitizer hover-droid species,
/// Grid/Spire palette): glossy clinical-white rounded dome head, sleek black faceplate band with
/// glowing emerald/cyan scanning eye, and floating hover-ring collar.
pub(crate) fn emit_grid_cleaner_droid<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (white, chrome, black, emerald, cyan, glint) = (
        c.col([0.96, 0.97, 0.99]),
        c.col([0.76, 0.81, 0.88]),
        c.col([0.08, 0.09, 0.12]),
        c.col([0.10, 0.90, 0.60]),
        c.col([0.36, 1.00, 0.92]),
        c.col([0.96, 1.00, 1.00]),
    );
    // Clinical-white sanitizer chest shell overlay.
    emit_box(out, put, [x * 0.5, 0.80, -0.15], [c.torso_w + 0.04, c.torso_h * 0.84, 0.58], white);
    // Floating glowing emerald/cyan hover-ring collar (visible hovering gap beneath head!).
    emit_ring_y(out, put, [x, y - 0.06, z - 0.02], 0.36, 0.34, 0.07, emerald);
    // Smooth glossy clinical-white rounded hover-droid dome head (raised slightly for hover gap).
    let dy = y + 0.05;
    emit_dome(out, put, [x, dy, z], [0.58, 0.52, 0.58], white);
    // Sleek chrome crown sensor cap + twin white/chrome side sensor pods.
    emit_box(out, put, [x, dy + 0.50, z], [0.24, 0.06, 0.24], chrome);
    for s in [-1.0f32, 1.0] {
        emit_hex_disc_x(out, put, [x + s * 0.30, dy + 0.22, z], [0.12, 0.12], 0.08, chrome);
        emit_hex_disc_x(out, put, [x + s * 0.34, dy + 0.22, z], [0.06, 0.06], 0.04, emerald);
    }
    // Sleek glossy black faceplate visor band wrapping the front of the dome.
    emit_box(out, put, [x, dy + 0.15, z + 0.24], [0.46, 0.19, 0.11], black);
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.24, dy + 0.16, z + 0.17], [0.09, 0.17, 0.16], black);
    }
    // Prominent centered glowing emerald/cyan scanning eye!
    emit_hex_disc_z(out, put, [x, dy + 0.245, z + 0.295], [0.115, 0.105], 0.045, false, emerald);
    emit_hex_disc_z(out, put, [x, dy + 0.245, z + 0.32], [0.065, 0.06], 0.03, false, cyan);
    emit_front_quad(out, put, [x - 0.025, dy + 0.27, z + 0.342], 0.032, 0.032, glint);
}

/// Slot 13 — Dagan (Junkyard Scrap Mech, Act I hulking copper scrap-grabber mech species):
/// heavy riveted rusty-copper blocky mech head, twin exhaust stacks, angled iron brow plate, and
/// glowing orange visor slit.
pub(crate) fn emit_scrap_mech<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (copper, rust, iron, dark, orange, hot) = (
        c.col([0.82, 0.36, 0.15]),
        c.col([0.62, 0.24, 0.10]),
        c.col([0.46, 0.50, 0.55]),
        c.col([0.11, 0.11, 0.14]),
        c.col([1.00, 0.56, 0.08]),
        c.col([1.00, 0.88, 0.36]),
    );
    // Heavy industrial shoulders + twin tall iron exhaust stacks clearly visible on both flanks!
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x * 0.5 + s * 0.50, 1.06, -0.20], [0.22, 0.28, 0.44], rust);
        emit_box(out, put, [x * 0.5 + s * 0.56, 1.24, -0.32], [0.15, 0.64, 0.15], iron);
        emit_box(out, put, [x * 0.5 + s * 0.56, 1.86, -0.32], [0.19, 0.07, 0.19], dark);
    }
    // Heavy riveted rusty-copper mech head.
    emit_vinyl_head(out, put, [x, y, z], [0.68, 0.54, 0.60], copper);
    // Riveted steel side plates + front rivet studs.
    for s in [-1.0f32, 1.0] {
        emit_box(out, put, [x + s * 0.35, y + 0.14, z], [0.08, 0.28, 0.36], iron);
        emit_front_quad(out, put, [x + s * 0.25, y + 0.42, z + 0.305], 0.045, 0.045, iron);
        emit_front_quad(out, put, [x + s * 0.25, y + 0.12, z + 0.305], 0.045, 0.045, iron);
    }
    // Angled overhanging heavy iron brow plate!
    emit_prism(
        out,
        put,
        [x, y + 0.42, z + 0.04],
        [0.72, 0.64],
        [0.0, 0.14, -0.06],
        [0.58, 0.50],
        iron,
    );
    // Recessed dark visor bay + bright glowing orange horizontal visor slit!
    emit_box(out, put, [x, y + 0.22, z + 0.29], [0.54, 0.15, 0.09], dark);
    emit_box(out, put, [x, y + 0.26, z + 0.33], [0.44, 0.075, 0.05], orange);
    emit_front_quad(out, put, [x, y + 0.298, z + 0.36], 0.26, 0.036, hot);
    // Heavy riveted iron jaw grill & rear power cell.
    emit_box(out, put, [x, y + 0.04, z + 0.29], [0.42, 0.13, 0.08], iron);
    emit_box(out, put, [x, y + 0.14, z - 0.34], [0.44, 0.26, 0.10], iron);
}

/// Slot 14 — Zadro (Spire Blackout Sentinel, Act III elite sentinel species, Grid/Spire palette):
/// sleek angular matte-black geometric helm traced with electric neon-green glowing edge trims and
/// twin floating shoulder fins.
pub(crate) fn emit_spire_sentinel<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    c: &DriverCtx,
) {
    let (x, y, z) = (c.lean, c.head_y, c.head_z);
    let (obsidian, slate, neon, hot_neon) = (
        c.col([0.09, 0.10, 0.13]),
        c.col([0.17, 0.19, 0.24]),
        c.col([0.02, 0.96, 0.48]),
        c.col([0.62, 1.00, 0.80]),
    );
    // Matte-black sentinel armor chest plate + glowing neon-green V-chevron.
    emit_box(
        out,
        put,
        [x * 0.5, 0.78, -0.15],
        [c.torso_w + 0.06, c.torso_h + 0.025, 0.59],
        obsidian,
    );
    emit_box(
        out,
        put,
        [x * 0.5, 0.78 + c.torso_h - 0.03, -0.15],
        [c.torso_w + 0.08, 0.04, 0.61],
        neon,
    );
    emit_front_quad(out, put, [x * 0.5, 1.10, 0.16], 0.32, 0.055, neon);
    // Twin FLOATING angular matte-black shoulder fins traced with electric neon-green edges!
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x * 0.5 + s * 0.54, 1.24, -0.18],
            [0.14, 0.34],
            [s * 0.16, 0.42, -0.10],
            [0.05, 0.18],
            obsidian,
        );
        emit_prism(
            out,
            put,
            [x * 0.5 + s * 0.57, 1.25, -0.02],
            [0.06, 0.06],
            [s * 0.16, 0.42, -0.08],
            [0.04, 0.05],
            neon,
        );
    }
    // Sleek angular matte-black geometric sentinel helm + diamond crest + tapered chin guard!
    emit_vinyl_head(out, put, [x, y + 0.02, z], [0.60, 0.50, 0.58], obsidian);
    emit_prism(
        out,
        put,
        [x, y + 0.48, z - 0.02],
        [0.44, 0.54],
        [0.0, 0.22, -0.06],
        [0.12, 0.36],
        obsidian,
    );
    emit_z_wedge(out, put, [x, y + 0.02, z + 0.20], [0.34, 0.18, 0.16], [0.42, 0.45], -0.02, slate);
    // Electric neon-green glowing edge trims: central crest ridge, angled V-visor, jaw trims!
    emit_prism(
        out,
        put,
        [x, y + 0.46, z + 0.24],
        [0.06, 0.07],
        [0.0, 0.24, -0.14],
        [0.05, 0.38],
        neon,
    );
    for s in [-1.0f32, 1.0] {
        emit_prism(
            out,
            put,
            [x + s * 0.04, y + 0.24, z + 0.29],
            [0.06, 0.06],
            [s * 0.22, 0.08, -0.03],
            [0.06, 0.06],
            neon,
        );
        emit_front_quad(out, put, [x + s * 0.14, y + 0.285, z + 0.326], 0.11, 0.028, hot_neon);
        emit_box(out, put, [x + s * 0.26, y + 0.08, z + 0.20], [0.05, 0.16, 0.22], neon);
    }
    emit_box(out, put, [x, y + 0.12, z - 0.32], [0.10, 0.36, 0.06], neon);
}
