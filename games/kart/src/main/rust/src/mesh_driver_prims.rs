//! Unified stylized vinyl-toy 3D primitives shared across all 16 cockpit drivers.
//!
//! Provides chamfered octagonal heads, rounded domes, forward-tapered snouts/beaks,
//! tilted prisms, hexagonal/octagonal discs, floating collar rings, and expressive
//! specular-dot eyes so all 15 Scraplanders characters and My Yuu share one cohesive
//! chunky arcade proportion language while staying well inside the dynamic vertex budget.

use crate::mesh::{darken, quad, KartVertex};

/// Ghost translucency tint applied to Time Trials ghost drivers.
pub(crate) fn ghost_tint(col: [f32; 3], is_ghost: bool) -> [f32; 3] {
    if !is_ghost {
        return col;
    }
    [col[0] * 0.35 + 0.48, col[1] * 0.35 + 0.62, col[2] * 0.35 + 0.65]
}

/// Shared cockpit geometry coordinates & palette for one Scraplanders driver.
pub(crate) struct DriverCtx {
    pub lean: f32,
    pub head_y: f32,
    pub head_z: f32,
    pub torso_w: f32,
    pub torso_h: f32,
    pub accent: [f32; 3],
    pub secondary: [f32; 3],
    pub is_ghost: bool,
}

impl DriverCtx {
    pub(crate) fn col(&self, rgb: [f32; 3]) -> [f32; 3] {
        ghost_tint(rgb, self.is_ghost)
    }
}

/// Axis-aligned 5-face box (bottom-center `center`, extents `size`).
pub(crate) fn emit_box<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    size: [f32; 3],
    color: [f32; 3],
) {
    emit_wedge(out, put, center, size, 1.0, color);
}

/// Vertically tapered 5-face prism (bottom-center `center`, `top_scale` tapers X/Z at top).
pub(crate) fn emit_wedge<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    size: [f32; 3],
    top_scale: f32,
    color: [f32; 3],
) {
    emit_prism(
        out,
        put,
        center,
        [size[0], size[2]],
        [0.0, size[1], 0.0],
        [size[0] * top_scale, size[2] * top_scale],
        color,
    );
}

/// General tilted & tapered 5-face prism from `base_center` (`[bw, bd]`) to `+top_offset` (`[tw, td]`).
pub(crate) fn emit_prism<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    base_center: [f32; 3],
    base_xz: [f32; 2],
    top_offset: [f32; 3],
    top_xz: [f32; 2],
    color: [f32; 3],
) {
    let (bx, by, bz) = (base_center[0], base_center[1], base_center[2]);
    let (tx, ty, tz) = (bx + top_offset[0], by + top_offset[1], bz + top_offset[2]);
    let (bhx, bhz) = (base_xz[0] * 0.5, base_xz[1] * 0.5);
    let (thx, thz) = (top_xz[0] * 0.5, top_xz[1] * 0.5);
    let b0 = put(bx - bhx, by, bz - bhz);
    let b1 = put(bx + bhx, by, bz - bhz);
    let b2 = put(bx - bhx, by, bz + bhz);
    let b3 = put(bx + bhx, by, bz + bhz);
    let t0 = put(tx - thx, ty, tz - thz);
    let t1 = put(tx + thx, ty, tz - thz);
    let t2 = put(tx - thx, ty, tz + thz);
    let t3 = put(tx + thx, ty, tz + thz);
    quad(out, t0, t1, t2, t3, color);
    quad(out, b2, b3, t2, t3, darken(color, 0.92));
    quad(out, b1, b0, t1, t0, darken(color, 0.85));
    quad(out, b0, b2, t0, t2, darken(color, 0.78));
    quad(out, b3, b1, t3, t1, darken(color, 0.78));
}

/// Forward-projecting tapered snout or curved beak along `+Z` (starts at `base_center` bottom-back).
pub(crate) fn emit_z_wedge<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    base_center: [f32; 3],
    size: [f32; 3],
    tip_scale: [f32; 2],
    tip_dy: f32,
    color: [f32; 3],
) {
    let (cx, by, bz) = (base_center[0], base_center[1], base_center[2]);
    let (bhx, bh, len) = (size[0] * 0.5, size[1], size[2]);
    let cy_mid = by + bh * 0.5 + tip_dy;
    let thx = bhx * tip_scale[0];
    let thy = bh * 0.5 * tip_scale[1];
    let fz = bz + len;
    let bl = put(cx - bhx, by, bz);
    let br = put(cx + bhx, by, bz);
    let tl = put(cx - bhx, by + bh, bz);
    let tr = put(cx + bhx, by + bh, bz);
    let fbl = put(cx - thx, cy_mid - thy, fz);
    let fbr = put(cx + thx, cy_mid - thy, fz);
    let ftl = put(cx - thx, cy_mid + thy, fz);
    let ftr = put(cx + thx, cy_mid + thy, fz);
    quad(out, tl, tr, ftl, ftr, color);
    quad(out, fbl, fbr, ftl, ftr, darken(color, 0.94));
    quad(out, bl, br, fbl, fbr, darken(color, 0.72));
    quad(out, bl, fbl, tl, ftl, darken(color, 0.80));
    quad(out, fbr, br, ftr, tr, darken(color, 0.80));
}

