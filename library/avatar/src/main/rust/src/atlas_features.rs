// Crisp anti-aliased glossy Nintendo-style expressive face feature painting
// for the 256×256 procedural atlas (aspect-compensated for 21×32 cells mapped
// onto wide horizontal face decal bands so eyes & smiles render crisp and round).
//
// Included by `atlas.rs` (same module scope) to keep each Rust file well under
// the 500-line `rustFileLength` limit.

fn paint_face_features(px: &mut [u8], traits: &YuuTraits, skin: [u8; 4], blinking: bool) {
    let (cw, ch) = face_cell();
    let dark = [0x1C, 0x16, 0x12, 0xFF];
    let white = [0xFF, 0xFF, 0xFF, 0xFF];
    let eye_tint = rgb_to_rgba(traits.eye_rgb());
    let brow_tint = rgb_to_rgba(traits.brow_rgb());
    let mouth_tint = rgb_to_rgba(traits.mouth_rgb());

    paint_eyes(px, traits.eye_style, cw, ch, eye_tint, dark, white, skin, blinking);
    paint_brows(px, traits.brow_style, traits.brow_rotation, cw, ch, brow_tint);
    paint_nose(px, traits.nose_style, cw, ch, skin, dark);
    paint_mouth(px, traits.mouth_style, cw, ch, mouth_tint, white, dark, skin);
    paint_overlays(px, traits, cw, ch, [0x22, 0x1A, 0x14, 0xFF]);
}

