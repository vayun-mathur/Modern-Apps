// High-resolution anti-aliased Nintendo/Mii-style facial feature painter baked
// directly onto the continuous 512×256 spherical head skin block (`HeadFace`),
// guaranteeing zero pasted-on face seams and exact skin-tone continuity.
//
// Included by `atlas.rs` (same module scope).

fn paint_face_features(px: &mut [u8], traits: &YuuTraits, skin: [u8; 4], blinking: bool) {
    let dark = [0x1C, 0x16, 0x13];
    let white = [0xFE, 0xFE, 0xFF];
    let eye_tint = rgb_to_rgba(traits.eye_rgb());
    let brow_tint = rgb_to_rgba(traits.brow_rgb());
    let mouth_tint = rgb_to_rgba(traits.mouth_rgb());

    paint_blush_and_overlays(px, traits, [0x26, 0x1C, 0x15]);
    paint_nose_shading(px, traits, skin);
    paint_eyes(px, traits, eye_tint, dark, white, skin, blinking);
    paint_brows(px, traits, [brow_tint[0], brow_tint[1], brow_tint[2]]);
    paint_mouth(px, traits, mouth_tint, white, dark);
}

fn face_bounds(min_x: f32, max_x: f32, min_y: f32, max_y: f32) -> (usize, usize, usize, usize) {
    (
        min_x.floor().max(FACE_X as f32) as usize,
        max_x.ceil().min((FACE_X + FACE_W - 1) as f32) as usize,
        min_y.floor().max((FACE_Y + 2) as f32) as usize,
        max_y.ceil().min((FACE_Y + FACE_H - 3) as f32) as usize,
    )
}

/// Anti-aliased rotated filled ellipse clamped to the `HeadFace` block.
#[allow(clippy::too_many_arguments)]
fn fill_aa_ellipse(
    px: &mut [u8],
    cx: f32,
    cy: f32,
    rx: f32,
    ry: f32,
    angle: f32,
    color: [u8; 3],
    alpha_mul: f32,
) {
    let rmax = rx.max(ry) + 2.0;
    let (x0, x1, y0, y1) = face_bounds(cx - rmax, cx + rmax, cy - rmax, cy + rmax);
    let (ca, sa) = (angle.cos(), angle.sin());
    let feather = 1.25 / rx.min(ry).max(1.5);
    for y in y0..=y1 {
        for x in x0..=x1 {
            let (dx, dy) = (x as f32 - cx, y as f32 - cy);
            let lx = (dx * ca + dy * sa) / rx.max(0.5);
            let ly = (-dx * sa + dy * ca) / ry.max(0.5);
            let cov = ((1.0 + feather * 0.5 - (lx * lx + ly * ly).sqrt()) / feather).clamp(0.0, 1.0);
            if cov > 0.0 {
                blend_px(px, x, y, color, cov * alpha_mul);
            }
        }
    }
}

