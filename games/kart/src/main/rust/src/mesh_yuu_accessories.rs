//! Smooth parametric glasses, facial hair, and headwear for the sculpted 3D Yuu
//! cockpit driver in `kart_engine` (mirroring `:library:avatar`).

use crate::mesh::{darken, KartVertex};
use crate::mesh_yuu_param::{
    emit_yuu_bezier_lock, emit_yuu_ellipsoid, emit_yuu_grid, emit_yuu_tube, yuu_head_point,
    MAT_FABRIC, MAT_GLOSS, MAT_HAIR, MAT_METAL,
};
use crate::mesh_yuu_styles::emit_crown_shell;
use glam::Vec3;

#[allow(clippy::too_many_arguments)]
pub(crate) fn emit_yuu_beard<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    style: i32,
    face_shape: i32,
    head_c: Vec3,
    head_r: Vec3,
    hair: [f32; 3],
) {
    let push_stache = |out: &mut Vec<KartVertex>, span: f32| {
        for s in [-1.0f32, 1.0] {
            let pts = [
                head_c + Vec3::new(0.0, -head_r.y * 0.28, head_r.z * 1.02),
                head_c + Vec3::new(s * span * 0.45, -head_r.y * 0.25, head_r.z * 1.05),
                head_c + Vec3::new(s * span * 0.85, -head_r.y * 0.36, head_r.z * 0.94),
                head_c + Vec3::new(s * span, -head_r.y * 0.45, head_r.z * 0.80),
            ];
            emit_yuu_bezier_lock(out, put, pts, 0.032, 0.022, head_c, 3, 4, hair, MAT_HAIR);
        }
    };
    let push_jaw =
        |out: &mut Vec<KartVertex>, th_half: f32, phi_t: f32, lift: f32, col: [f32; 3]| {
            let mut grid = Vec::with_capacity(4);
            for iv in 0..=3 {
                let v = iv as f32 / 3.0;
                let phi = 3.02 + (phi_t - 3.02) * v;
                let mut row = Vec::with_capacity(7);
                for iu in 0..=6 {
                    let u = iu as f32 / 6.0;
                    let th = -th_half + u * 2.0 * th_half;
                    let front = (1.0 - (th.abs() / 0.65).clamp(0.0, 1.0)).powi(2);
                    let phi_adj = (phi + front * v * 0.28).min(3.06);
                    let edge = (u * (1.0 - u) * 4.0).sqrt().clamp(0.35, 1.0);
                    row.push(yuu_head_point(th, phi_adj, face_shape, head_c, head_r, lift * edge));
                }
                grid.push(row);
            }
            emit_yuu_grid(out, put, &grid, col, MAT_HAIR, false, false, false);
        };

    match style {
        1 => push_stache(out, head_r.x * 0.46),
        2 => {
            push_stache(out, head_r.x * 0.40);
            push_jaw(out, 0.48, 2.24, 0.028, hair);
        }
        3 => {
            push_jaw(out, 1.32, 1.92, 0.032, hair);
            push_stache(out, head_r.x * 0.46);
        }
        4 => push_jaw(out, 1.20, 2.04, 0.014, darken(hair, 0.85)),
        _ => push_jaw(out, 0.36, 2.34, 0.024, hair),
    }
}

