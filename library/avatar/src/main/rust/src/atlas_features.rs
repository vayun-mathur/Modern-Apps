// Detailed face feature painting for the 256×256 procedural atlas.
//
// Included by `atlas.rs` (same module scope) to keep each Rust file well under
// the 500-line `rustFileLength` limit.

fn paint_face_features(px: &mut [u8], traits: &YuuTraits, skin: [u8; 4], blinking: bool) {
    let (cw, ch) = face_cell();
    let dark = [0x22, 0x1A, 0x14, 0xFF];
    let white = [0xFF, 0xFF, 0xFF, 0xFF];
    let eye_tint = rgb_to_rgba(traits.eye_rgb());
    let brow_tint = rgb_to_rgba(traits.brow_rgb());
    let mouth_tint = rgb_to_rgba(traits.mouth_rgb());

    paint_eyes(px, traits.eye_style, cw, ch, eye_tint, dark, white, skin, blinking);
    paint_brows(px, traits.brow_style, traits.brow_rotation, cw, ch, brow_tint);
    paint_nose(px, traits.nose_style, cw, ch, skin, dark);
    paint_mouth(px, traits.mouth_style, cw, ch, mouth_tint, white, dark, skin);
    paint_overlays(px, traits, cw, ch, dark);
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
    let cy = y0 + ch / 2;
    let centers = [x0 + cw / 4 + 1, x0 + (3 * cw) / 4 - 1];

    if blinking {
        for cx in centers {
            for dx in -3i32..=3 {
                let curve = if dx.abs() >= 2 { 1 } else { 0 };
                let x = (cx as i32 + dx).max(x0 as i32) as usize;
                fill_rect(px, x, cy + curve as usize, 1, 2, dark);
            }
        }
        return;
    }

    let archetype = col % 6;
    for (idx, cx) in centers.into_iter().enumerate() {
        let is_wink = col == 8 && idx == 1;
        if archetype == 2 || is_wink {
            // Happy smiling arc (`^ ^`).
            for dx in -3i32..=3 {
                let dy = (dx.abs() * dx.abs()) / 3;
                let x = (cx as i32 + dx).max(x0 as i32) as usize;
                let y = (cy as i32 - 2 + dy).max(y0 as i32) as usize;
                fill_rect(px, x, y, 1, 2, dark);
            }
            continue;
        }
        let (rx, ry) = match archetype {
            0 => (4, 5), // Round
            1 => (4, 4), // Oval
            3 => (4, 3), // Cool half-lidded
            4 => (4, 6), // Wide expressive
            5 => (4, 5), // Starry
            _ => (4, 4),
        };
        fill_ellipse(px, cx, cy, rx, ry, white);
        // Sculpted upper lash line.
        fill_rect(px, cx.saturating_sub(rx), cy.saturating_sub(ry), rx * 2 + 1, 2, dark);
        // Colored iris + dark pupil.
        let irx = (rx - 1).max(2);
        let iry = (ry - 1).max(2);
        fill_ellipse(px, cx, cy + 1, irx, iry, iris);
        fill_ellipse(px, cx, cy + 1, (irx / 2).max(1), (iry / 2).max(1), dark);
        // Crisp specular catchlight.
        fill_rect(px, cx.saturating_sub(1), cy.saturating_sub(1), 2, 2, white);
        if archetype == 4 || archetype == 5 {
            // Extra sparkle highlight for Wide & Starry eyes.
            fill_rect(px, cx + 1, cy + 2, 1, 1, white);
        }
        if archetype == 5 {
            // Starry cross gleam.
            fill_rect(px, cx.saturating_sub(2), cy, 5, 1, white);
            fill_rect(px, cx, cy.saturating_sub(2), 1, 5, white);
        }
        if archetype == 3 {
            // Cool relaxed upper eyelid cover.
            fill_rect(px, cx.saturating_sub(rx), cy.saturating_sub(ry), rx * 2 + 1, 3, skin);
            fill_rect(px, cx.saturating_sub(rx), cy.saturating_sub(ry) + 2, rx * 2 + 1, 2, dark);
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
        1 => 4, // Thick
        2 => 2, // Arched
        3 => 2, // Flat
        4 => 3, // Angled
        _ => 3, // Natural
    };
    let user_tilt = ((brow_rotation.clamp(0.0, 1.0) - 0.5) * 4.0).round() as i32;
    let style_tilt = match col % 5 {
        2 => -1,
        4 => 2,
        _ => 0,
    };
    let half_w = ((cw - 4) / 2).max(4);
    for side in 0..2 {
        let bx = x0 + 2 + side * half_w;
        for step in 0..half_w {
            let norm = step as f32 / (half_w.saturating_sub(1).max(1)) as f32;
            let arch = if col % 5 == 2 || col % 5 == 0 {
                -(((norm - 0.5) * 2.0).powi(2) * -2.0 + 2.0).round() as i32
            } else {
                0
            };
            let dir = if side == 0 { 1.0 - norm } else { norm };
            let slope = ((style_tilt + user_tilt) as f32 * (dir - 0.5)).round() as i32;
            let yy = (y0 + ch / 2) as i32 + arch + slope;
            if yy >= FACE_Y as i32 && (yy as usize + thick) < FACE_Y + FACE_H {
                fill_rect(px, bx + step, yy as usize, 1, thick, brow_tint);
            }
        }
    }
}

fn paint_nose(px: &mut [u8], nose_style: i32, cw: usize, ch: usize, skin: [u8; 4], dark: [u8; 4]) {
    let col = (nose_style.max(0) as usize) % FACE_COLS;
    let x0 = FACE_X + col * cw;
    let y0 = FACE_Y + 2 * ch;
    let shade = scale_rgba(skin, 0.82);
    let highlight = scale_rgba(skin, 1.08);
    let cx = x0 + cw / 2;
    match col % 5 {
        0 => {
            // Cute button nose.
            fill_ellipse(px, cx, y0 + ch / 2 + 2, 3, 2, shade);
            fill_rect(px, cx.saturating_sub(1), y0 + ch / 2, 2, 1, highlight);
        }
        1 => {
            // Classic slender nose bridge.
            fill_rect(px, cx.saturating_sub(1), y0 + 5, 3, ch - 12, shade);
            fill_rect(px, cx, y0 + 6, 1, ch - 14, highlight);
            fill_rect(px, cx.saturating_sub(3), y0 + ch - 7, 7, 2, dark);
        }
        2 => {
            // Warm rounded nose.
            fill_ellipse(px, cx, y0 + ch / 2 + 2, 4, 3, shade);
            fill_ellipse(px, cx, y0 + ch / 2 + 1, 2, 1, highlight);
        }
        3 => {
            // Pointed nose.
            fill_rect(px, cx.saturating_sub(1), y0 + 6, 2, ch - 13, shade);
            fill_rect(px, cx.saturating_sub(2), y0 + ch - 8, 5, 2, shade);
            fill_rect(px, cx.saturating_sub(1), y0 + ch - 6, 3, 2, dark);
        }
        _ => {
            // Wide friendly nose.
            fill_rect(px, cx.saturating_sub(2), y0 + 7, 5, ch - 14, shade);
            fill_rect(px, cx.saturating_sub(4), y0 + ch - 7, 9, 2, dark);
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
    let cx = x0 + cw / 2;
    let cy = y0 + ch / 2;
    let mw = (cw - 6).max(8);
    let left = cx.saturating_sub(mw / 2);

    match col % 5 {
        0 => {
            // Smile: warm upward curved smile.
            for step in 0..mw {
                let norm = (step as f32 / (mw - 1) as f32) * 2.0 - 1.0;
                let curve = ((1.0 - norm * norm) * 3.0).round() as usize;
                fill_rect(px, left + step, cy.saturating_sub(1) + curve, 1, 3, mouth_tint);
            }
        }
        1 => {
            // Grin: wide smile with bright white teeth band.
            fill_ellipse(px, cx, cy + 1, mw / 2, 5, mouth_tint);
            fill_rect(px, left + 2, cy.saturating_sub(2), mw - 4, 3, white);
            fill_rect(px, left + 1, cy.saturating_sub(3), mw - 2, 1, dark);
        }
        2 => {
            // Neutral: calm straight mouth.
            fill_rect(px, left + 2, cy, mw - 4, 3, mouth_tint);
        }
        3 => {
            // Open Laugh: big joyful D-shaped laugh with teeth + warm tongue.
            let tongue = [0xE6, 0x6B, 0x6B, 0xFF];
            fill_ellipse(px, cx, cy + 2, mw / 2, 7, dark);
            fill_rect(px, left, cy.saturating_sub(6), mw, 5, skin);
            fill_rect(px, left + 1, cy.saturating_sub(1), mw - 2, 3, white);
            fill_ellipse(px, cx, cy + 5, (mw / 3).max(2), 3, tongue);
            fill_rect(px, left, cy.saturating_sub(2), mw, 1, mouth_tint);
        }
        _ => {
            // Smirk: confident asymmetric side grin.
            for step in 0..mw {
                let norm = step as f32 / (mw - 1) as f32;
                let lift = (norm * norm * 4.0).round() as usize;
                fill_rect(px, left + step, (cy + 2).saturating_sub(lift), 1, 3, mouth_tint);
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
        let pink = [0xF0, 0x80, 0x78];
        let cx_l = FACE_X + col * cw + 5;
        let cx_r = FACE_X + col * cw + cw - 5;
        let cy = FACE_Y + ch + ch / 2;
        for cx in [cx_l, cx_r] {
            for dy in -3i32..=3 {
                for dx in -4i32..=4 {
                    let dist = ((dx as f32 / 4.0).powi(2) + (dy as f32 / 3.0).powi(2)).sqrt();
                    if dist < 1.0 {
                        blend_px(
                            px,
                            (cx as i32 + dx).max(0) as usize,
                            (cy as i32 + dy).max(0) as usize,
                            pink,
                            (1.0 - dist) * 0.65,
                        );
                    }
                }
            }
        }
    }
}
