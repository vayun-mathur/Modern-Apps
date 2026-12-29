//! Dynamic 3D meshes for original Kado-universe items: Kado Tokens, Double Item Boxes,
//! Bumper Discs, Seeker Drones, Sky Strikers, Slime Pods, Spark Mines, Shock Rings,
//! and moving track hazards.

use crate::items::{BlastRing, ShellKind};
use crate::mesh::{
    box_at, quad, KartVertex, BANANA_COLOR, BOX_COLOR, RED_SHELL_COLOR, SHELL_COLOR,
};

/// Sky Striker cobalt thunder-orb color.
pub const BLUE_SHELL_COLOR: [f32; 3] = [0.12, 0.42, 0.98];
/// Spinning brushed-gold Kado Token color.
pub const COIN_COLOR: [f32; 3] = [1.00, 0.84, 0.14];

/// Build one floating single or double item box at `(x, y, z)`.
pub fn build_item_box_mesh(
    out: &mut Vec<KartVertex>,
    x: f32,
    y: f32,
    z: f32,
    is_double: bool,
    ticks: u64,
) {
    let bob = y + 0.9 + 0.25 * ((ticks as f32 / 24.0).sin());
    if is_double {
        box_at(out, [x - 0.55, bob, z], [1.05, 1.05, 1.05], [0.96, 0.26, 0.80]);
        box_at(out, [x + 0.55, bob + 0.18, z], [1.05, 1.05, 1.05], BOX_COLOR);
        box_at(out, [x, bob + 0.22, z], [1.55, 0.55, 0.55], [1.0, 0.90, 0.22]);
    } else {
        box_at(out, [x, bob, z], [1.25, 1.25, 1.25], BOX_COLOR);
        box_at(out, [x, bob + 0.22, z], [0.72, 0.80, 1.38], [1.0, 0.88, 0.22]);
    }
}

/// Build one spinning gold Kado Token with embossed K-crest bar at `(x, y, z)`.
pub fn build_coin_mesh(out: &mut Vec<KartVertex>, x: f32, y: f32, z: f32, ticks: u64) {
    let angle = ticks as f32 * 0.10;
    let w = (0.18 + 0.58 * angle.cos().abs()).clamp(0.18, 0.76);
    let d = (0.18 + 0.58 * angle.sin().abs()).clamp(0.18, 0.76);
    let bob = y + 0.65 + 0.14 * (angle * 0.7).sin();
    box_at(out, [x, bob, z], [w, 0.82, d], COIN_COLOR);
    box_at(out, [x, bob + 0.18, z], [w * 0.58, 0.44, d * 0.58], [1.0, 0.95, 0.58]);
}

/// Build one original Kado projectile: emerald Bumper Disc, crimson Seeker Drone,
/// or cobalt winged Sky Striker.
pub fn build_shell_kind_mesh(
    out: &mut Vec<KartVertex>,
    x: f32,
    y: f32,
    z: f32,
    kind: ShellKind,
    ticks: u64,
) {
    match kind {
        ShellKind::BumperDisc => {
            // Glossy emerald beveled arcade bumper-puck with bright white kinetic bumper ring!
            box_at(out, [x, y + 0.14, z], [1.22, 0.22, 1.22], [0.96, 0.98, 0.96]);
            box_at(out, [x, y + 0.34, z], [0.96, 0.30, 0.96], SHELL_COLOR);
            box_at(out, [x, y + 0.62, z], [0.46, 0.12, 0.46], [0.76, 1.0, 0.82]);
        }
        ShellKind::SeekerDrone => {
            // Glossy crimson aerodynamic winged disc with glowing amber target lens!
            box_at(out, [x, y + 0.20, z], [1.02, 0.34, 1.12], RED_SHELL_COLOR);
            box_at(out, [x - 0.78, y + 0.28, z], [0.56, 0.10, 0.52], [0.88, 0.90, 0.94]);
            box_at(out, [x + 0.78, y + 0.28, z], [0.56, 0.10, 0.52], [0.88, 0.90, 0.94]);
            box_at(out, [x, y + 0.42, z], [0.36, 0.22, 0.36], [1.0, 0.76, 0.12]);
        }
        ShellKind::SkyStriker => {
            // Glossy cobalt winged thunder-orb with swept silver fins & glowing cyan crest!
            let flap = 0.24 * (ticks as f32 * 0.35).sin();
            box_at(out, [x, y + 0.22, z], [0.96, 0.74, 0.96], BLUE_SHELL_COLOR);
            box_at(out, [x, y + 0.94, z], [0.32, 0.36, 0.56], [0.22, 0.92, 1.0]);
            box_at(out, [x - 0.98, y + 0.56 + flap, z], [0.84, 0.12, 0.50], [0.90, 0.94, 0.98]);
            box_at(out, [x + 0.98, y + 0.56 + flap, z], [0.84, 0.12, 0.50], [0.90, 0.94, 0.98]);
        }
    }
}