#[allow(clippy::too_many_arguments)]
pub(crate) fn emit_yuu_glasses<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    style: i32,
    head_c: Vec3,
    head_r: Vec3,
    frame: [f32; 3],
) {
    let eye_y = head_c.y + head_r.y * 0.09;
    let z = head_c.z + head_r.z + 0.062;
    let lens_col = if style == 3 || style >= 5 { [0.10, 0.14, 0.22] } else { [0.78, 0.90, 0.98] };

    // Bridge arch + curved temples back to ears.
    let bridge = [
        Vec3::new(head_c.x - 0.045, eye_y + 0.01, z),
        Vec3::new(head_c.x, eye_y + 0.025, z + 0.008),
        Vec3::new(head_c.x + 0.045, eye_y + 0.01, z),
    ];
    emit_yuu_tube(out, put, &bridge, 0.011, 0.011, 4, false, frame, MAT_METAL);
    for s in [-1.0f32, 1.0] {
        let temple = [
            Vec3::new(head_c.x + s * head_r.x * 0.72, eye_y + 0.012, z - 0.01),
            Vec3::new(head_c.x + s * (head_r.x + 0.025), eye_y + 0.010, head_c.z + 0.12),
            Vec3::new(head_c.x + s * (head_r.x + 0.022), eye_y - 0.020, head_c.z - 0.04),
        ];
        emit_yuu_tube(out, put, &temple, 0.011, 0.013, 4, false, frame, MAT_METAL);
    }

    let (rx, ry) = match style {
        1 => (0.074, 0.070),
        2 => (0.080, 0.062),
        3 => (0.084, 0.068),
        _ => (0.084, 0.056),
    };
    for s in [-1.0f32, 1.0] {
        let cx = head_c.x + s * head_r.x * 0.43;
        let segs = 8usize;
        let mut ring = Vec::with_capacity(segs);
        for i in 0..segs {
            let a = (i as f32 / segs as f32) * std::f32::consts::TAU;
            let (c, sn) = (a.cos(), a.sin());
            let (dx, dy) = if style == 2 {
                (c.signum() * c.abs().powf(0.55) * rx, sn.signum() * sn.abs().powf(0.55) * ry)
            } else {
                (c * rx, sn * ry)
            };
            ring.push(Vec3::new(cx + dx, eye_y + dy, z - 0.012 * (dx / rx).abs()));
        }
        emit_yuu_tube(out, put, &ring, 0.013, 0.013, 4, true, frame, MAT_METAL);
        if style == 3 || style >= 5 {
            emit_yuu_ellipsoid(
                out,
                put,
                Vec3::new(cx, eye_y, z - 0.008),
                Vec3::new(rx * 0.86, ry * 0.84, 0.009),
                6,
                3,
                lens_col,
                MAT_GLOSS,
            );
        }
    }
}