/// Anti-aliased quadratic Bezier stroke with smooth rounded ends and tapered width.
#[allow(clippy::too_many_arguments)]
fn stroke_aa_quad(
    px: &mut [u8],
    p0: [f32; 2],
    p1: [f32; 2],
    p2: [f32; 2],
    r_mid: f32,
    r_end: f32,
    color: [u8; 3],
    alpha_mul: f32,
) {
    let pad = r_mid.max(r_end) + 2.5;
    let (x0, x1, y0, y1) = face_bounds(
        p0[0].min(p1[0]).min(p2[0]) - pad,
        p0[0].max(p1[0]).max(p2[0]) + pad,
        p0[1].min(p1[1]).min(p2[1]) - pad,
        p0[1].max(p1[1]).max(p2[1]) + pad,
    );
    const STEPS: usize = 18;
    let mut pts = [[0.0f32; 3]; STEPS + 1];
    for (i, slot) in pts.iter_mut().enumerate() {
        let t = i as f32 / STEPS as f32;
        let u = 1.0 - t;
        *slot = [
            u * u * p0[0] + 2.0 * u * t * p1[0] + t * t * p2[0],
            u * u * p0[1] + 2.0 * u * t * p1[1] + t * t * p2[1],
            r_end + (r_mid - r_end) * (t * std::f32::consts::PI).sin(),
        ];
    }
    for y in y0..=y1 {
        let fy = y as f32;
        for x in x0..=x1 {
            let fx = x as f32;
            let mut best = 0.0f32;
            for seg in 0..STEPS {
                let (a, b) = (pts[seg], pts[seg + 1]);
                let (abx, aby) = (b[0] - a[0], b[1] - a[1]);
                let ab2 = abx * abx + aby * aby;
                let s = if ab2 > 1e-6 {
                    (((fx - a[0]) * abx + (fy - a[1]) * aby) / ab2).clamp(0.0, 1.0)
                } else {
                    0.0
                };
                let dist = ((fx - (a[0] + abx * s)).powi(2) + (fy - (a[1] + aby * s)).powi(2)).sqrt();
                let rad = a[2] + (b[2] - a[2]) * s;
                best = best.max(((rad + 0.65 - dist) / 1.30).clamp(0.0, 1.0));
            }
            if best > 0.0 {
                blend_px(px, x, y, color, best * alpha_mul);
            }
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn paint_eyes(
    px: &mut [u8],
    traits: &YuuTraits,
    iris: [u8; 4],
    dark: [u8; 3],
    white: [u8; 3],
    skin: [u8; 4],
    blinking: bool,
) {
    let spacing = 0.25 + traits.eye_spacing.clamp(0.0, 1.0) * 0.14;
    let eye_phi = 1.50 - (traits.eye_height.clamp(0.0, 1.0) - 0.5) * 0.22;
    let sc = 0.78 + traits.eye_size.clamp(0.0, 1.0) * 0.44;
    let user_rot = (traits.eye_rotation.clamp(0.0, 1.0) - 0.5) * 0.28;
    let style = (traits.eye_style.max(0) as usize) % 12;
    let archetype = style % 6;
    let skin_rgb = [skin[0], skin[1], skin[2]];

    for (idx, side) in [-1.0f32, 1.0].into_iter().enumerate() {
        let cx = theta_to_px(side * spacing);
        let cy = phi_to_px(eye_phi);
        let rot = side * user_rot;

        if blinking {
            let hw = 10.5 * sc;
            stroke_aa_quad(px, [cx - hw, cy - 1.0], [cx, cy + 4.2 * sc], [cx + hw, cy - 1.0], 2.0 * sc, 1.0 * sc, dark, 0.96);
            continue;
        }
        if archetype == 2 || (style == 8 && idx == 1) {
            let hw = 10.5 * sc;
            stroke_aa_quad(px, [cx - hw, cy + 2.8 * sc], [cx, cy - 7.5 * sc], [cx + hw, cy + 2.8 * sc], 2.3 * sc, 1.1 * sc, dark, 0.98);
            continue;
        }

        let (rx, ry): (f32, f32) = match archetype {
            0 => (10.2 * sc, 10.8 * sc),
            1 => (10.8 * sc, 8.8 * sc),
            3 => (10.8 * sc, 8.2 * sc),
            4 => (11.2 * sc, 12.2 * sc),
            5 => (10.8 * sc, 11.4 * sc),
            _ => (10.2 * sc, 10.4 * sc),
        };
        fill_aa_ellipse(px, cx, cy, rx, ry, rot, white, 1.0);

        // Rich vertical-gradient iris + dark limbal ring.
        let (irx, iry, icy) = (rx * 0.68, ry * 0.78, cy + 0.5 * sc);
        let pad = irx.max(iry) + 2.0;
        let (x0, x1, y0, y1) = face_bounds(cx - pad, cx + pad, icy - pad, icy + pad);
        for y in y0..=y1 {
            for x in x0..=x1 {
                let (dx, dy) = ((x as f32 - cx) / irx, (y as f32 - icy) / iry);
                let d = (dx * dx + dy * dy).sqrt();
                let cov = ((1.08 - d) / 0.16).clamp(0.0, 1.0);
                if cov > 0.0 {
                    let vg = ((dy + 1.0) * 0.5).clamp(0.0, 1.0);
                    let shade = (0.54 + 0.66 * vg + 0.30 * vg * vg) * if d > 0.80 { 0.58 } else { 1.0 };
                    let c = scale_rgba(iris, shade);
                    blend_px(px, x, y, [c[0], c[1], c[2]], cov);
                }
            }
        }
        fill_aa_ellipse(px, cx, icy - 0.3 * sc, irx * 0.52, iry * 0.50, rot, dark, 0.98);

        if archetype == 3 {
            let lid_y = cy - ry * 0.18;
            let (lx0, lx1, ly0, ly1) = face_bounds(cx - rx - 2.0, cx + rx + 2.0, cy - ry - 2.0, lid_y + 1.5);
            for y in ly0..=ly1 {
                let cov = ((lid_y + 0.6 - y as f32) / 1.2).clamp(0.0, 1.0);
                for x in lx0..=lx1 {
                    blend_px(px, x, y, skin_rgb, cov);
                }
            }
            stroke_aa_quad(px, [cx - rx * 1.02, lid_y], [cx, lid_y - 1.2], [cx + rx * 1.02, lid_y], 1.8 * sc, 1.1 * sc, dark, 0.96);
        } else {
            let l_lift = if side < 0.0 { 1.4 * sc } else { 0.0 };
            let r_lift = if side > 0.0 { 1.4 * sc } else { 0.0 };
            stroke_aa_quad(px, [cx - rx * 1.02, cy - ry * 0.10 - l_lift], [cx, cy - ry * 1.24], [cx + rx * 1.02, cy - ry * 0.10 - r_lift], 2.2 * sc, 1.0 * sc, dark, 0.96);
        }

        stroke_aa_quad(px, [cx - rx * 0.68, cy + ry * 0.74], [cx, cy + ry * 1.02], [cx + rx * 0.68, cy + ry * 0.74], 0.75 * sc, 0.35 * sc, dark, 0.34);
        fill_aa_ellipse(px, cx - rx * 0.28, cy - ry * 0.30, 2.4 * sc, 2.6 * sc, 0.0, white, 0.98);
        fill_aa_ellipse(px, cx + rx * 0.26, cy + ry * 0.28, 1.2 * sc, 1.3 * sc, 0.0, white, 0.88);
        if archetype == 5 {
            stroke_aa_quad(px, [cx - 3.2 * sc, cy + 0.5], [cx, cy + 0.5], [cx + 3.2 * sc, cy + 0.5], 0.85 * sc, 0.35 * sc, white, 0.82);
            stroke_aa_quad(px, [cx, cy - 3.2 * sc], [cx, cy], [cx, cy + 3.2 * sc], 0.85 * sc, 0.35 * sc, white, 0.82);
        }
    }
}

fn paint_brows(px: &mut [u8], traits: &YuuTraits, rgb: [u8; 3]) {
    let style = (traits.brow_style.max(0) as usize) % 8;
    let spacing = 0.25 + traits.eye_spacing.clamp(0.0, 1.0) * 0.14;
    let brow_phi = 1.25 - (traits.brow_height.clamp(0.0, 1.0) - 0.5) * 0.20;
    let user_tilt = (traits.brow_rotation.clamp(0.0, 1.0) - 0.5) * 6.5;
    let (r_mid, r_end, arch, style_tilt): (f32, f32, f32, f32) = match style % 5 {
        1 => (3.5, 1.9, -2.6, 0.0),
        2 => (2.0, 0.9, -5.4, -1.8),
        3 => (2.2, 1.3, -1.0, 0.0),
        4 => (2.7, 1.4, -1.8, 3.8),
        _ => (2.5, 1.2, -3.6, 0.0),
    };
    for side in [-1.0f32, 1.0] {
        let (cx, cy) = (theta_to_px(side * spacing), phi_to_px(brow_phi));
        let tilt = style_tilt + user_tilt;
        stroke_aa_quad(
            px,
            [cx - side * 12.7, cy + tilt * 0.55],
            [cx + side * 1.2, cy + arch],
            [cx + side * 14.0, cy - tilt * 0.45 + 1.4],
            r_mid,
            r_end,
            rgb,
            0.94,
        );
    }
}

/// Subtle warm underside shading aligned directly with the 3D sculpted nose on the head mesh.
fn paint_nose_shading(px: &mut [u8], traits: &YuuTraits, skin: [u8; 4]) {
    let nose_phi = 1.80 - (traits.nose_height.clamp(0.0, 1.0) - 0.5) * 0.18;
    let (cx, cy) = (theta_to_px(0.0), phi_to_px(nose_phi));
    let shade = tint_rgba(skin, 0.84, 0.76, 0.74);
    let hi = tint_rgba(skin, 1.06, 1.04, 1.02);
    let w = match (traits.nose_style.max(0) as usize) % 5 {
        2 | 4 => 7.2,
        3 => 4.8,
        _ => 5.8,
    };
    fill_aa_ellipse(px, cx, cy + 4.4, w, 2.4, 0.0, [shade[0], shade[1], shade[2]], 0.42);
    fill_aa_ellipse(px, cx - 0.8, cy - 0.8, w * 0.55, 2.2, 0.0, [hi[0], hi[1], hi[2]], 0.30);
}

fn paint_mouth(
    px: &mut [u8],
    traits: &YuuTraits,
    mouth_tint: [u8; 4],
    white: [u8; 3],
    dark: [u8; 3],
) {
    let style = (traits.mouth_style.max(0) as usize) % 12;
    let mouth_phi = 2.12 - (traits.mouth_height.clamp(0.0, 1.0) - 0.5) * 0.18;
    let sc = 0.76 + traits.mouth_size.clamp(0.0, 1.0) * 0.48;
    let (cx, cy) = (theta_to_px(0.0), phi_to_px(mouth_phi));
    let lip = [mouth_tint[0], mouth_tint[1], mouth_tint[2]];
    let lip_dk = scale_rgba(mouth_tint, 0.72);
    let hw = 16.5 * sc;

    match style % 5 {
        0 => {
            stroke_aa_quad(px, [cx - hw, cy - 2.6 * sc], [cx, cy + 7.2 * sc], [cx + hw, cy - 2.6 * sc], 2.0 * sc, 0.85 * sc, lip, 0.96);
            fill_aa_ellipse(px, cx, cy + 5.2 * sc, hw * 0.36, 1.4 * sc, 0.0, lip, 0.24);
        }
        1 | 3 => {
            let is_laugh = style % 5 == 3;
            let open_h = if is_laugh { 12.0 * sc } else { 7.8 * sc };
            let mhw = hw * if is_laugh { 1.08 } else { 1.02 };
            let top_y = cy - 2.4 * sc;
            let cavity = if is_laugh { dark } else { [lip_dk[0], lip_dk[1], lip_dk[2]] };
            let (x0, x1, y0, y1) = face_bounds(cx - mhw - 3.0, cx + mhw + 3.0, top_y - 3.0, top_y + open_h + 4.0);
            for y in y0..=y1 {
                let fy = y as f32;
                for x in x0..=x1 {
                    let fx = x as f32;
                    let nx = (fx - cx) / mhw;
                    if nx.abs() > 1.12 {
                        continue;
                    }
                    let upper_y = top_y + 1.4 * sc * nx * nx;
                    let lower_y = top_y + open_h * (1.0 - nx * nx).max(0.0).sqrt();
                    let sd = (upper_y - fy).max(fy - lower_y).max((nx.abs() - 1.0) * mhw);
                    let border = 1.6 * sc;
                    if sd < border + 1.0 {
                        blend_px(px, x, y, lip, ((border + 0.7 - sd) / 1.4).clamp(0.0, 1.0) * 0.94);
                        let inner = ((0.6 - sd) / 1.2).clamp(0.0, 1.0);
                        if inner > 0.0 {
                            let teeth_bot = upper_y + if is_laugh { 4.2 * sc } else { 4.8 * sc };
                            let col = if fy < teeth_bot || !is_laugh {
                                white
                            } else {
                                let tdx = (fx - cx) / (mhw * 0.62);
                                let tdy = (fy - (top_y + open_h * 0.88)) / (open_h * 0.42);
                                if tdx * tdx + tdy * tdy < 1.0 { [0xEE, 0x6F, 0x76] } else { cavity }
                            };
                            blend_px(px, x, y, col, inner);
                        }
                    }
                }
            }
        }
        2 => stroke_aa_quad(px, [cx - hw * 0.88, cy - 0.6 * sc], [cx, cy + 2.2 * sc], [cx + hw * 0.88, cy - 0.6 * sc], 2.0 * sc, 1.0 * sc, lip, 0.92),
        _ => stroke_aa_quad(px, [cx - hw * 0.82, cy + 2.2 * sc], [cx + hw * 0.12, cy + 1.8 * sc], [cx + hw * 1.02, cy - 4.4 * sc], 2.0 * sc, 0.85 * sc, lip, 0.96),
    }
}

fn paint_blush_and_overlays(px: &mut [u8], traits: &YuuTraits, dark: [u8; 3]) {
    if traits.blush_style > 0 {
        let pink = if traits.blush_style % 3 == 2 { [0xF0, 0x7A, 0x82] } else { [0xF4, 0x86, 0x7C] };
        let strength = if traits.blush_style % 3 == 2 { 0.34 } else { 0.28 };
        for side in [-1.0f32, 1.0] {
            let (cx, cy, rx, ry) = (theta_to_px(side * 0.50), phi_to_px(1.70), 16.5f32, 11.0f32);
            let (x0, x1, y0, y1) = face_bounds(cx - rx - 1.0, cx + rx + 1.0, cy - ry - 1.0, cy + ry + 1.0);
            for y in y0..=y1 {
                for x in x0..=x1 {
                    let d2 = ((x as f32 - cx) / rx).powi(2) + ((y as f32 - cy) / ry).powi(2);
                    if d2 < 1.0 {
                        blend_px(px, x, y, pink, (1.0 - d2).powi(2) * strength);
                    }
                }
            }
        }
    }
    if traits.mole_style > 0 {
        let idx = traits.mole_style.max(0) as usize;
        let side = if idx % 2 == 0 { -1.0 } else { 1.0 };
        fill_aa_ellipse(px, theta_to_px(side * (0.36 + 0.06 * (idx % 3) as f32)), phi_to_px(1.86 + 0.05 * (idx % 3) as f32), 2.2, 2.2, 0.0, dark, 0.92);
    }
    if traits.wrinkle_style != 0 {
        for k in 0..2 {
            let fy = phi_to_px(0.96 + k as f32 * 0.06);
            stroke_aa_quad(px, [theta_to_px(-0.28), fy + 1.0], [theta_to_px(0.0), fy - 1.0], [theta_to_px(0.28), fy + 1.0], 0.9, 0.4, dark, 0.28);
        }
    }
}
