//! Shared smooth parametric 3D surface builders for the Yuu cockpit driver in
//! `kart_engine` — exact area-weighted world-space vertex normals and PBR materials.

use crate::mesh::KartVertex;
use glam::Vec3;

/// PBR material presets `[roughness, clearcoat_or_metal, emissive, tex_flag]`.
pub(crate) const MAT_SKIN: [f32; 4] = [0.62, 0.08, 0.0, 0.0];
pub(crate) const MAT_HAIR: [f32; 4] = [0.42, 0.24, 0.0, 0.0];
pub(crate) const MAT_FABRIC: [f32; 4] = [0.76, 0.04, 0.0, 0.0];
pub(crate) const MAT_GLOSS: [f32; 4] = [0.16, 0.72, 0.0, 0.0];
pub(crate) const MAT_METAL: [f32; 4] = [0.24, 0.80, 0.0, 0.0];

/// Per-face-shape organic contour parameters matching `:library:avatar`:
/// `(jaw_width, cheek_fullness, chin_drop, jaw_squareness, brow_width)`.
fn face_shape_profile(face_shape: i32) -> (f32, f32, f32, f32, f32) {
    match face_shape.rem_euclid(8) {
        1 => (0.78, 0.95, 0.015, 0.00, 0.96),
        2 => (0.96, 1.07, -0.018, 0.00, 1.02),
        3 => (0.98, 1.01, -0.008, 0.11, 1.01),
        4 => (0.80, 0.94, 0.036, 0.00, 0.96),
        5 => (0.71, 1.06, 0.020, 0.00, 1.04),
        6 => (0.76, 1.06, 0.012, 0.00, 0.93),
        7 => (1.03, 1.09, -0.022, 0.04, 1.00),
        _ => (0.84, 1.00, 0.000, 0.00, 0.99),
    }
}

/// Evaluate one point on the continuous organic parametric Yuu cockpit head at
/// `(theta, phi)` (`phi = 0` crown, `phi = PI` chin; `theta = 0` front `+Z`),
/// centered at `center` with half-extents `radii = [rx, ry, rz]`, expanded by `offset`.
pub(crate) fn yuu_head_point(
    theta: f32,
    phi: f32,
    face_shape: i32,
    center: Vec3,
    radii: Vec3,
    offset: f32,
) -> Vec3 {
    let (jaw_w, cheek_w, chin_drop, jaw_sq, brow_w) = face_shape_profile(face_shape);
    let sin_p = phi.sin().max(0.0);
    let cos_p = phi.cos();
    let sx = theta.sin();
    let cz = theta.cos();

    let lower = ((-cos_p - 0.04) / 0.96).clamp(0.0, 1.0);
    let upper = ((cos_p - 0.15) / 0.85).clamp(0.0, 1.0);
    let cheek = (1.0 - ((cos_p + 0.10) / 0.44).powi(2)).clamp(0.0, 1.0);
    let brow = (1.0 - ((cos_p - 0.36) / 0.28).powi(2)).clamp(0.0, 1.0);
    let front = cz.max(0.0);
    let back = (-cz).max(0.0);

    let jaw_taper = 1.0 - (1.0 - jaw_w) * lower.powf(1.22);
    let cheek_swell = cheek * ((cheek_w - 1.0) * 0.65 + front * 0.04);
    let jaw_corner = jaw_sq * lower * (1.0 - lower) * 4.0 * (sx * cz).abs();
    let brow_mod = brow * (brow_w - 1.0) * 0.45;
    let rx = (radii.x * (jaw_taper + cheek_swell + jaw_corner + brow_mod) + offset).max(0.03);
    let ry = if cos_p >= 0.0 {
        radii.y * (1.0 + 0.04 * upper) + offset
    } else {
        radii.y + chin_drop + offset
    };
    let mut rz = radii.z + offset;
    rz += 0.016 * back * (1.0 - lower);
    rz -= 0.032 * back * lower.powf(1.3);
    rz += 0.008 * brow * front;
    rz -= 0.022 * lower * lower * front;

    Vec3::new(center.x + sin_p * sx * rx, center.y + cos_p * ry, center.z + sin_p * cz * rz)
}

/// Evaluate one point on the bare cockpit head including the smooth sculpted 3D nose
/// (Gaussian bridge + cute rounded tip directly on the continuous head surface so it
/// shares seamless skin color and lighting — zero pasted-on nose primitive).
pub(crate) fn yuu_head_point_with_nose(
    theta: f32,
    phi: f32,
    face_shape: i32,
    center: Vec3,
    radii: Vec3,
    offset: f32,
) -> Vec3 {
    let mut p = yuu_head_point(theta, phi, face_shape, center, radii, offset);
    if theta.abs() < 1.0 {
        let nose_phi = 1.80f32;
        let tip = (-(theta / 0.16).powi(2) - ((phi - nose_phi) / 0.115).powi(2)).exp();
        let bridge = (-(theta / 0.095).powi(2) - ((phi - (nose_phi - 0.14)) / 0.155).powi(2)).exp();
        p.z += radii.z * (0.165 * tip + 0.060 * bridge);
        p.y -= radii.y * 0.015 * tip;
    }
    p
}