#[allow(clippy::too_many_arguments)]
pub(crate) fn emit_yuu_hat<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    style: i32,
    face_shape: i32,
    head_c: Vec3,
    head_r: Vec3,
    hat_col: [f32; 3],
    accent: [f32; 3],
) {
    let tau = std::f32::consts::TAU;
    match style {
        1 => {
            // Curved Baseball Cap with arched visor + crown button.
            emit_crown_shell(
                out, put, face_shape, head_c, head_r, 1.06, 1.18, 1.28, 0.064, 0.042, 10, 4,
                hat_col, MAT_FABRIC,
            );
            let mut brim = Vec::with_capacity(4);
            for iv in 0..=3 {
                let v = iv as f32 / 3.0;
                let reach = v * 0.26;
                let mut row = Vec::with_capacity(7);
                for iu in 0..=6 {
                    let ang = (iu as f32 / 6.0 - 0.5) * 1.9;
                    let drop = -0.045 * ang * ang * (0.4 + 0.6 * v) - 0.03 * v;
                    row.push(Vec3::new(
                        head_c.x + (head_r.x + 0.02 + reach * 0.2) * ang.sin(),
                        head_c.y + head_r.y * 0.56 + drop,
                        head_c.z + (head_r.z + 0.02 + reach * (1.0 - 0.18 * ang * ang)) * ang.cos(),
                    ));
                }
                brim.push(row);
            }
            emit_yuu_grid(out, put, &brim, accent, MAT_FABRIC, false, false, false);
        }
        2 => {
            // Ribbed Beanie dome + rolled cuff + pom-pom.
            let mut cuff = Vec::with_capacity(10);
            for i in 0..10 {
                let th = (i as f32 / 10.0) * tau;
                cuff.push(yuu_head_point(th, 1.08, face_shape, head_c, head_r, 0.048));
            }
            emit_yuu_tube(out, put, &cuff, 0.038, 0.045, 4, true, accent, MAT_FABRIC);
            emit_crown_shell(
                out,
                put,
                face_shape,
                head_c + Vec3::new(0.0, 0.02, -0.03),
                head_r,
                1.04,
                1.08,
                1.12,
                0.13,
                0.05,
                10,
                4,
                hat_col,
                MAT_FABRIC,
            );
            emit_yuu_ellipsoid(
                out,
                put,
                head_c + Vec3::new(0.0, head_r.y + 0.18, -0.07),
                Vec3::splat(0.072),
                6,
                4,
                accent,
                MAT_FABRIC,
            );
        }
        3 => {
            // Curved Scalloped Royal Crown with 5 spires + gem.
            let mut grid = Vec::with_capacity(4);
            for iv in 0..=3 {
                let v = iv as f32 / 3.0;
                let mut row = Vec::with_capacity(16);
                for iu in 0..=15 {
                    let th = (iu as f32 / 15.0) * tau;
                    let wave = (0.5 + 0.5 * (5.0 * th).cos()).powf(1.8);
                    let y = head_c.y + head_r.y * 0.86 + v * (0.075 + 0.125 * wave);
                    let r = head_r.x * (0.80 + 0.12 * v);
                    row.push(Vec3::new(head_c.x + r * th.sin(), y, head_c.z + r * th.cos()));
                }
                grid.push(row);
            }
            emit_yuu_grid(out, put, &grid, accent, MAT_METAL, true, false, false);
            emit_yuu_ellipsoid(
                out,
                put,
                head_c + Vec3::new(0.0, head_r.y * 0.98, head_r.x * 0.86),
                Vec3::new(0.034, 0.032, 0.022),
                6,
                4,
                hat_col,
                MAT_GLOSS,
            );
        }
        4 => {
            // Swept Over-Ear Headphones: curved headband + plush ear cushions.
            let mut band = Vec::with_capacity(9);
            for i in 0..=8 {
                let a = (i as f32 / 8.0 - 0.5) * std::f32::consts::PI;
                band.push(Vec3::new(
                    head_c.x + (head_r.x + 0.068) * a.sin(),
                    head_c.y + (head_r.y + 0.095) * a.cos(),
                    head_c.z - 0.015,
                ));
            }
            emit_yuu_tube(out, put, &band, 0.032, 0.042, 5, false, hat_col, MAT_GLOSS);
            for s in [-1.0f32, 1.0] {
                emit_yuu_ellipsoid(
                    out,
                    put,
                    head_c + Vec3::new(s * (head_r.x + 0.056), -0.02, -0.015),
                    Vec3::new(0.058, 0.11, 0.10),
                    7,
                    5,
                    hat_col,
                    MAT_GLOSS,
                );
                emit_yuu_ellipsoid(
                    out,
                    put,
                    head_c + Vec3::new(s * (head_r.x + 0.098), -0.02, -0.015),
                    Vec3::new(0.026, 0.072, 0.068),
                    6,
                    4,
                    accent,
                    MAT_METAL,
                );
            }
        }
        _ => {
            // Contoured Sport Headband.
            let mut grid = Vec::with_capacity(3);
            for iv in 0..=2 {
                let phi = 1.18 - (iv as f32 / 2.0) * 0.24;
                let mut row = Vec::with_capacity(13);
                for iu in 0..=12 {
                    let th = (iu as f32 / 12.0) * tau;
                    row.push(yuu_head_point(th, phi, face_shape, head_c, head_r, 0.042));
                }
                grid.push(row);
            }
            emit_yuu_grid(out, put, &grid, hat_col, MAT_FABRIC, true, false, false);
        }
    }
}