/// Octagonal 3-tier chamfered vinyl-toy head (162 verts, unified silhouette across all 16 drivers).
pub(crate) fn emit_vinyl_head<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    size: [f32; 3],
    color: [f32; 3],
) {
    emit_oct_tiers(
        out,
        put,
        center,
        size,
        &[(0.0, 0.80), (0.16, 1.00), (0.78, 1.00), (1.00, 0.72)],
        color,
    );
}

/// Rounded 8-sided dome / carapace (162 verts, for copper critters and hover-droids).
pub(crate) fn emit_dome<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    size: [f32; 3],
    color: [f32; 3],
) {
    emit_oct_tiers(
        out,
        put,
        center,
        size,
        &[(0.0, 0.94), (0.42, 1.00), (0.76, 0.78), (1.00, 0.38)],
        color,
    );
}

/// Multi-tier chamfered octagonal stack: `rings` are `(y_frac, xz_scale)`.
fn emit_oct_tiers<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    size: [f32; 3],
    rings: &[(f32, f32)],
    color: [f32; 3],
) {
    const CH: f32 = 0.64;
    const OCT: [(f32, f32); 8] = [
        (-CH, 1.0),
        (CH, 1.0),
        (1.0, CH),
        (1.0, -CH),
        (CH, -1.0),
        (-CH, -1.0),
        (-1.0, -CH),
        (-1.0, CH),
    ];
    const SHADE: [f32; 8] = [0.94, 0.87, 0.79, 0.76, 0.83, 0.76, 0.79, 0.87];
    let (cx, cy, cz) = (center[0], center[1], center[2]);
    let (hx, sy, hz) = (size[0] * 0.5, size[1], size[2] * 0.5);
    let mut prev: [[f32; 3]; 8] = [[0.0; 3]; 8];
    for (r_idx, &(yf, sc)) in rings.iter().enumerate() {
        let mut curr = [[0.0; 3]; 8];
        for i in 0..8 {
            curr[i] = put(cx + OCT[i].0 * hx * sc, cy + sy * yf, cz + OCT[i].1 * hz * sc);
        }
        if r_idx > 0 {
            let tier_k = if r_idx == 1 {
                0.86
            } else if r_idx == rings.len() - 1 {
                0.98
            } else {
                1.0
            };
            for i in 0..8 {
                let j = (i + 1) % 8;
                quad(out, prev[i], prev[j], curr[i], curr[j], darken(color, SHADE[i] * tier_k));
            }
        }
        prev = curr;
    }
    let top_col = color;
    for i in 1..7 {
        let n = crate::mesh::tri_normal(prev[0], prev[i], prev[i + 1]);
        for p in [prev[0], prev[i], prev[i + 1]] {
            out.push(KartVertex::flat(p, n, top_col));
        }
    }
}

/// 6-sided rounded disc facing `+Z` (`radii = [rx, ry]`, 48 verts front+rim or 60 with back).
pub(crate) fn emit_hex_disc_z<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    radii: [f32; 2],
    depth: f32,
    with_back: bool,
    color: [f32; 3],
) {
    const HEX: [(f32, f32); 6] =
        [(1.0, 0.0), (0.5, 0.866), (-0.5, 0.866), (-1.0, 0.0), (-0.5, -0.866), (0.5, -0.866)];
    let (cx, cy, cz) = (center[0], center[1], center[2]);
    let (rx, ry) = (radii[0], radii[1]);
    let (zb, zf) = (cz - depth * 0.5, cz + depth * 0.5);
    let mut b = [[0.0; 3]; 6];
    let mut f = [[0.0; 3]; 6];
    for i in 0..6 {
        b[i] = put(cx + HEX[i].0 * rx, cy + HEX[i].1 * ry, zb);
        f[i] = put(cx + HEX[i].0 * rx, cy + HEX[i].1 * ry, zf);
    }
    for i in 0..6 {
        let j = (i + 1) % 6;
        let k = if i < 2 {
            0.96
        } else if i == 2 || i == 5 {
            0.84
        } else {
            0.74
        };
        quad(out, b[i], b[j], f[i], f[j], darken(color, k));
    }
    let fcol = darken(color, 0.96);
    for i in 1..5 {
        let n = crate::mesh::tri_normal(f[0], f[i], f[i + 1]);
        for p in [f[0], f[i], f[i + 1]] {
            out.push(KartVertex::flat(p, n, fcol));
        }
    }
    if with_back {
        let bcol = darken(color, 0.82);
        for i in 1..5 {
            let n = crate::mesh::tri_normal(b[0], b[i + 1], b[i]);
            for p in [b[0], b[i + 1], b[i]] {
                out.push(KartVertex::flat(p, n, bcol));
            }
        }
    }
}

