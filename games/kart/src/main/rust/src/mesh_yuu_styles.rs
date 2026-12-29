//! Fitted stylized parametric hairstyles and tucked cranial crown shells for the
//! sculpted 3D Yuu cockpit driver in `kart_engine` (mirroring `:library:avatar`).

use crate::mesh::KartVertex;
use crate::mesh_yuu_param::{
    emit_yuu_bezier_lock, emit_yuu_ellipsoid, emit_yuu_grid, emit_yuu_tube, yuu_head_point,
    MAT_FABRIC, MAT_HAIR,
};
use glam::Vec3;

/// Emit a contoured smooth crown hair/hat shell directly over the parametric head
/// with a tucked inner hairline rim (`row 0`) so zero floating scalp gap ever shows.
#[allow(clippy::too_many_arguments)]
pub(crate) fn emit_crown_shell<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    face_shape: i32,
    head_c: Vec3,
    head_r: Vec3,
    phi_front: f32,
    phi_side: f32,
    phi_back: f32,
    lift_top: f32,
    lift_edge: f32,
    nu: usize,
    nv: usize,
    color: [f32; 3],
    mat: [f32; 4],
) {
    emit_crown_cap_styled(
        out, put, face_shape, head_c, head_r, phi_front, phi_side, phi_back, lift_top, lift_edge,
        false, 0.0, 0.0, nu, nv, color, mat,
    );
}

#[allow(clippy::too_many_arguments)]
fn emit_crown_cap_styled<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    face_shape: i32,
    head_c: Vec3,
    head_r: Vec3,
    phi_front: f32,
    phi_side: f32,
    phi_back: f32,
    lift_top: f32,
    lift_edge: f32,
    sideburns: bool,
    part_theta: f32,
    strand_amp: f32,
    nu: usize,
    nv: usize,
    color: [f32; 3],
    mat: [f32; 4],
) {
    let tau = std::f32::consts::TAU;
    let total_rows = nv + 2;
    let mut grid = Vec::with_capacity(total_rows);
    for row_idx in 0..total_rows {
        let is_tuck = row_idx == 0;
        let v = if is_tuck { 0.0 } else { (row_idx - 1) as f32 / nv as f32 };
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let th = (iu as f32 / nu as f32 - 0.5) * tau;
            let cz = th.cos();
            let (front, back, side) = (cz.max(0.0), (-cz).max(0.0), 1.0 - cz.abs());
            let mut phi_max = phi_front * front + phi_side * side + phi_back * back;
            phi_max -= 0.05 * (-(th / 0.52).powi(2)).exp();
            if sideburns {
                let sb =
                    (-((th + 1.24) / 0.24).powi(2)).exp() + (-((th - 1.24) / 0.24).powi(2)).exp();
                phi_max += 0.24 * sb;
            }
            if part_theta.abs() > 0.01 {
                phi_max -= 0.14 * (-((th - part_theta) / 0.26).powi(2)).exp();
            }
            let phi = phi_max * (1.0 - v);
            let flute = if is_tuck || strand_amp <= 0.0 {
                0.0
            } else {
                strand_amp * (10.0 * th).cos() * phi.sin() * (1.0 - v * 0.4)
            };
            let lift = if is_tuck {
                -0.008
            } else {
                lift_edge + (lift_top - lift_edge) * v.sqrt() + flute
            };
            row.push(yuu_head_point(th, phi, face_shape, head_c, head_r, lift));
        }
        grid.push(row);
    }
    emit_yuu_grid(out, put, &grid, color, mat, true, false, true);
}

#[allow(clippy::too_many_arguments)]
fn emit_curtain_bangs<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    head_c: Vec3,
    head_r: Vec3,
    hair: [f32; 3],
) {
    let (rx, ry, rz) = (head_r.x, head_r.y, head_r.z);
    for side in [-1.0f32, 1.0] {
        let bang = [
            head_c + Vec3::new(side * rx * 0.05, ry * 0.88, rz * 0.52),
            head_c + Vec3::new(side * rx * 0.34, ry * 0.76, rz * 0.96),
            head_c + Vec3::new(side * rx * 0.66, ry * 0.56, rz * 0.94),
            head_c + Vec3::new(side * rx * 0.88, ry * 0.26, rz * 0.56),
        ];
        emit_yuu_bezier_lock(out, put, bang, 0.068, 0.028, head_c, 3, 4, hair, MAT_HAIR);
    }
}

