//! Dynamic 3D meshes for items, coins, double item boxes, shells (Green/Red/Blue
//! Leader Striker), bombs, shockwave rings, and moving track hazards.

use crate::items::{BlastRing, ShellKind};
use crate::mesh::{
    box_at, quad, KartVertex, BANANA_COLOR, BOX_COLOR, RED_SHELL_COLOR, SHELL_COLOR,
};

/// Blue Leader Striker shell color.
pub const BLUE_SHELL_COLOR: [f32; 3] = [0.12, 0.42, 0.98];
/// Spinning gold coin color.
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
        // Twin offset glowing pink/gold double item boxes!
        box_at(out, [x - 0.55, bob, z], [1.05, 1.05, 1.05], [0.96, 0.26, 0.80]);
        box_at(out, [x + 0.55, bob + 0.18, z], [1.05, 1.05, 1.05], BOX_COLOR);
        box_at(out, [x, bob + 0.22, z], [1.55, 0.55, 0.55], [1.0, 0.90, 0.22]);
    } else {
        box_at(out, [x, bob, z], [1.25, 1.25, 1.25], BOX_COLOR);
        box_at(out, [x, bob + 0.22, z], [0.72, 0.80, 1.38], [1.0, 0.88, 0.22]);
    }
}

/// Build one spinning golden collectible coin at `(x, y, z)`.
pub fn build_coin_mesh(out: &mut Vec<KartVertex>, x: f32, y: f32, z: f32, ticks: u64) {
    let angle = ticks as f32 * 0.10;
    let w = (0.18 + 0.58 * angle.cos().abs()).clamp(0.18, 0.76);
    let d = (0.18 + 0.58 * angle.sin().abs()).clamp(0.18, 0.76);
    let bob = y + 0.65 + 0.14 * (angle * 0.7).sin();
    box_at(out, [x, bob, z], [w, 0.82, d], COIN_COLOR);
    box_at(out, [x, bob + 0.18, z], [w * 0.55, 0.44, d * 0.55], [1.0, 0.95, 0.55]);
}

/// Build one domed shell projectile: Green, Red Homing, or winged Blue Leader Striker.
pub fn build_shell_kind_mesh(
    out: &mut Vec<KartVertex>,
    x: f32,
    y: f32,
    z: f32,
    kind: ShellKind,
    ticks: u64,
) {
    let col = match kind {
        ShellKind::Green => SHELL_COLOR,
        ShellKind::Red => RED_SHELL_COLOR,
        ShellKind::BlueLeader => BLUE_SHELL_COLOR,
    };
    box_at(out, [x, y + 0.18, z], [1.08, 0.24, 1.08], [0.95, 0.95, 0.92]);
    box_at(out, [x, y + 0.42, z], [0.88, 0.54, 0.88], col);
    if kind == ShellKind::BlueLeader {
        let flap = 0.25 * (ticks as f32 * 0.35).sin();
        box_at(out, [x, y + 0.96, z], [0.28, 0.32, 0.28], [0.98, 0.98, 1.0]);
        box_at(out, [x - 0.95, y + 0.62 + flap, z], [0.75, 0.14, 0.48], [0.96, 0.98, 1.0]);
        box_at(out, [x + 0.95, y + 0.62 + flap, z], [0.75, 0.14, 0.48], [0.96, 0.98, 1.0]);
    }
}

/// Build one Slip Peel (Banana) hazard at `(x, y, z)`.
pub fn build_banana_mesh(out: &mut Vec<KartVertex>, x: f32, y: f32, z: f32) {
    box_at(out, [x, y + 0.02, z], [0.95, 0.24, 0.95], BANANA_COLOR);
    box_at(out, [x, y + 0.26, z], [0.56, 0.58, 0.56], BANANA_COLOR);
    box_at(out, [x, y + 0.84, z], [0.22, 0.22, 0.22], [0.35, 0.22, 0.08]);
}

/// Build one arc-thrown Blast Bomb with sparkling fuse at `(x, y, z)`.
pub fn build_bomb_mesh(out: &mut Vec<KartVertex>, x: f32, y: f32, z: f32, fuse: f32, ticks: u64) {
    let flash = fuse < 0.8 && (ticks / 4) % 2 == 0;
    let body = if flash { [0.98, 0.22, 0.12] } else { [0.12, 0.12, 0.16] };
    box_at(out, [x, y + 0.05, z], [1.10, 1.05, 1.10], body);
    box_at(out, [x, y + 1.10, z], [0.35, 0.22, 0.35], [0.85, 0.72, 0.24]);
    box_at(out, [x, y + 1.32, z], [0.28, 0.28, 0.28], [1.0, 0.65, 0.10]);
}

/// Build an expanding shockwave ring (Sonic Horn / Blast Bomb / Blue Shell blast).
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
