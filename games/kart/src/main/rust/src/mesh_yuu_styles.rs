//! Smooth parametric hairstyles and contoured crown shells for the sculpted
//! 3D Yuu cockpit driver in `kart_engine` (mirroring `:library:avatar`).

use crate::mesh::KartVertex;
use crate::mesh_yuu_param::{
    emit_yuu_bezier_lock, emit_yuu_ellipsoid, emit_yuu_grid, emit_yuu_tube, yuu_head_point,
    MAT_FABRIC, MAT_HAIR,
};
use glam::Vec3;

/// Emit a contoured smooth crown hair/hat shell directly over the parametric head.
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
    let tau = std::f32::consts::TAU;
    let mut grid = Vec::with_capacity(nv + 1);
    for iv in 0..=nv {
        let v = iv as f32 / nv as f32;
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let th = (iu as f32 / nu as f32) * tau;
            let cz = th.cos();
            let front = cz.max(0.0);
            let back = (-cz).max(0.0);
            let side = 1.0 - cz.abs();
            let phi_max = phi_front * front + phi_side * side + phi_back * back;
            let phi = phi_max * (1.0 - v);
            let lift = lift_edge + (lift_top - lift_edge) * v.sqrt();
            row.push(yuu_head_point(th, phi, face_shape, head_c, head_r, lift));
        }
        grid.push(row);
    }
    emit_yuu_grid(out, put, &grid, color, mat, true, false, true);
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
        let (pf, ps, pb, lt) = match s {
            6 | 8 | 9 => (1.04, 1.48, 2.02, 0.028),
            3 | 4 => (1.00, 1.56, 2.15, 0.038),
            _ => (1.02, 1.52, 2.06, 0.034),
        };
        emit_crown_shell(
            out, put, face_shape, head_c, head_r, pf, ps, pb, lt, 0.016, 10, 4, hair, MAT_HAIR,
        );
    }
    let rx = head_r.x;
    let ry = head_r.y;
    let rz = head_r.z;

    match s {
        0 => {
            // Short swept fringe.
            let pts = [
                head_c + Vec3::new(-rx * 0.55, ry * 0.85, rz * 0.50),
                head_c + Vec3::new(-rx * 0.15, ry * 0.86, rz * 0.96),
                head_c + Vec3::new(rx * 0.28, ry * 0.72, rz * 1.06),
                head_c + Vec3::new(rx * 0.68, ry * 0.48, rz * 0.88),
            ];
            emit_yuu_bezier_lock(out, put, pts, 0.062, 0.036, head_c, 3, 4, hair, MAT_HAIR);
        }
        1 if !covered_crown => {
            // Spiky: 5 curved tapered Bezier spikes arcing up/out.
            let specs: [(f32, f32, f32, f32); 5] = [
                (0.0, 0.25, 0.0, 0.55),
                (-0.45, 0.22, -0.78, 0.45),
                (0.45, 0.22, 0.78, 0.45),
                (-0.35, -0.30, -0.62, -0.72),
                (0.35, -0.30, 0.62, -0.72),
            ];
            for (bx, bz, tx, tz) in specs {
                let pts = [
                    head_c + Vec3::new(bx * rx, ry * 0.86, bz * rz),
                    head_c + Vec3::new((bx + tx * 0.4) * rx, ry * 1.24, (bz + tz * 0.4) * rz),
                    head_c + Vec3::new((bx + tx * 0.8) * rx, ry * 1.54, (bz + tz * 0.8) * rz),
                    head_c + Vec3::new((bx + tx) * rx, ry * 1.72, (bz + tz) * rz),
                ];
                emit_yuu_bezier_lock(out, put, pts, 0.072, 0.056, head_c, 3, 4, hair, MAT_HAIR);
            }
        }
        2 => {
            // Side Part: lush curved sweep wave across forehead.
            let pts = [
                head_c + Vec3::new(-rx * 0.62, ry * 0.84, rz * 0.35),
                head_c + Vec3::new(-rx * 0.10, ry * 1.00, rz * 1.02),
                head_c + Vec3::new(rx * 0.45, ry * 0.78, rz * 1.08),
                head_c + Vec3::new(rx * 0.94, ry * 0.35, rz * 0.72),
            ];
            emit_yuu_bezier_lock(out, put, pts, 0.088, 0.052, head_c, 4, 4, hair, MAT_HAIR);
        }
        3 => {
            // Smooth Lofted Bob: curved chin-length cheek-framing shell.
            let mut grid = Vec::with_capacity(5);
            for iv in 0..=4 {
                let v = iv as f32 / 4.0;
                let y = head_c.y - ry * 0.96 + v * ry * 1.58;
                let tuck = 1.0 - 0.14 * (1.0 - v).powi(2) + 0.08 * (v * std::f32::consts::PI).sin();
                let mut row = Vec::with_capacity(11);
                for iu in 0..=10 {
                    let th = 0.35 * std::f32::consts::PI
                        + (iu as f32 / 10.0) * (1.30 * std::f32::consts::PI);
                    row.push(Vec3::new(
                        head_c.x + rx * 1.18 * tuck * th.sin(),
                        y,
                        head_c.z + rz * 1.14 * tuck * th.cos(),
                    ));
                }
                grid.push(row);
            }
            emit_yuu_grid(out, put, &grid, hair, MAT_HAIR, false, false, false);
        }
        4 => {
            // Long Flowing: sweeping curved back curtain + side locks.
            let mut grid = Vec::with_capacity(5);
            for iv in 0..=4 {
                let v = iv as f32 / 4.0;
                let y = head_c.y - ry * 1.65 + v * ry * 2.25;
                let flare = 1.0 + 0.16 * (1.0 - v) * (1.0 - v);
                let mut row = Vec::with_capacity(9);
                for iu in 0..=8 {
                    let th = 0.44 * std::f32::consts::PI
                        + (iu as f32 / 8.0) * (1.12 * std::f32::consts::PI);
                    row.push(Vec3::new(
                        head_c.x + rx * 1.22 * flare * th.sin(),
                        y,
                        head_c.z - rz * 1.16 + 0.09 * (th.cos() + 1.0),
                    ));
                }
                grid.push(row);
            }
            emit_yuu_grid(out, put, &grid, hair, MAT_HAIR, false, false, false);
        }
        5 => {
            // Sculpted Afro / Curly Wave Shell (one continuous organic curl dome!).
            let tau = std::f32::consts::TAU;
            let (nu, nv) = (12usize, 6usize);
            let mut grid = Vec::with_capacity(nv + 1);
            for iv in 0..=nv {
                let v = iv as f32 / nv as f32;
                let mut row = Vec::with_capacity(nu + 1);
                for iu in 0..=nu {
                    let th = (iu as f32 / nu as f32) * tau;
                    let cz = th.cos();
                    let phi_max =
                        0.96 * cz.max(0.0) + 1.65 * (1.0 - cz.abs()) + 2.18 * (-cz).max(0.0);
                    let phi = phi_max * (1.0 - v);
                    let env = v * phi.sin().powf(0.45);
                    let curls = 0.028 * (6.0 * th).sin() * (5.0 * phi).sin()
                        + 0.018 * (9.0 * th - 4.0 * phi).cos();
                    let lift = (0.105 * (0.35 + 0.65 * v.sqrt()) + curls * env).max(0.02);
                    row.push(yuu_head_point(th, phi, face_shape, head_c, head_r, lift));
                }
                grid.push(row);
            }
            emit_yuu_grid(out, put, &grid, hair, MAT_HAIR, true, false, true);
        }
        6 if !covered_crown => {
            // Sleek Top Bun + wrapped accent tie.
            let mut tie = Vec::with_capacity(8);
            for i in 0..8 {
                let a = (i as f32 / 8.0) * std::f32::consts::TAU;
                tie.push(head_c + Vec3::new(0.105 * a.sin(), ry * 1.04, -0.04 + 0.105 * a.cos()));
            }
            emit_yuu_tube(out, put, &tie, 0.024, 0.024, 4, true, accent, MAT_FABRIC);
            emit_yuu_ellipsoid(
                out,
                put,
                head_c + Vec3::new(0.0, ry * 1.38, -0.04),
                Vec3::new(0.14, 0.12, 0.14),
                8,
                5,
                hair,
                MAT_HAIR,
            );
        }
        8 => {
            // High Ponytail behind head (iconic from chase cam!).
            let pts = [
                head_c + Vec3::new(0.0, ry * 0.45, -rz * 1.08),
                head_c + Vec3::new(0.0, ry * 0.58, -rz * 1.65),
                head_c + Vec3::new(0.0, -ry * 0.12, -rz * 1.82),
                head_c + Vec3::new(0.0, -ry * 0.95, -rz * 1.52),
            ];
            emit_yuu_bezier_lock(out, put, pts, 0.125, 0.105, head_c, 4, 5, hair, MAT_HAIR);
        }
        9 => {
            // Twin side puffs + ties.
            for side in [-1.0f32, 1.0] {
                emit_yuu_ellipsoid(
                    out,
                    put,
                    head_c + Vec3::new(side * rx * 1.34, ry * 0.65, -0.04),
                    Vec3::new(0.12, 0.125, 0.12),
                    7,
                    5,
                    hair,
                    MAT_HAIR,
                );
            }
        }
        10 if !covered_crown => {
            // Pompadour swept curved wave crest.
            let pts = [
                head_c + Vec3::new(0.0, ry * 0.70, rz * 0.90),
                head_c + Vec3::new(0.0, ry * 1.48, rz * 1.12),
                head_c + Vec3::new(0.0, ry * 1.52, rz * 0.18),
                head_c + Vec3::new(0.0, ry * 1.06, -rz * 0.72),
            ];
            emit_yuu_bezier_lock(out, put, pts, 0.17, 0.11, head_c, 4, 5, hair, MAT_HAIR);
        }
        11 if !covered_crown => {
            // Mohawk (11): sleek central sculpted crest fin.
            let pts = [
                head_c + Vec3::new(0.0, ry * 0.78, rz * 0.85),
                head_c + Vec3::new(0.0, ry * 1.58, rz * 0.25),
                head_c + Vec3::new(0.0, ry * 1.38, -rz * 0.78),
                head_c + Vec3::new(0.0, -ry * 0.20, -rz * 1.18),
            ];
            emit_yuu_bezier_lock(out, put, pts, 0.075, 0.125, head_c, 5, 5, hair, MAT_HAIR);
        }
        _ => {}
    }
}