#[allow(clippy::too_many_arguments)]
pub(crate) fn emit_yuu_hair<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    style: i32,
    hat_style: i32,
    face_shape: i32,
    head_c: Vec3,
    head_r: Vec3,
    hair: [f32; 3],
    accent: [f32; 3],
) {
    let s = style.rem_euclid(12);
    if s == 7 {
        return; // Bald
    }
    let covered_crown = matches!(hat_style, 1 | 2);
    if s != 5 && s != 11 {
        let (pf, ps, pb, lt, le, sb, part, amp) = match s {
            0 => (0.94, 1.44, 2.04, 0.044, 0.018, true, -0.35, 0.005),
            1 => (0.96, 1.44, 2.04, 0.050, 0.020, true, 0.0, 0.006),
            2 => (0.94, 1.48, 2.08, 0.044, 0.018, true, -0.52, 0.005),
            3 | 4 => (0.92, 1.54, 2.14, 0.042, 0.020, false, 0.0, 0.005),
            6 | 8 | 9 => (0.96, 1.46, 2.04, 0.028, 0.015, false, 0.0, 0.003),
            _ => (0.96, 1.46, 2.04, 0.036, 0.018, true, 0.0, 0.005),
        };
        emit_crown_cap_styled(
            out, put, face_shape, head_c, head_r, pf, ps, pb, lt, le, sb, part, amp, 10, 3, hair,
            MAT_HAIR,
        );
    }
    let (rx, ry, rz) = (head_r.x, head_r.y, head_r.z);

    match s {
        0 => {
            // Short: neat crew/crop with layered swept forehead fringe.
            let fringe = [
                (
                    [
                        head_c + Vec3::new(-rx * 0.42, ry * 0.90, rz * 0.52),
                        head_c + Vec3::new(-rx * 0.10, ry * 0.87, rz * 0.94),
                        head_c + Vec3::new(rx * 0.28, ry * 0.75, rz * 1.00),
                        head_c + Vec3::new(rx * 0.64, ry * 0.55, rz * 0.78),
                    ],
                    0.064,
                    0.028,
                ),
                (
                    [
                        head_c + Vec3::new(-rx * 0.64, ry * 0.80, rz * 0.42),
                        head_c + Vec3::new(-rx * 0.42, ry * 0.78, rz * 0.86),
                        head_c + Vec3::new(-rx * 0.10, ry * 0.66, rz * 1.01),
                        head_c + Vec3::new(rx * 0.24, ry * 0.55, rz * 0.96),
                    ],
                    0.054,
                    0.024,
                ),
            ];
            for (pts, w, h) in fringe {
                emit_yuu_bezier_lock(out, put, pts, w, h, head_c, 3, 4, hair, MAT_HAIR);
            }
        }
        1 if !covered_crown => {
            // Spiky: cohesive swept-up-and-forward stylized crown tufts (no sea-urchin thorns!).
            let tufts: [([Vec3; 4], f32, f32); 6] = [
                (
                    [
                        head_c + Vec3::new(-rx * 0.10, ry * 0.86, rz * 0.40),
                        head_c + Vec3::new(rx * 0.02, ry * 1.12, rz * 0.82),
                        head_c + Vec3::new(rx * 0.18, ry * 1.26, rz * 1.02),
                        head_c + Vec3::new(rx * 0.36, ry * 1.28, rz * 1.10),
                    ],
                    0.088,
                    0.036,
                ),
                (
                    [
                        head_c + Vec3::new(-rx * 0.48, ry * 0.80, rz * 0.42),
                        head_c + Vec3::new(-rx * 0.50, ry * 1.04, rz * 0.78),
                        head_c + Vec3::new(-rx * 0.42, ry * 1.16, rz * 0.95),
                        head_c + Vec3::new(-rx * 0.28, ry * 1.15, rz * 1.02),
                    ],
                    0.078,
                    0.032,
                ),
                (
                    [
                        head_c + Vec3::new(rx * 0.40, ry * 0.80, rz * 0.38),
                        head_c + Vec3::new(rx * 0.58, ry * 1.02, rz * 0.72),
                        head_c + Vec3::new(rx * 0.72, ry * 1.14, rz * 0.86),
                        head_c + Vec3::new(rx * 0.82, ry * 1.08, rz * 0.88),
                    ],
                    0.074,
                    0.032,
                ),
                (
                    [
                        head_c + Vec3::new(-rx * 0.42, ry * 0.90, -rz * 0.08),
                        head_c + Vec3::new(-rx * 0.48, ry * 1.18, rz * 0.08),
                        head_c + Vec3::new(-rx * 0.40, ry * 1.32, rz * 0.30),
                        head_c + Vec3::new(-rx * 0.26, ry * 1.30, rz * 0.50),
                    ],
                    0.084,
                    0.036,
                ),
                (
                    [
                        head_c + Vec3::new(rx * 0.40, ry * 0.90, -rz * 0.08),
                        head_c + Vec3::new(rx * 0.52, ry * 1.18, rz * 0.08),
                        head_c + Vec3::new(rx * 0.62, ry * 1.30, rz * 0.30),
                        head_c + Vec3::new(rx * 0.68, ry * 1.26, rz * 0.48),
                    ],
                    0.084,
                    0.036,
                ),
                (
                    [
                        head_c + Vec3::new(0.0, ry * 0.88, -rz * 0.48),
                        head_c + Vec3::new(rx * 0.02, ry * 1.16, -rz * 0.38),
                        head_c + Vec3::new(rx * 0.08, ry * 1.28, -rz * 0.18),
                        head_c + Vec3::new(rx * 0.15, ry * 1.24, rz * 0.02),
                    ],
                    0.086,
                    0.036,
                ),
            ];
            for (pts, w, h) in tufts {
                emit_yuu_bezier_lock(out, put, pts, w, h, head_c, 3, 4, hair, MAT_HAIR);
            }
        }
        2 => {
            // Side Part: clean asymmetric diagonal sweep across forehead + left temple tuck.
            let sweeps = [
                (
                    [
                        head_c + Vec3::new(-rx * 0.54, ry * 0.90, rz * 0.40),
                        head_c + Vec3::new(-rx * 0.08, ry * 0.98, rz * 0.95),
                        head_c + Vec3::new(rx * 0.44, ry * 0.80, rz * 1.02),
                        head_c + Vec3::new(rx * 0.86, ry * 0.44, rz * 0.70),
                    ],
                    0.080,
                    0.038,
                ),
                (
                    [
                        head_c + Vec3::new(-rx * 0.62, ry * 0.82, rz * 0.36),
                        head_c + Vec3::new(-rx * 0.84, ry * 0.66, rz * 0.66),
                        head_c + Vec3::new(-rx * 0.95, ry * 0.42, rz * 0.62),
                        head_c + Vec3::new(-rx * 0.95, ry * 0.14, rz * 0.40),
                    ],
                    0.052,
                    0.028,
                ),
            ];
            for (pts, w, h) in sweeps {
                emit_yuu_bezier_lock(out, put, pts, w, h, head_c, 3, 4, hair, MAT_HAIR);
            }
        }
        3 => {
            // Smooth Double-Walled Curved Bell Bob + flush soft bangs.
            let nu = 12usize;
            let rows_spec: [(f32, f32, f32); 5] = [
                (0.00, -0.032, 0.024),
                (0.02, -0.004, 0.000),
                (0.35, 0.038, 0.000),
                (0.70, 0.044, 0.000),
                (1.00, 0.028, 0.000),
            ];
            let mut grid = Vec::with_capacity(rows_spec.len());
            for &(v, rad_base, y_off) in &rows_spec {
                let y = head_c.y - ry * 0.80 + v * ry * 1.48 + y_off;
                let is_in = rad_base < 0.0;
                let mut row = Vec::with_capacity(nu + 1);
                for iu in 0..=nu {
                    let u = iu as f32 / nu as f32;
                    let th = 0.78 + u * (std::f32::consts::TAU - 1.56);
                    let flute =
                        if is_in { 0.0 } else { 0.006 * (12.0 * th).cos() * (1.0 - 0.3 * v) };
                    let hold = (1.0 - v).powi(2);
                    let r_hold = if is_in { 0.84 } else { 1.06 };
                    let phi = ((y - head_c.y) / ry).clamp(-0.94, 0.94).acos();
                    let base =
                        yuu_head_point(th, phi, face_shape, head_c, head_r, rad_base + flute);
                    let px = base.x * (1.0 - 0.55 * hold)
                        + (head_c.x + rx * r_hold * th.sin()) * (0.55 * hold);
                    let pz = base.z * (1.0 - 0.50 * hold)
                        + (head_c.z + rz * r_hold * th.cos()) * (0.50 * hold);
                    row.push(Vec3::new(px, y, pz));
                }
                grid.push(row);
            }
            emit_yuu_grid(out, put, &grid, hair, MAT_HAIR, false, false, false);
            emit_curtain_bangs(out, put, head_c, head_r, hair);
        }
        4 => {
            // Long Flowing: continuous double-walled S-wave shoulder drape + flush parted bangs.
            let nu = 12usize;
            let v_steps: [(f32, bool); 6] = [
                (0.00, true),
                (0.00, false),
                (0.24, false),
                (0.50, false),
                (0.76, false),
                (1.00, false),
            ];
            let mut grid = Vec::with_capacity(v_steps.len());
            for &(v, is_tuck) in &v_steps {
                let y = head_c.y - ry * 1.58 + v * ry * 2.26 + if is_tuck { 0.032 } else { 0.0 };
                let front_open = 0.78 + 0.16 * (1.0 - v);
                let neck_tuck = -0.024 * (-((v - 0.42) / 0.24).powi(2)).exp();
                let flare = 0.044 * (1.0 - v).powi(2);
                let mut row = Vec::with_capacity(nu + 1);
                for iu in 0..=nu {
                    let u = iu as f32 / nu as f32;
                    let th = front_open + u * (std::f32::consts::TAU - 2.0 * front_open);
                    let flute =
                        if is_tuck { 0.0 } else { 0.008 * (10.0 * th).cos() * (1.0 - 0.3 * v) };
                    let rr_x =
                        (if is_tuck { rx * 0.90 } else { rx * 1.12 + flute }) + neck_tuck + flare;
                    let rr_z = (if is_tuck { rz * 0.84 } else { rz * 1.08 + flute })
                        + neck_tuck * 0.7
                        + flare * 0.8;
                    let drape = Vec3::new(
                        head_c.x + rr_x * th.sin(),
                        y,
                        head_c.z + rr_z * th.cos() - 0.02 * (1.0 - v),
                    );
                    row.push(drape);
                }
                grid.push(row);
            }
            emit_yuu_grid(out, put, &grid, hair, MAT_HAIR, false, false, false);
            emit_curtain_bangs(out, put, head_c, head_r, hair);
        }
        5 => {
            // Curly: lush continuous scalloped rounded curly cloud dome + tucked rim.
            let tau = std::f32::consts::TAU;
            let (nu, nv) = if covered_crown { (12usize, 4usize) } else { (14usize, 5usize) };
            let mut grid = Vec::with_capacity(nv + 2);
            for row_idx in 0..=(nv + 1) {
                let is_tuck = row_idx == 0;
                let v = if is_tuck { 0.0 } else { (row_idx - 1) as f32 / nv as f32 };
                let mut row = Vec::with_capacity(nu + 1);
                for iu in 0..=nu {
                    let th = (iu as f32 / nu as f32 - 0.5) * tau;
                    let cz = th.cos();
                    let (front, back, side) = (cz.max(0.0), (-cz).max(0.0), 1.0 - cz.abs());
                    let scallop = 0.075 * (4.0 * th).cos().abs().powf(0.55) * front;
                    let phi = (0.92 * front + 1.62 * side + 2.16 * back + scallop) * (1.0 - v);
                    let c1 = (3.5 * th + 0.5 * (2.5 * phi).sin()).sin().abs().powf(0.55)
                        * (3.5 * phi + 0.4 * th).sin().abs().powf(0.55);
                    let env = (v * 2.8).clamp(0.30, 1.0) * (1.0 - 0.28 * v * v);
                    let vol = if covered_crown {
                        0.056 * (1.0 - 0.45 * v)
                    } else {
                        0.088 + 0.032 * (v * std::f32::consts::PI).sin() - 0.018 * front
                    };
                    let lift = if is_tuck {
                        -0.008
                    } else {
                        vol * (0.56 + 0.44 * v.sqrt()) + 0.044 * c1 * env
                    };
                    row.push(yuu_head_point(th, phi, face_shape, head_c, head_r, lift));
                }
                grid.push(row);
            }
            emit_yuu_grid(out, put, &grid, hair, MAT_HAIR, true, false, true);
        }
        6 if !covered_crown => {
            // Sleek Top Bun + wrapped accent tie + soft temple wisps.
            let tie: Vec<Vec3> = (0..8)
                .map(|i| {
                    let a = (i as f32 / 8.0) * std::f32::consts::TAU;
                    head_c + Vec3::new(0.102 * a.sin(), ry * 1.02, -0.04 + 0.102 * a.cos())
                })
                .collect();
            emit_yuu_tube(out, put, &tie, 0.024, 0.024, 4, true, accent, MAT_FABRIC);
            emit_yuu_ellipsoid(
                out,
                put,
                head_c + Vec3::new(0.0, ry * 1.34, -0.04),
                Vec3::new(0.136, 0.116, 0.136),
                8,
                5,
                hair,
                MAT_HAIR,
            );
        }
        8 => {
            let pts = [
                head_c + Vec3::new(0.0, ry * 0.45, -rz * 1.06),
                head_c + Vec3::new(0.0, ry * 0.56, -rz * 1.60),
                head_c + Vec3::new(0.0, -ry * 0.12, -rz * 1.76),
                head_c + Vec3::new(0.0, -ry * 0.92, -rz * 1.48),
            ];
            emit_yuu_bezier_lock(out, put, pts, 0.120, 0.100, head_c, 4, 5, hair, MAT_HAIR);
        }
        9 => {
            for side in [-1.0f32, 1.0] {
                emit_yuu_ellipsoid(
                    out,
                    put,
                    head_c + Vec3::new(side * rx * 1.32, ry * 0.64, -0.04),
                    Vec3::new(0.118, 0.122, 0.118),
                    7,
                    5,
                    hair,
                    MAT_HAIR,
                );
            }
        }
        10 if !covered_crown => {
            let pts = [
                head_c + Vec3::new(0.0, ry * 0.70, rz * 0.88),
                head_c + Vec3::new(0.0, ry * 1.44, rz * 1.08),
                head_c + Vec3::new(0.0, ry * 1.48, rz * 0.18),
                head_c + Vec3::new(0.0, ry * 1.04, -rz * 0.70),
            ];
            emit_yuu_bezier_lock(out, put, pts, 0.165, 0.105, head_c, 4, 5, hair, MAT_HAIR);
        }
        11 if !covered_crown => {
            let pts = [
                head_c + Vec3::new(0.0, ry * 0.78, rz * 0.82),
                head_c + Vec3::new(0.0, ry * 1.52, rz * 0.25),
                head_c + Vec3::new(0.0, ry * 1.34, -rz * 0.76),
                head_c + Vec3::new(0.0, -ry * 0.18, -rz * 1.14),
            ];
            emit_yuu_bezier_lock(out, put, pts, 0.072, 0.118, head_c, 5, 5, hair, MAT_HAIR);
        }
        _ => {}
    }
}