/// Build one sunny golden bouncy Slime Pod hazard with cute shiny eyes at `(x, y, z)`.
pub fn build_banana_mesh(out: &mut Vec<KartVertex>, x: f32, y: f32, z: f32) {
    box_at(out, [x, y + 0.02, z], [1.06, 0.24, 1.06], BANANA_COLOR);
    box_at(out, [x, y + 0.24, z], [0.76, 0.52, 0.76], BANANA_COLOR);
    box_at(out, [x, y + 0.74, z], [0.34, 0.22, 0.34], [1.0, 0.94, 0.42]);
    // Cute shiny dark eyes on the front face
    box_at(out, [x - 0.16, y + 0.42, z - 0.38], [0.12, 0.18, 0.08], [0.08, 0.10, 0.14]);
    box_at(out, [x + 0.16, y + 0.42, z - 0.38], [0.12, 0.18, 0.08], [0.08, 0.10, 0.14]);
}

/// Build one charcoal-and-amber Spark Mine with brass cap & sparking fuse at `(x, y, z)`.
pub fn build_bomb_mesh(out: &mut Vec<KartVertex>, x: f32, y: f32, z: f32, fuse: f32, ticks: u64) {
    let flash = fuse < 0.8 && (ticks / 4) % 2 == 0;
    let body = if flash { [0.98, 0.28, 0.10] } else { [0.14, 0.16, 0.20] };
    box_at(out, [x, y + 0.05, z], [1.08, 1.02, 1.08], body);
    // Glowing amber hazard band wrapping the mine equator
    box_at(out, [x, y + 0.44, z], [1.14, 0.22, 1.14], [1.0, 0.66, 0.08]);
    // Brass cap collar & sparking fuse tip
    box_at(out, [x, y + 1.06, z], [0.38, 0.22, 0.38], [0.88, 0.72, 0.22]);
    box_at(out, [x, y + 1.28, z], [0.28, 0.28, 0.28], [1.0, 0.78, 0.18]);
}

/// Build an expanding shockwave ring (Shock Ring / Spark Mine / Sky Striker blast).
pub fn build_blast_ring_mesh(out: &mut Vec<KartVertex>, ring: &BlastRing) {
    let frac = (1.0 - ring.time_left / ring.duration.max(0.01)).clamp(0.05, 1.0);
    let r_out = ring.max_radius * frac;
    let r_in = (r_out - 1.2).max(0.2);
    let segs = 16usize;
    let y = ring.y + 0.35;
    for i in 0..segs {
        let a0 = 2.0 * std::f32::consts::PI * (i as f32 / segs as f32);
        let a1 = 2.0 * std::f32::consts::PI * ((i + 1) as f32 / segs as f32);
        let (s0, c0) = a0.sin_cos();
        let (s1, c1) = a1.sin_cos();
        quad(
            out,
            [ring.x + c0 * r_in, y, ring.z + s0 * r_in],
            [ring.x + c0 * r_out, y, ring.z + s0 * r_out],
            [ring.x + c1 * r_in, y, ring.z + s1 * r_in],
            [ring.x + c1 * r_out, y, ring.z + s1 * r_out],
            ring.color,
        );
    }
}

/// Build one animated moving track hazard bumper sphere at `(x, y, z)`.
pub fn build_moving_hazard_mesh(
    out: &mut Vec<KartVertex>,
    x: f32,
    y: f32,
    z: f32,
    radius: f32,
    ticks: u64,
) {
    let d = radius * 1.15;
    let pulse = 0.85 + 0.15 * (ticks as f32 * 0.15).sin();
    box_at(out, [x, y + 0.08, z], [d, d * 0.9, d], [0.96 * pulse, 0.24, 0.14]);
    box_at(out, [x, y + d * 0.45, z], [d * 1.12, d * 0.25, d * 1.12], [0.98, 0.92, 0.18]);
}
