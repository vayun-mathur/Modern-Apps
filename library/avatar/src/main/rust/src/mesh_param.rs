// Shared smooth parametric 3D surface builders with exact area-weighted
// vertex normals and 4-weight skeletal skinning.
//
// Included by `mesh.rs` (same module scope) so every `.rs` file stays < 500 lines.

use glam::{Quat, Vec3};

/// 4-bone linear-blend skinning binding for a parametric vertex.
#[derive(Clone, Copy, Debug)]
struct SkinBind {
    joints: [f32; 4],
    weights: [f32; 4],
}

impl SkinBind {
    /// Rigid 100% binding to one joint.
    fn rigid(joint: f32) -> Self {
        Self { joints: [joint, 0.0, 0.0, 0.0], weights: [1.0, 0.0, 0.0, 0.0] }
    }

    /// Smooth 2-bone blend (`w1` on `j1`, `1 - w1` on `j0`).
    fn blend2(j0: f32, j1: f32, w1: f32) -> Self {
        let b = w1.clamp(0.0, 1.0);
        if b <= 1e-5 {
            Self::rigid(j0)
        } else if b >= 1.0 - 1e-5 {
            Self::rigid(j1)
        } else {
            Self { joints: [j0, j1, 0.0, 0.0], weights: [1.0 - b, b, 0.0, 0.0] }
        }
    }
}

/// One sampled vertex on a `(u, v)` parametric surface grid.
#[derive(Clone, Copy)]
struct GridPt {
    pos: Vec3,
    uv: [f32; 2],
    skin: SkinBind,
}