/// Emit a smooth parametric surface grid transformed through `put`, computing
/// exact area-weighted world-space vertex normals (seamless across seams/poles).
#[allow(clippy::too_many_arguments)]
pub(crate) fn emit_yuu_grid<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    grid: &[Vec<Vec3>],
    color: [f32; 3],
    mat: [f32; 4],
    wrap_u: bool,
    pole_start: bool,
    pole_end: bool,
) {
    let rows = grid.len();
    if rows < 2 {
        return;
    }
    let cols = grid[0].len();
    if cols < 2 {
        return;
    }
    let nv = rows - 1;
    let nu = cols - 1;

    // Transform grid points to world space once via `put`.
    let mut world = Vec::with_capacity(rows);
    for row in grid {
        let mut wr = Vec::with_capacity(cols);
        for p in row {
            wr.push(Vec3::from_array(put(p.x, p.y, p.z)));
        }
        world.push(wr);
    }

    let mut normals = vec![vec![Vec3::ZERO; cols]; rows];
    for iv in 0..nv {
        for iu in 0..nu {
            let (p00, p10, p11, p01) =
                (world[iv][iu], world[iv][iu + 1], world[iv + 1][iu + 1], world[iv + 1][iu]);
            let n0 = (p10 - p00).cross(p11 - p00);
            if n0.length_squared() > 1e-14 {
                normals[iv][iu] += n0;
                normals[iv][iu + 1] += n0;
                normals[iv + 1][iu + 1] += n0;
            }
            let n1 = (p11 - p00).cross(p01 - p00);
            if n1.length_squared() > 1e-14 {
                normals[iv][iu] += n1;
                normals[iv + 1][iu + 1] += n1;
                normals[iv + 1][iu] += n1;
            }
        }
    }

    if wrap_u {
        for rn in &mut normals {
            let sum = rn[0] + rn[nu];
            rn[0] = sum;
            rn[nu] = sum;
        }
    }
    if pole_start {
        let sum: Vec3 = normals[0].iter().copied().sum();
        for n in &mut normals[0] {
            *n = sum;
        }
    }
    if pole_end {
        let sum: Vec3 = normals[nv].iter().copied().sum();
        for n in &mut normals[nv] {
            *n = sum;
        }
    }
    if !pole_start && !pole_end && (world[0][0] - world[nv][0]).length_squared() < 1e-10 {
        let (first, rest) = normals.split_at_mut(nv);
        for (a, b) in first[0].iter_mut().zip(rest[0].iter_mut()) {
            let sum = *a + *b;
            *a = sum;
            *b = sum;
        }
    }
    for rn in &mut normals {
        for n in rn.iter_mut() {
            let len = n.length();
            *n = if len > 1e-7 { *n / len } else { Vec3::Y };
        }
    }

    let push = |out: &mut Vec<KartVertex>, p: Vec3, n: Vec3| {
        out.push(KartVertex::pbr(p.to_array(), n.to_array(), color, [0.0, 0.0], mat));
    };
    for iv in 0..nv {
        for iu in 0..nu {
            let (p00, p10, p11, p01) =
                (world[iv][iu], world[iv][iu + 1], world[iv + 1][iu + 1], world[iv + 1][iu]);
            let (n00, n10, n11, n01) = (
                normals[iv][iu],
                normals[iv][iu + 1],
                normals[iv + 1][iu + 1],
                normals[iv + 1][iu],
            );
            if (p10 - p00).cross(p11 - p00).length_squared() > 1e-14 {
                push(out, p00, n00);
                push(out, p10, n10);
                push(out, p11, n11);
            }
            if (p11 - p00).cross(p01 - p00).length_squared() > 1e-14 {
                push(out, p00, n00);
                push(out, p11, n11);
                push(out, p01, n01);
            }
        }
    }
}

/// Emit a smooth ellipsoid at `center` with `radii`.
#[allow(clippy::too_many_arguments)]
pub(crate) fn emit_yuu_ellipsoid<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: Vec3,
    radii: Vec3,
    nu: usize,
    nv: usize,
    color: [f32; 3],
    mat: [f32; 4],
) {
    let tau = std::f32::consts::TAU;
    let mut grid = Vec::with_capacity(nv + 1);
    for iv in 0..=nv {
        let phi = std::f32::consts::PI * (1.0 - iv as f32 / nv as f32);
        let (sp, cp) = (phi.sin(), phi.cos());
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let th = (iu as f32 / nu as f32) * tau;
            row.push(Vec3::new(
                center.x + sp * th.sin() * radii.x,
                center.y + cp * radii.y,
                center.z + sp * th.cos() * radii.z,
            ));
        }
        grid.push(row);
    }
    emit_yuu_grid(out, put, &grid, color, mat, true, true, true);
}