/// 6-sided rounded disc facing `±X` for side-mounted headphones & sensor pods (`radii = [ry, rz]`).
pub(crate) fn emit_hex_disc_x<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    radii: [f32; 2],
    width: f32,
    color: [f32; 3],
) {
    const HEX: [(f32, f32); 6] =
        [(1.0, 0.0), (0.5, 0.866), (-0.5, 0.866), (-1.0, 0.0), (-0.5, -0.866), (0.5, -0.866)];
    let (cx, cy, cz) = (center[0], center[1], center[2]);
    let (ry, rz) = (radii[0], radii[1]);
    let (x0, x1) = (cx - width * 0.5, cx + width * 0.5);
    let mut l = [[0.0; 3]; 6];
    let mut r = [[0.0; 3]; 6];
    for i in 0..6 {
        l[i] = put(x0, cy + HEX[i].0 * ry, cz + HEX[i].1 * rz);
        r[i] = put(x1, cy + HEX[i].0 * ry, cz + HEX[i].1 * rz);
    }
    for i in 0..6 {
        let j = (i + 1) % 6;
        let k = if i < 2 {
            0.98
        } else if i == 2 || i == 5 {
            0.85
        } else {
            0.72
        };
        quad(out, l[i], l[j], r[i], r[j], darken(color, k));
    }
    let cap = darken(color, 0.88);
    for i in 1..5 {
        let nr = crate::mesh::tri_normal(r[0], r[i], r[i + 1]);
        for p in [r[0], r[i], r[i + 1]] {
            out.push(KartVertex::flat(p, nr, cap));
        }
        let nl = crate::mesh::tri_normal(l[0], l[i + 1], l[i]);
        for p in [l[0], l[i + 1], l[i]] {
            out.push(KartVertex::flat(p, nl, cap));
        }
    }
}

/// Horizontal 8-sided glowing collar or hover-ring around the neck (96 verts, emissive!).
pub(crate) fn emit_ring_y<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    rx: f32,
    rz: f32,
    height: f32,
    color: [f32; 3],
) {
    const OCT: [(f32, f32); 8] = [
        (-0.55, 1.0),
        (0.55, 1.0),
        (1.0, 0.55),
        (1.0, -0.55),
        (0.55, -1.0),
        (-0.55, -1.0),
        (-1.0, -0.55),
        (-1.0, 0.55),
    ];
    let (cx, cy, cz) = (center[0], center[1], center[2]);
    let mut bot = [[0.0; 3]; 8];
    let mut top = [[0.0; 3]; 8];
    let mut inn = [[0.0; 3]; 8];
    for i in 0..8 {
        bot[i] = put(cx + OCT[i].0 * rx, cy, cz + OCT[i].1 * rz);
        top[i] = put(cx + OCT[i].0 * rx, cy + height, cz + OCT[i].1 * rz);
        inn[i] = put(cx + OCT[i].0 * rx * 0.78, cy + height, cz + OCT[i].1 * rz * 0.78);
    }
    let glow_mat = [0.22, 0.75, 0.95, 0.0];
    for i in 0..8 {
        let j = (i + 1) % 8;
        crate::mesh::quad_mat(out, bot[i], bot[j], top[i], top[j], darken(color, 0.92), glow_mat);
        crate::mesh::quad_mat(out, top[i], top[j], inn[i], inn[j], color, glow_mat);
    }
}

/// Crisp front-facing quad (`+Z` plane) for specular eye dots, emblems, pinstripes, and rivets (6 verts).
pub(crate) fn emit_front_quad<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    w: f32,
    h: f32,
    color: [f32; 3],
) {
    let (cx, cy, cz) = (center[0], center[1], center[2]);
    let (hx, hy) = (w * 0.5, h * 0.5);
    quad(
        out,
        put(cx - hx, cy - hy, cz),
        put(cx + hx, cy - hy, cz),
        put(cx - hx, cy + hy, cz),
        put(cx + hx, cy + hy, cz),
        color,
    );
}

/// Unified expressive vinyl-toy eyes: crisp dark eye cubes + bright specular highlight dots (72 verts).
pub(crate) fn emit_eye_pair<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    pos: [f32; 3],
    spread: f32,
    size: f32,
    eye_col: [f32; 3],
    glint_col: [f32; 3],
) {
    let (x, y, z) = (pos[0], pos[1], pos[2]);
    for s in [-1.0f32, 1.0] {
        let ex = x + s * spread;
        emit_box(out, put, [ex, y, z], [size, size, 0.045], eye_col);
        emit_front_quad(
            out,
            put,
            [ex - size * 0.18, y + size * 0.68, z + 0.026],
            size * 0.36,
            size * 0.36,
            glint_col,
        );
    }
}