/// Anti-aliased filled ellipse with soft edge feathering.
fn fill_aa_ellipse(px: &mut [u8], cx: f32, cy: f32, rx: f32, ry: f32, color: [u8; 3]) {
    let x0 = (cx - rx - 1.5).floor().max(0.0) as usize;
    let x1 = (cx + rx + 1.5).ceil().min((ATLAS_SIZE - 1) as f32) as usize;
    let y0 = (cy - ry - 1.5).floor().max(0.0) as usize;
    let y1 = (cy + ry + 1.5).ceil().min((ATLAS_SIZE - 1) as f32) as usize;
    for y in y0..=y1 {
        for x in x0..=x1 {
            let dx = (x as f32 - cx) / rx.max(0.5);
            let dy = (y as f32 - cy) / ry.max(0.5);
            let d = (dx * dx + dy * dy).sqrt();
            let a = (1.16 - d) / 0.34;
            if a > 0.0 {
                blend_px(px, x, y, color, a.clamp(0.0, 1.0));
            }
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn paint_eyes(
    px: &mut [u8],
    eye_style: i32,
    cw: usize,
    ch: usize,
    iris: [u8; 4],
    dark: [u8; 4],
    white: [u8; 4],
    skin: [u8; 4],
    blinking: bool,
) {
    let col = (eye_style.max(0) as usize) % FACE_COLS;
    let x0 = FACE_X + col * cw;
    let y0 = FACE_Y;
    let cy = y0 as f32 + ch as f32 * 0.52;
    let centers = [x0 as f32 + cw as f32 * 0.27, x0 as f32 + cw as f32 * 0.73];
    let dark_rgb = [dark[0], dark[1], dark[2]];

    if blinking {
        for cx in centers {
            for dx in -3i32..=3 {
                let u = dx as f32 / 3.0;
                let y = cy + u * u * 3.5;
                let x = (cx + dx as f32).round().max(x0 as f32) as usize;
                for dy in 0..3 {
                    blend_px(px, x, y.floor() as usize + dy, dark_rgb, 0.92);
                }
            }
        }
        return;
    }

    // Note: 21×32 cell maps onto ~2.6:1 wide eye quad, so ry ≈ 3.4 * rx produces
    // crisp, charming round/oval Nintendo-style expressive eyes on screen!
    let archetype = col % 6;
    for (idx, cx) in centers.into_iter().enumerate() {
        let is_wink = col == 8 && idx == 1;
        if archetype == 2 || is_wink {
            for dx in -3i32..=3 {
                let u = dx as f32 / 3.0;
                let y = cy - 4.5 + u * u * 7.5;
                let x = (cx + dx as f32).round().max(x0 as f32) as usize;
                for dy in 0..3 {
                    blend_px(px, x, y.round() as usize + dy, dark_rgb, 0.95);
                }
            }
            continue;
        }
        let (rx, ry): (f32, f32) = match archetype {
            0 => (3.0, 9.6),  // Expressive round
            1 => (3.1, 8.2),  // Sleek oval
            3 => (3.2, 6.8),  // Cool half-lidded
            4 => (3.2, 11.2), // Wide bright
            5 => (3.1, 10.4), // Starry bright
            _ => (3.0, 9.2),
        };
        // Smooth white sclera.
        fill_aa_ellipse(px, cx, cy, rx, ry, [0xFD, 0xFD, 0xFF]);

        let y_top = (cy - ry - 1.0).floor().max(y0 as f32) as usize;
        let y_bot = (cy + ry + 1.0).ceil().min((y0 + ch - 1) as f32) as usize;
        let x_l = (cx - rx - 1.0).floor().max(x0 as f32) as usize;
        let x_r = (cx + rx + 1.0).ceil().min((x0 + cw - 1) as f32) as usize;

        // Glossy vertical iris gradient: deep dark top shadow -> saturated iris -> luminous lower crescent!
        let irx = (rx * 0.72).max(1.8);
        let iry = (ry * 0.78).max(5.0);
        let icy = cy + 0.6;
        for y in y_top..=y_bot {
            for x in x_l..=x_r {
                let dx = (x as f32 - cx) / irx;
                let dy = (y as f32 - icy) / iry;
                let d = (dx * dx + dy * dy).sqrt();
                if d < 1.15 {
                    let cov = ((1.15 - d) / 0.30).clamp(0.0, 1.0);
                    let v_grad = ((dy + 1.0) * 0.5).clamp(0.0, 1.0);
                    let shade = 0.56 + 0.62 * v_grad + 0.32 * v_grad * v_grad;
                    let limbal = if d > 0.78 { 0.62 } else { 1.0 };
                    let c = scale_rgba(iris, shade * limbal);
                    blend_px(px, x, y, [c[0], c[1], c[2]], cov);
                }
            }
        }
        // Crisp dark pupil.
        fill_aa_ellipse(px, cx, icy - 0.3, (irx * 0.52).max(1.1), (iry * 0.48).max(2.6), dark_rgb);

        // Bold sculpted upper lash line arching smoothly over the eye.
        for dx in -3i32..=3 {
            let u = dx as f32 / (rx + 0.4);
            if u.abs() <= 1.05 {
                let arch = (1.0 - (u * 0.90).powi(2)).max(0.0).sqrt();
                let ly = cy - ry * arch;
                let lx = (cx + dx as f32).round().max(x0 as f32) as usize;
                for dy in 0..3 {
                    let yy = (ly.floor() as usize + dy).min(y0 + ch - 1);
                    blend_px(px, lx, yy, dark_rgb, if dy < 2 { 0.96 } else { 0.65 });
                }
            }
        }

        if archetype == 3 {
            let lid_y = (cy - ry * 0.25).round() as usize;
            let lid_top = (cy - ry - 1.5).max(y0 as f32) as usize;
            fill_rect(px, x_l, lid_top, (x_r - x_l + 1).max(1), lid_y.saturating_sub(lid_top), skin);
            fill_rect(px, x_l, lid_y, (x_r - x_l + 1).max(1), 3, dark);
        }

        // Crisp glossy Nintendo-style dual specular catchlights (tall-proportioned for aspect).
        let hx = (cx - 0.8).round().max(x0 as f32) as usize;
        let hy = (cy - ry * 0.42).round().max(y0 as f32) as usize;
        fill_rect(px, hx, hy, 2, 4, white);
        let sx = (cx + 1.1).round().min((x0 + cw - 1) as f32) as usize;
        let sy = (cy + ry * 0.30).round().min((y0 + ch - 2) as f32) as usize;
        fill_rect(px, sx, sy, 1, 2, white);

        if archetype == 5 {
            let cxi = cx.round() as usize;
            let cyi = cy.round() as usize;
            fill_rect(px, cxi.saturating_sub(1), cyi, 3, 2, white);
            fill_rect(px, cxi, cyi.saturating_sub(3), 1, 7, white);
        }
    }
}

fn paint_brows(
    px: &mut [u8],
    brow_style: i32,
    brow_rotation: f32,
    cw: usize,
    ch: usize,
    brow_tint: [u8; 4],
) {
    let col = (brow_style.max(0) as usize) % FACE_COLS;
    let x0 = FACE_X + col * cw;
    let y0 = FACE_Y + ch;
    let thick = match col % 5 {
        1 => 7.0f32, // Bold thick
        2 => 4.2,    // Arched slender
        3 => 4.5,    // Calm flat
        4 => 5.5,    // Angled determined
        _ => 5.2,    // Natural sculpted
    };
    let user_tilt = (brow_rotation.clamp(0.0, 1.0) - 0.5) * 6.0;
    let style_tilt = match col % 5 {
        2 => -2.5,
        4 => 4.0,
        _ => 0.0,
    };
    let half_w = ((cw - 4) / 2).max(4);
    let rgb = [brow_tint[0], brow_tint[1], brow_tint[2]];
    for side in 0..2 {
        let bx = x0 + 2 + side * half_w;
        for step in 0..half_w {
            let norm = step as f32 / (half_w.saturating_sub(1).max(1)) as f32;
            let taper = 0.65 + 0.35 * (norm * std::f32::consts::PI).sin();
            let arch = if col % 5 == 2 || col % 5 == 0 {
                -5.0 * (1.0 - ((norm - 0.5) * 2.0).powi(2))
            } else {
                0.0
            };
            let dir = if side == 0 { 1.0 - norm } else { norm };
            let slope = (style_tilt + user_tilt) * (dir - 0.5);
            let yc = (y0 + ch / 2 + 2) as f32 + arch + slope;
            let h = thick * taper;
            let iy0 = (yc - h * 0.6).floor().max(FACE_Y as f32) as usize;
            let iy1 = (yc + h * 0.6).ceil().min((FACE_Y + FACE_H - 1) as f32) as usize;
            for yy in iy0..=iy1 {
                let d = (yy as f32 - yc).abs() / (h * 0.55).max(0.5);
                let a = ((1.2 - d) / 0.45).clamp(0.0, 1.0);
                if a > 0.0 {
                    blend_px(px, bx + step, yy, rgb, a);
                }
            }
        }
    }
}

fn paint_nose(px: &mut [u8], nose_style: i32, cw: usize, ch: usize, skin: [u8; 4], dark: [u8; 4]) {
    let col = (nose_style.max(0) as usize) % FACE_COLS;
    let x0 = FACE_X + col * cw;
    let y0 = FACE_Y + 2 * ch;
    let shade = tint_rgba(skin, 0.78, 0.72, 0.70);
    let hi = tint_rgba(skin, 1.10, 1.08, 1.06);
    let cx = x0 as f32 + cw as f32 * 0.5;
    let cy = y0 as f32 + ch as f32 * 0.54;
    let sh = [shade[0], shade[1], shade[2]];
    let hi_rgb = [hi[0], hi[1], hi[2]];

    match col % 5 {
        0 => {
            fill_aa_ellipse(px, cx, cy + 3.0, 3.4, 3.2, sh);
            fill_aa_ellipse(px, cx - 0.5, cy - 0.5, 2.2, 2.0, hi_rgb);
        }
        1 => {
            for yy in (y0 + 5)..(y0 + ch - 7) {
                blend_px(px, cx.round() as usize, yy, hi_rgb, 0.65);
                blend_px(px, cx.round() as usize + 1, yy, sh, 0.65);
            }
            fill_aa_ellipse(px, cx, (y0 + ch - 7) as f32, 3.8, 2.4, sh);
        }
        2 => {
            fill_aa_ellipse(px, cx, cy + 2.5, 4.4, 4.2, sh);
            fill_aa_ellipse(px, cx - 0.4, cy, 2.5, 2.2, hi_rgb);
        }
        3 => {
            for yy in (y0 + 6)..(y0 + ch - 8) {
                blend_px(px, cx.round() as usize, yy, sh, 0.72);
            }
            fill_aa_ellipse(px, cx, (y0 + ch - 7) as f32, 3.0, 2.4, sh);
            blend_px(px, cx.round() as usize, y0 + ch - 6, [dark[0], dark[1], dark[2]], 0.35);
        }
        _ => {
            fill_aa_ellipse(px, cx, cy + 3.0, 4.8, 3.6, sh);
            fill_aa_ellipse(px, cx, cy, 2.8, 2.2, hi_rgb);
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn paint_mouth(
    px: &mut [u8],
    mouth_style: i32,
    cw: usize,
    ch: usize,
    mouth_tint: [u8; 4],
    white: [u8; 4],
    dark: [u8; 4],
    skin: [u8; 4],
) {
    let col = (mouth_style.max(0) as usize) % FACE_COLS;
    let x0 = FACE_X + col * cw;
    let y0 = FACE_Y + 3 * ch;
    let cx = x0 as f32 + cw as f32 * 0.5;
    let cy = y0 as f32 + ch as f32 * 0.50;
    let mw = (cw - 6).max(8);
    let left = (cx - mw as f32 * 0.5).round().max(x0 as f32) as usize;
    let lip = [mouth_tint[0], mouth_tint[1], mouth_tint[2]];
    let lip_hi = scale_rgba(mouth_tint, 1.18);

    match col % 5 {
        0 => {
            // Warm cheerful upward curved smile (deep curve for 21×32 cell aspect).
            for step in 0..mw {
                let norm = (step as f32 / (mw - 1) as f32) * 2.0 - 1.0;
                let yc = cy - 3.5 + (1.0 - norm * norm) * 8.5;
                let thick = 2.6 - 0.8 * norm * norm;
                let iy0 = (yc - thick).floor().max(y0 as f32) as usize;
                let iy1 = (yc + thick).ceil().min((y0 + ch - 1) as f32) as usize;
                for yy in iy0..=iy1 {
                    let a = ((thick + 0.5 - (yy as f32 - yc).abs()) / 1.0).clamp(0.0, 1.0);
                    blend_px(px, left + step, yy, lip, a);
                }
            }
        }
        1 => {
            // Big bright grin with crisp white teeth & happy curved lower lip!
            fill_aa_ellipse(px, cx, cy + 1.0, mw as f32 * 0.46, 9.2, lip);
            fill_rect(px, left + 1, (cy - 9.0).max(y0 as f32) as usize, mw - 2, 7, skin);
            fill_rect(px, left + 2, (cy - 2.0) as usize, mw - 4, 5, white);
            fill_rect(px, left + 1, (cy - 3.0) as usize, mw - 2, 2, dark);
            blend_px(px, cx.round() as usize, (cy + 7.0) as usize, [lip_hi[0], lip_hi[1], lip_hi[2]], 0.7);
        }
        2 => {
            // Calm friendly neutral mouth.
            for step in 2..(mw - 2) {
                for dy in 0..4 {
                    let c = if dy < 2 { lip } else { [lip_hi[0], lip_hi[1], lip_hi[2]] };
                    blend_px(px, left + step, cy.round() as usize + dy, c, 0.88);
                }
            }
        }
        3 => {
            // Open Laugh: big joyful D-shaped laugh with teeth + warm tongue!
            let tongue = [0xEE, 0x6E, 0x72];
            fill_aa_ellipse(px, cx, cy + 1.5, mw as f32 * 0.47, 11.2, [dark[0], dark[1], dark[2]]);
            fill_rect(px, left, (cy - 11.0).max(y0 as f32) as usize, mw, 9, skin);
            fill_rect(px, left + 1, (cy - 2.0) as usize, mw - 2, 5, white);
            fill_aa_ellipse(px, cx, cy + 7.5, (mw as f32 * 0.34).max(2.0), 4.5, tongue);
            fill_rect(px, left, (cy - 3.0) as usize, mw, 2, mouth_tint);
        }
        _ => {
            // Confident curved asymmetric smirk.
            for step in 0..mw {
                let norm = step as f32 / (mw - 1) as f32;
                let yc = cy + 4.0 - norm * norm * 9.5;
                let iy0 = (yc - 2.4).floor().max(y0 as f32) as usize;
                let iy1 = (yc + 2.4).ceil().min((y0 + ch - 1) as f32) as usize;
                for yy in iy0..=iy1 {
                    let a = ((2.6 - (yy as f32 - yc).abs()) / 1.0).clamp(0.0, 1.0);
                    blend_px(px, left + step, yy, lip, a);
                }
            }
        }
    }
}

fn paint_overlays(px: &mut [u8], traits: &YuuTraits, cw: usize, ch: usize, dark: [u8; 4]) {
    if traits.mole_style > 0 {
        let col = 8 + (traits.mole_style.max(0) as usize % 4);
        fill_ellipse(px, FACE_X + col * cw + cw / 2, FACE_Y + ch + ch / 2, 2, 2, dark);
    }
    if traits.wrinkle_style != 0 {
        let col = 8 + (traits.wrinkle_style.max(0) as usize % 4);
        for k in 0..3 {
            fill_rect(px, FACE_X + col * cw + 3, FACE_Y + ch + 4 + k * 4, cw - 6, 1, dark);
        }
    }
    if traits.blush_style > 0 {
        let col = 8 + (traits.blush_style.max(0) as usize % 4);
        let pink = [0xF2, 0x7A, 0x78];
        let cx = FACE_X + col * cw + cw / 2;
        let cy = FACE_Y + ch + ch / 2;
        for dy in -8i32..=8 {
            for dx in -6i32..=6 {
                let dist = ((dx as f32 / 6.0).powi(2) + (dy as f32 / 8.0).powi(2)).sqrt();
                if dist < 1.0 {
                    blend_px(
                        px,
                        (cx as i32 + dx).max(0) as usize,
                        (cy as i32 + dy).max(0) as usize,
                        pink,
                        (1.0 - dist).powi(2) * 0.42,
                    );
                }
            }
        }
    }
}