/// Emit a smooth vertical lofted surface across `(center, rx, rz)` rings.
#[allow(clippy::too_many_arguments)]
pub(crate) fn emit_yuu_loft<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    rings: &[(Vec3, f32, f32)],
    nu: usize,
    cap_start: bool,
    cap_end: bool,
    color: [f32; 3],
    mat: [f32; 4],
) {
    if rings.len() < 2 || nu < 3 {
        return;
    }
    let tau = std::f32::consts::TAU;
    let mut grid = Vec::with_capacity(rings.len() + 2);
    if cap_start {
        grid.push(vec![rings[0].0; nu + 1]);
    }
    for &(c, rx, rz) in rings {
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let th = (iu as f32 / nu as f32) * tau;
            row.push(Vec3::new(c.x + rx * th.sin(), c.y, c.z + rz * th.cos()));
        }
        grid.push(row);
    }
    if cap_end {
        grid.push(vec![rings[rings.len() - 1].0; nu + 1]);
    }
    emit_yuu_grid(out, put, &grid, color, mat, true, cap_start, cap_end);
}

/// Emit a smooth parallel-transport swept tube along a 3D spine polyline.
#[allow(clippy::too_many_arguments)]
pub(crate) fn emit_yuu_tube<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    spine: &[Vec3],
    rx: f32,
    ry: f32,
    n_around: usize,
    closed: bool,
    color: [f32; 3],
    mat: [f32; 4],
) {
    let n = spine.len();
    if n < 2 || n_around < 3 {
        return;
    }
    let tau = std::f32::consts::TAU;
    let count = if closed { n + 1 } else { n };
    let mut grid = Vec::with_capacity(count);
    let mut prev_b = Vec3::ZERO;
    for i in 0..count {
        let idx = i % n;
        let p = spine[idx];
        let prev = if idx == 0 {
            if closed {
                spine[n - 1]
            } else {
                spine[0]
            }
        } else {
            spine[idx - 1]
        };
        let next = if idx + 1 == n {
            if closed {
                spine[0]
            } else {
                spine[n - 1]
            }
        } else {
            spine[idx + 1]
        };
        let tan = (next - prev).normalize_or_zero();
        let tan = if tan.length_squared() < 1e-6 { Vec3::X } else { tan };
        let mut fb = if prev_b.length_squared() < 1e-6 {
            let hint = if tan.z.abs() < 0.9 { Vec3::Z } else { Vec3::Y };
            tan.cross(hint).normalize_or_zero()
        } else {
            let proj = prev_b - tan * prev_b.dot(tan);
            if proj.length_squared() > 1e-6 {
                proj.normalize()
            } else {
                tan.cross(Vec3::Y).normalize_or_zero()
            }
        };
        if fb.length_squared() < 1e-6 {
            fb = Vec3::X;
        }
        prev_b = fb;
        let fa = fb.cross(tan).normalize_or_zero();
        let mut row = Vec::with_capacity(n_around + 1);
        for iu in 0..=n_around {
            let a = (iu as f32 / n_around as f32) * tau;
            row.push(p + fb * (rx * a.sin()) + fa * (ry * a.cos()));
        }
        grid.push(row);
    }
    emit_yuu_grid(out, put, &grid, color, mat, true, false, false);
}

/// Emit a smooth swept tapered cubic-Bezier lock (hair spikes, curls, bangs, mustache).
#[allow(clippy::too_many_arguments)]
pub(crate) fn emit_yuu_bezier_lock<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    pts: [Vec3; 4],
    w_base: f32,
    h_base: f32,
    ref_center: Vec3,
    n_len: usize,
    n_around: usize,
    color: [f32; 3],
    mat: [f32; 4],
) {
    let tau = std::f32::consts::TAU;
    let mut grid = Vec::with_capacity(n_len + 1);
    for iv in 0..=n_len {
        let t = iv as f32 / n_len as f32;
        let u = 1.0 - t;
        let c = pts[0] * (u * u * u)
            + pts[1] * (3.0 * u * u * t)
            + pts[2] * (3.0 * u * t * t)
            + pts[3] * (t * t * t);
        let tan = ((pts[1] - pts[0]) * (3.0 * u * u)
            + (pts[2] - pts[1]) * (6.0 * u * t)
            + (pts[3] - pts[2]) * (3.0 * t * t))
            .normalize_or_zero();
        let tan = if tan.length_squared() < 1e-6 { Vec3::Y } else { tan };
        let up_h = (c - ref_center).normalize_or_zero();
        let mut right = tan.cross(if up_h.length_squared() > 1e-6 { up_h } else { Vec3::Z });
        if right.length_squared() < 1e-6 {
            right = tan.cross(Vec3::X);
        }
        right = right.normalize_or_zero();
        let out_n = right.cross(tan).normalize_or_zero();
        let prof =
            ((1.0 - t).max(0.0)).powf(0.62) * (0.72 + 0.28 * (t * std::f32::consts::PI).sin());
        let mut row = Vec::with_capacity(n_around + 1);
        for iu in 0..=n_around {
            let a = (iu as f32 / n_around as f32) * tau;
            row.push(c + right * (w_base * prof * a.sin()) + out_n * (h_base * prof * a.cos()));
        }
        grid.push(row);
    }
    emit_yuu_grid(out, put, &grid, color, mat, true, false, true);
}