/// Emit a smooth parametric `(nu + 1) × (nv + 1)` surface grid with exact
/// area-weighted vertex normals (seamless across periodic U seams and poles).
///
/// Convention: `iv` increases along `+T` (bottom→top / start→end) and `iu`
/// winds counter-clockwise around `+T` so `dP/du × dP/dv` always points outward.
fn emit_smooth_grid(
    out: &mut Vec<YuuVertex>,
    grid: &[Vec<GridPt>],
    slot: MaterialSlot,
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
    let mut normals = vec![vec![Vec3::ZERO; cols]; rows];

    // Accumulate area-weighted face normals onto every incident vertex.
    for iv in 0..nv {
        for iu in 0..nu {
            let p00 = grid[iv][iu].pos;
            let p10 = grid[iv][iu + 1].pos;
            let p11 = grid[iv + 1][iu + 1].pos;
            let p01 = grid[iv + 1][iu].pos;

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

    // Weld periodic U seam normals so lighting never shows a crease at theta = 0.
    if wrap_u {
        for row_n in &mut normals {
            let sum = row_n[0] + row_n[nu];
            row_n[0] = sum;
            row_n[nu] = sum;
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
    if !pole_start && !pole_end && (grid[0][0].pos - grid[nv][0].pos).length_squared() < 1e-10 {
        let (first, rest) = normals.split_at_mut(nv);
        for (a, b) in first[0].iter_mut().zip(rest[0].iter_mut()) {
            let sum = *a + *b;
            *a = sum;
            *b = sum;
        }
    }

    for row_n in &mut normals {
        for n in row_n.iter_mut() {
            let len = n.length();
            *n = if len > 1e-7 { *n / len } else { Vec3::Y };
        }
    }

    let uv_rect = material_uv_rect(slot);
    let map_uv = |uv: [f32; 2]| -> [f32; 2] {
        [
            uv_rect[0] + uv[0].clamp(0.0, 1.0) * (uv_rect[2] - uv_rect[0]),
            uv_rect[1] + uv[1].clamp(0.0, 1.0) * (uv_rect[3] - uv_rect[1]),
        ]
    };
    let push_v = |out: &mut Vec<YuuVertex>, pt: GridPt, n: Vec3| {
        out.push(YuuVertex {
            pos: pt.pos.to_array(),
            normal: n.to_array(),
            uv: map_uv(pt.uv),
            joints: pt.skin.joints,
            weights: pt.skin.weights,
        });
    };

    for iv in 0..nv {
        for iu in 0..nu {
            let (g00, g10, g11, g01) = (
                grid[iv][iu],
                grid[iv][iu + 1],
                grid[iv + 1][iu + 1],
                grid[iv + 1][iu],
            );
            let (n00, n10, n11, n01) = (
                normals[iv][iu],
                normals[iv][iu + 1],
                normals[iv + 1][iu + 1],
                normals[iv + 1][iu],
            );
            if (g10.pos - g00.pos).cross(g11.pos - g00.pos).length_squared() > 1e-14 {
                push_v(out, g00, n00);
                push_v(out, g10, n10);
                push_v(out, g11, n11);
            }
            if (g11.pos - g00.pos).cross(g01.pos - g00.pos).length_squared() > 1e-14 {
                push_v(out, g00, n00);
                push_v(out, g11, n11);
                push_v(out, g01, n01);
            }
        }
    }
}

/// Emit a smooth parametric `(theta, phi)` organic ellipsoid/dome with a custom
/// surface deformation closure `shape(theta, phi_from_south, unit_dir) -> local_pos`.
#[allow(clippy::too_many_arguments)]
fn emit_parametric_surface<F, S>(
    out: &mut Vec<YuuVertex>,
    nu: usize,
    nv: usize,
    phi_min: f32,
    phi_max: f32,
    slot: MaterialSlot,
    pole_start: bool,
    pole_end: bool,
    shape: F,
    skin_fn: S,
) where
    F: Fn(f32, f32, Vec3) -> Vec3,
    S: Fn(Vec3, f32) -> SkinBind,
{
    let tau = std::f32::consts::TAU;
    let mut grid = Vec::with_capacity(nv + 1);
    for iv in 0..=nv {
        let v = iv as f32 / nv as f32;
        // `phi` runs from `phi_min` (bottom/south, PI) down to `phi_max` (top/north, 0)
        // so `iv` increases upward (+Y).
        let phi = phi_min + (phi_max - phi_min) * v;
        let sin_p = phi.sin();
        let cos_p = phi.cos();
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let u = iu as f32 / nu as f32;
            let theta = u * tau;
            let dir = Vec3::new(sin_p * theta.sin(), cos_p, sin_p * theta.cos());
            let pos = shape(theta, phi, dir);
            let skin = skin_fn(pos, v);
            row.push(GridPt { pos, uv: [u, 1.0 - v], skin });
        }
        grid.push(row);
    }
    emit_smooth_grid(out, &grid, slot, true, pole_start, pole_end);
}

/// One cross-sectional ring along a smooth multi-ring lofted surface.
#[derive(Clone, Copy)]
struct LoftRing {
    center: Vec3,
    rx: f32,
    rz: f32,
    rot: Quat,
    skin: SkinBind,
    v_uv: f32,
}

impl LoftRing {
    fn axis_aligned(center: Vec3, rx: f32, rz: f32, skin: SkinBind, v_uv: f32) -> Self {
        Self { center, rx, rz, rot: Quat::IDENTITY, skin, v_uv }
    }
}

/// Emit a smooth lofted tube across `rings` with `nu` radial segments and optional
/// smooth pole closures at start and end.
fn emit_lofted_rings(
    out: &mut Vec<YuuVertex>,
    rings: &[LoftRing],
    nu: usize,
    slot: MaterialSlot,
    cap_start: bool,
    cap_end: bool,
) {
    if rings.len() < 2 || nu < 3 {
        return;
    }
    let tau = std::f32::consts::TAU;
    let total_rows = rings.len() + usize::from(cap_start) + usize::from(cap_end);
    let mut grid = Vec::with_capacity(total_rows);

    let push_pole = |grid: &mut Vec<Vec<GridPt>>, r: LoftRing, offset: Vec3| {
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let u = iu as f32 / nu as f32;
            row.push(GridPt { pos: r.center + offset, uv: [u, r.v_uv], skin: r.skin });
        }
        grid.push(row);
    };

    if cap_start {
        let dir = (rings[0].center - rings[1].center).normalize_or_zero();
        let bulge = (rings[0].rx.min(rings[0].rz) * 0.25).min(0.015);
        push_pole(&mut grid, rings[0], dir * bulge);
    }

    for r in rings {
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let u = iu as f32 / nu as f32;
            let theta = u * tau;
            let local = Vec3::new(r.rx * theta.sin(), 0.0, r.rz * theta.cos());
            let pos = r.center + r.rot * local;
            row.push(GridPt { pos, uv: [u, r.v_uv], skin: r.skin });
        }
        grid.push(row);
    }

    if cap_end {
        let last = rings.len() - 1;
        let dir = (rings[last].center - rings[last - 1].center).normalize_or_zero();
        let bulge = (rings[last].rx.min(rings[last].rz) * 0.25).min(0.015);
        push_pole(&mut grid, rings[last], dir * bulge);
    }

    emit_smooth_grid(out, &grid, slot, true, cap_start, cap_end);
}

/// Evaluate a cubic Bezier curve at parameter `t` in `0..=1`.
fn cubic_bezier(p0: Vec3, p1: Vec3, p2: Vec3, p3: Vec3, t: f32) -> Vec3 {
    let u = 1.0 - t;
    p0 * (u * u * u) + p1 * (3.0 * u * u * t) + p2 * (3.0 * u * t * t) + p3 * (t * t * t)
}

/// Evaluate the first derivative of a cubic Bezier curve at `t`.
fn cubic_bezier_tan(p0: Vec3, p1: Vec3, p2: Vec3, p3: Vec3, t: f32) -> Vec3 {
    let u = 1.0 - t;
    (p1 - p0) * (3.0 * u * u) + (p2 - p1) * (6.0 * u * t) + (p3 - p2) * (3.0 * t * t)
}

/// Emit a smooth swept tapered volumetric ribbon/lock along a cubic Bezier curve
/// (used for sculpted hair locks, curved mustaches, drawstrings, and temple arms).
#[allow(clippy::too_many_arguments)]
fn emit_swept_bezier_lock(
    out: &mut Vec<YuuVertex>,
    pts: [Vec3; 4],
    width_base: f32,
    thick_base: f32,
    ref_outward: Vec3,
    n_len: usize,
    n_around: usize,
    slot: MaterialSlot,
    skin_start: SkinBind,
    skin_end: SkinBind,
) {
    let tau = std::f32::consts::TAU;
    let mut grid = Vec::with_capacity(n_len + 1);
    for iv in 0..=n_len {
        let t = iv as f32 / n_len as f32;
        let center = cubic_bezier(pts[0], pts[1], pts[2], pts[3], t);
        let tan = cubic_bezier_tan(pts[0], pts[1], pts[2], pts[3], t).normalize_or_zero();
        let tan = if tan.length_squared() < 1e-6 { Vec3::Y } else { tan };
        let up_hint = (center - ref_outward).normalize_or_zero();
        let mut right = tan.cross(if up_hint.length_squared() > 1e-6 { up_hint } else { Vec3::Z });
        if right.length_squared() < 1e-6 {
            right = tan.cross(Vec3::X);
        }
        right = right.normalize_or_zero();
        let out_n = right.cross(tan).normalize_or_zero();

        // Full volume through the base/body, tapering smoothly to a crisp tip.
        let profile = ((1.0 - t).max(0.0)).powf(0.62) * (0.72 + 0.28 * (t * std::f32::consts::PI).sin());
        let w = width_base * profile;
        let h = thick_base * profile;
        let skin = if t < 0.5 { skin_start } else { skin_end };

        let mut row = Vec::with_capacity(n_around + 1);
        for iu in 0..=n_around {
            let u = iu as f32 / n_around as f32;
            let a = u * tau;
            // `a` winds CCW around `+tan`: `right * cos(a) + out_n * sin(a)`?
            // Check: at a=0, pos=+right; dP/du = +out_n; dP/dv = +tan.
            // dP/du × dP/dv = out_n × tan = -right (inward!).
            // So use `right * sin(a) + out_n * cos(a)`: at a=0, pos=+out_n, dP/du=+right,
            // dP/du × dP/dv = right × tan = +out_n (OUTWARD!).
            let offset = right * (w * a.sin()) + out_n * (h * a.cos());
            row.push(GridPt { pos: center + offset, uv: [u, t], skin });
        }
        grid.push(row);
    }
    emit_smooth_grid(out, &grid, slot, true, false, true);
}

/// Emit a smooth swept circular/oval tube along a closed or open 3D polyline
/// (used for glasses rims, headphone headbands, collar rings, crown circlets, hair ties).
#[allow(clippy::too_many_arguments)]
fn emit_swept_tube(
    out: &mut Vec<YuuVertex>,
    spine: &[Vec3],
    rx: f32,
    ry: f32,
    n_around: usize,
    closed: bool,
    slot: MaterialSlot,
    skin: SkinBind,
) {
    let n = spine.len();
    if n < 2 || n_around < 3 {
        return;
    }
    let tau = std::f32::consts::TAU;
    let ring_count = if closed { n + 1 } else { n };
    let mut grid = Vec::with_capacity(ring_count);
    let mut prev_norm = Vec3::ZERO;

    for i in 0..ring_count {
        let idx = i % n;
        let center = spine[idx];
        let prev = if idx == 0 {
            if closed { spine[n - 1] } else { spine[0] }
        } else {
            spine[idx - 1]
        };
        let next = if idx + 1 == n {
            if closed { spine[0] } else { spine[n - 1] }
        } else {
            spine[idx + 1]
        };
        let tan = (next - prev).normalize_or_zero();
        let tan = if tan.length_squared() < 1e-6 { Vec3::X } else { tan };

        // Parallel transport frame so curved tubes never twist.
        let mut frame_b = if prev_norm.length_squared() < 1e-6 {
            let hint = if tan.z.abs() < 0.9 { Vec3::Z } else { Vec3::Y };
            tan.cross(hint).normalize_or_zero()
        } else {
            let proj = prev_norm - tan * prev_norm.dot(tan);
            if proj.length_squared() > 1e-6 {
                proj.normalize()
            } else {
                tan.cross(Vec3::Y).normalize_or_zero()
            }
        };
        if frame_b.length_squared() < 1e-6 {
            frame_b = Vec3::X;
        }
        prev_norm = frame_b;
        let frame_a = frame_b.cross(tan).normalize_or_zero();

        let v = i as f32 / (ring_count - 1).max(1) as f32;
        let mut row = Vec::with_capacity(n_around + 1);
        for iu in 0..=n_around {
            let u = iu as f32 / n_around as f32;
            let a = u * tau;
            // At a=0: pos = +frame_a, dP/du = +frame_b, dP/dv = +tan,
            // dP/du × dP/dv = frame_b × tan = +frame_a (OUTWARD!).
            let offset = frame_b * (rx * a.sin()) + frame_a * (ry * a.cos());
            row.push(GridPt { pos: center + offset, uv: [u, v], skin });
        }
        grid.push(row);
    }

    // Weld closed tube start/end seamlessly by wrapping V if closed.
    emit_smooth_grid(out, &grid, slot, true, false, false);
}

/// Emit a smooth rotated ellipsoid (useful for rounded palms, ears, buttons, jewels, buns).
#[allow(clippy::too_many_arguments)]
fn emit_ellipsoid(
    out: &mut Vec<YuuVertex>,
    center: Vec3,
    radii: Vec3,
    rot: Quat,
    nu: usize,
    nv: usize,
    slot: MaterialSlot,
    skin: SkinBind,
) {
    emit_parametric_surface(
        out,
        nu,
        nv,
        std::f32::consts::PI,
        0.0,
        slot,
        true,
        true,
        |_theta, _phi, dir| center + rot * (dir * radii),
        |_pos, _v| skin,
    );
}
