//! Procedural avatar texture atlas: tactile material swatches + expressive face features.
//!
//! Generates a 256×256 RGBA8 atlas at runtime from [`YuuTraits`] — no external
//! texture files needed.
//! Layout:
//! - `[0..64, 0..64]` (`u 0..0.25, v 0..0.25`): skin tone with soft natural
//!   gradient & subtle cheek warmth (`px[0..4]` = exact base skin).
//! - `[128..256, 0..128]` (`u 0.5..1.0, v 0..0.5`): shirt / outfit primary with
//!   subtle woven twill/knit fabric micro-grain.
//! - Spare top-half 32×32 tactile material swatches: combed-strand hair, bristle
//!   beard, glossy glasses frame/lens, knit/twill hat primary/accent, satin outfit
//!   accent, and warm shaded skin.
//! - Bottom half `[0..256, 128..256]` (`v 0.5..1.0`): 12×4 face feature grid
//!   (row 0 glossy eyes, row 1 brows + cols 8..11 overlays, row 2 nose, row 3 mouth).

use crate::traits::YuuTraits;

/// Atlas edge in pixels.
pub const ATLAS_SIZE: usize = 256;

/// Face block origin (bottom half of the atlas).
pub const FACE_X: usize = 0;
pub const FACE_Y: usize = 128;
pub const FACE_W: usize = 256;
pub const FACE_H: usize = 128;

/// Cell grid inside the face block: 12 columns × 4 rows.
pub const FACE_COLS: usize = 12;
pub const FACE_ROWS: usize = 4;

/// Named material regions packed into the top half of the 256×256 atlas.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MaterialSlot {
    /// Base skin tone `[0..64, 0..64]`.
    Skin,
    /// Warm shaded skin `[96..128, 64..96]` (ear interior, nose underside).
    SkinShade,
    /// Primary outfit / shirt `[128..256, 0..128]`.
    Shirt,
    /// Secondary outfit accent / collar / stripes `[64..96, 64..96]`.
    OutfitAccent,
    /// Hair color `[64..96, 0..32]`.
    Hair,
    /// Facial hair / brow tint `[96..128, 0..32]`.
    Beard,
    /// Glasses frame `[64..96, 32..64]`.
    GlassesFrame,
    /// Glasses lens `[96..128, 32..64]`.
    GlassesLens,
    /// Hat / headwear primary `[0..32, 64..96]`.
    Hat,
    /// Hat / headwear accent / gold `[32..64, 64..96]`.
    HatAccent,
}

/// UV rect `[u0, v0, u1, v1]` inset from a material swatch so bilinear sampling
/// never bleeds into neighbouring blocks.
pub fn material_uv_rect(slot: MaterialSlot) -> [f32; 4] {
    let s = ATLAS_SIZE as f32;
    let (x0, y0, x1, y1) = match slot {
        MaterialSlot::Skin => (2, 2, 62, 62),
        MaterialSlot::Shirt => (130, 2, 254, 126),
        MaterialSlot::Hair => (66, 2, 94, 30),
        MaterialSlot::Beard => (98, 2, 126, 30),
        MaterialSlot::GlassesFrame => (66, 34, 94, 62),
        MaterialSlot::GlassesLens => (98, 34, 126, 62),
        MaterialSlot::Hat => (2, 66, 30, 94),
        MaterialSlot::HatAccent => (34, 66, 62, 94),
        MaterialSlot::OutfitAccent => (66, 66, 94, 94),
        MaterialSlot::SkinShade => (98, 66, 126, 94),
    };
    [x0 as f32 / s, y0 as f32 / s, x1 as f32 / s, y1 as f32 / s]
}

/// Pixel width/height of one face cell.
pub fn face_cell() -> (usize, usize) {
    (FACE_W / FACE_COLS, FACE_H / FACE_ROWS)
}

/// UV rect `(u0, v0, u1, v1)` for a face cell (row 0 eyes, 1 brows, 2 nose, 3 mouth).
pub fn face_cell_uv(row: usize, style: i32) -> [f32; 4] {
    cell_uv_by_col(row.min(FACE_ROWS - 1), (style.max(0) as usize) % FACE_COLS)
}

/// UV rect for a mole/wrinkle/blush overlay cell (row 1, spare cols 8..11).
pub fn overlay_cell_uv(style: i32) -> [f32; 4] {
    cell_uv_by_col(1, 8 + (style.max(0) as usize % 4))
}

fn cell_uv_by_col(row: usize, col: usize) -> [f32; 4] {
    let (cw, ch) = face_cell();
    let x0 = FACE_X + col * cw;
    let y0 = FACE_Y + row * ch;
    let s = ATLAS_SIZE as f32;
    [x0 as f32 / s, y0 as f32 / s, (x0 + cw) as f32 / s, (y0 + ch) as f32 / s]
}

fn rgb_to_rgba(rgb: [f32; 3]) -> [u8; 4] {
    [
        (rgb[0].clamp(0.0, 1.0) * 255.0) as u8,
        (rgb[1].clamp(0.0, 1.0) * 255.0) as u8,
        (rgb[2].clamp(0.0, 1.0) * 255.0) as u8,
        0xFF,
    ]
}

fn scale_rgba(c: [u8; 4], factor: f32) -> [u8; 4] {
    [
        ((c[0] as f32 * factor).clamp(0.0, 255.0)) as u8,
        ((c[1] as f32 * factor).clamp(0.0, 255.0)) as u8,
        ((c[2] as f32 * factor).clamp(0.0, 255.0)) as u8,
        0xFF,
    ]
}

fn tint_rgba(c: [u8; 4], mr: f32, mg: f32, mb: f32) -> [u8; 4] {
    [
        ((c[0] as f32 * mr).clamp(0.0, 255.0)) as u8,
        ((c[1] as f32 * mg).clamp(0.0, 255.0)) as u8,
        ((c[2] as f32 * mb).clamp(0.0, 255.0)) as u8,
        0xFF,
    ]
}

fn set_px(px: &mut [u8], x: usize, y: usize, color: [u8; 4]) {
    if x < ATLAS_SIZE && y < ATLAS_SIZE {
        let o = (y * ATLAS_SIZE + x) * 4;
        px[o..o + 4].copy_from_slice(&color);
    }
}

/// Fill a clipped rectangle in the atlas buffer.
fn fill_rect(px: &mut [u8], x: usize, y: usize, w: usize, h: usize, color: [u8; 4]) {
    for j in y..(y + h).min(ATLAS_SIZE) {
        for i in x..(x + w).min(ATLAS_SIZE) {
            let o = (j * ATLAS_SIZE + i) * 4;
            px[o..o + 4].copy_from_slice(&color);
        }
    }
}

/// Blend a single pixel over the buffer with alpha `a` in 0..=1.
fn blend_px(px: &mut [u8], x: usize, y: usize, color: [u8; 3], a: f32) {
    if x >= ATLAS_SIZE || y >= ATLAS_SIZE {
        return;
    }
    let a = a.clamp(0.0, 1.0);
    let o = (y * ATLAS_SIZE + x) * 4;
    for k in 0..3 {
        let dst = px[o + k] as f32;
        px[o + k] = (dst * (1.0 - a) + color[k] as f32 * a).clamp(0.0, 255.0) as u8;
    }
    px[o + 3] = 0xFF;
}

/// Fill a clipped ellipse in the atlas buffer.
fn fill_ellipse(px: &mut [u8], cx: usize, cy: usize, rx: usize, ry: usize, color: [u8; 4]) {
    let rx = rx.max(1);
    let ry = ry.max(1);
    for j in cy.saturating_sub(ry)..(cy + ry).min(ATLAS_SIZE) {
        for i in cx.saturating_sub(rx)..(cx + rx).min(ATLAS_SIZE) {
            let dx = (i as f32 - cx as f32) / rx as f32;
            let dy = (j as f32 - cy as f32) / ry as f32;
            if dx * dx + dy * dy <= 1.0 {
                let o = (j * ATLAS_SIZE + i) * 4;
                px[o..o + 4].copy_from_slice(&color);
            }
        }
    }
}

/// Generate the 256×256 RGBA face & material atlas with open eyes.
pub fn generate_atlas(traits: &YuuTraits) -> Vec<u8> {
    generate_atlas_with_blink(traits, false)
}

/// Generate the 256×256 RGBA face & material atlas, optionally painting closed
/// eyelids for periodic blinking.
pub fn generate_atlas_with_blink(traits: &YuuTraits, blinking: bool) -> Vec<u8> {
    let skin = rgb_to_rgba(traits.skin_rgb());
    let mut px = vec![0u8; ATLAS_SIZE * ATLAS_SIZE * 4];
    for o in px.chunks_exact_mut(4) {
        o.copy_from_slice(&skin);
    }

    paint_material_swatches(&mut px, traits, skin);
    paint_face_features(&mut px, traits, skin, blinking);
    px
}

fn paint_material_swatches(px: &mut [u8], traits: &YuuTraits, skin: [u8; 4]) {
    let shirt = rgb_to_rgba(traits.shirt_rgb());
    let accent = rgb_to_rgba(traits.accent_rgb());
    let hair = rgb_to_rgba(traits.hair_rgb());
    let beard = scale_rgba(rgb_to_rgba(traits.brow_rgb()), 0.92);
    let frame = rgb_to_rgba(traits.glasses_rgb());
    let lens =
        if traits.glasses_style == 3 { [0x1C, 0x24, 0x32, 0xFF] } else { [0xCA, 0xE5, 0xF8, 0xFF] };
    let hat = rgb_to_rgba(traits.hat_rgb());
    let hat_accent = if traits.hat_style == 3 { [0xF8, 0xCA, 0x42, 0xFF] } else { accent };
    let skin_shade = tint_rgba(skin, 0.87, 0.78, 0.76);

    // 1. Skin swatch [0..64, 0..64]: keep (0, 0) exact base skin and keep the
    // front face-mask band (u near 0/1, v in 0.25..0.75) matched closely to base
    // skin so face decals blend invisibly, while adding gentle cheek warmth &
    // subtle crown-to-jaw tone modulation around the sides/cheeks/under-chin.
    for y in 0..64 {
        let v = y as f32 / 63.0; // 0 = crown, 1 = chin
        for x in 0..64 {
            if x == 0 && y == 0 {
                continue;
            }
            let u = x as f32 / 63.0;
            let th = u * std::f32::consts::TAU;
            // Keep the entire front face mask matched byte-for-byte to base skin so decals are seamless.
            let c_u = ((th.cos() - 0.35) / 0.40).clamp(0.0, 1.0);
            let c_v = (1.0 - ((v - 0.50).abs() / 0.40).clamp(0.0, 1.0)).powf(0.5);
            let side_mask = 1.0 - (c_u * c_v).clamp(0.0, 1.0);
            let vert = 1.0 + (0.025 - 0.055 * v) * side_mask;
            let cheek_u = th.sin().abs().powf(2.0) * th.cos().max(0.0);
            let cheek_v = (1.0 - ((v - 0.56) / 0.22).powi(2)).clamp(0.0, 1.0);
            let cheek = cheek_u * cheek_v * side_mask;
            let c =
                tint_rgba(skin, vert + cheek * 0.050, vert - cheek * 0.015, vert - cheek * 0.022);
            set_px(px, x, y, c);
        }
    }

    // 2. Shirt block [128..256, 0..128]: tactile woven fabric twill / knit micro-grain
    // + soft vertical chest-to-waist tonal gradient.
    let style = traits.outfit_style.rem_euclid(4);
    for row in 0..128 {
        let v = row as f32 / 127.0;
        let grad = 1.03 - 0.08 * v;
        for col in 0..128 {
            let weave = match style {
                1 => {
                    // Cozy French-terry fleece / rib knit micro-texture.
                    let rib = if col % 3 == 0 { 0.022 } else { -0.010 };
                    let knit = if (col + row * 2) % 4 == 0 { 0.014 } else { -0.008 };
                    rib + knit
                }
                2 => {
                    // Crisp diagonal jacket twill weave.
                    if (col + row) % 4 == 0 {
                        0.028
                    } else if (col + row) % 4 == 2 {
                        -0.018
                    } else {
                        0.0
                    }
                }
                3 => {
                    // Breathable athletic jersey mesh dot pattern.
                    if col % 3 == 0 && row % 3 == 0 {
                        -0.032
                    } else {
                        0.010
                    }
                }
                _ => {
                    // Fine combed cotton knit for Tee.
                    let cross = if (col % 2 == 0) ^ (row % 2 == 0) { 0.015 } else { -0.015 };
                    cross + if row % 4 == 0 { 0.008 } else { 0.0 }
                }
            };
            set_px(px, 128 + col, row, scale_rgba(shirt, grad + weave));
        }
    }

    // 3. Hair swatch [64..96, 0..32]: combed hair-strand grain lines + glossy sheen band
    // (exact `hair` preserved at local (16, 16) -> global (80, 16)).
    for ly in 0..32 {
        let v = ly as f32 / 31.0;
        let sheen = 0.09 * (-((v - 0.34) / 0.16).powi(2)).exp();
        let root_shade = -0.04 * (1.0 - v).powi(2);
        for lx in 0..32 {
            if lx == 16 && ly == 16 {
                set_px(px, 64 + lx, ly, hair);
                continue;
            }
            let strand = 0.048 * ((lx as f32 - 16.0) * 1.45).sin()
                + 0.024 * ((lx as f32 - 16.0) * 2.9 + ly as f32 * 0.12).cos();
            let k = 1.0 + strand + sheen + root_shade;
            set_px(px, 64 + lx, ly, scale_rgba(hair, k));
        }
    }

    // 4. Beard swatch [96..128, 0..32]: fine directional bristle grain.
    for ly in 0..32 {
        for lx in 0..32 {
            let bristle = 0.045 * ((lx as f32) * 1.85 + (ly as f32) * 0.25).sin();
            set_px(px, 96 + lx, ly, scale_rgba(beard, 1.0 + bristle));
        }
    }

    // 5. Glasses frame [64..96, 32..64]: sleek polished acetate sheen.
    for ly in 0..32 {
        let sheen = 1.0 + 0.12 * (-((ly as f32 / 31.0 - 0.28) / 0.18).powi(2)).exp();
        fill_rect(px, 64, 32 + ly, 32, 1, scale_rgba(frame, sheen));
    }

    // 6. Glasses lens [96..128, 32..64]: glossy glass diagonal reflection band.
    for ly in 0..32 {
        for lx in 0..32 {
            let diag = (lx as f32 + ly as f32) / 62.0;
            let glint = 0.24 * (-((diag - 0.36) / 0.09).powi(2)).exp()
                + 0.10 * (-((diag - 0.56) / 0.05).powi(2)).exp();
            set_px(px, 96 + lx, 32 + ly, scale_rgba(lens, 1.0 + glint));
        }
    }

    // 7. Hat swatch [0..32, 64..96]: tactile knit rib / cap twill weave
    // (exact `hat` preserved at local (16, 16) -> global (16, 80)).
    for ly in 0..32 {
        for lx in 0..32 {
            if lx == 16 && ly == 16 {
                set_px(px, lx, 64 + ly, hat);
                continue;
            }
            let grain = 0.032 * ((lx as f32 - 16.0) * 1.57).sin()
                + if (lx + ly) % 3 == 0 { 0.014 } else { -0.008 };
            set_px(px, lx, 64 + ly, scale_rgba(hat, 1.0 + grain));
        }
    }

    // 8. Hat accent [32..64, 64..96], outfit accent [64..96, 64..96], skin shade [96..128, 64..96].
    for ly in 0..32 {
        let satin = 1.03 - 0.06 * (ly as f32 / 31.0);
        for lx in 0..32 {
            let weave = if (lx + ly) % 2 == 0 { 0.012 } else { -0.012 };
            set_px(px, 32 + lx, 64 + ly, scale_rgba(hat_accent, satin + weave));
            set_px(px, 64 + lx, 64 + ly, scale_rgba(accent, satin + weave));
            set_px(px, 96 + lx, 64 + ly, scale_rgba(skin_shade, satin));
        }
    }
}

include!("atlas_features.rs");

#[cfg(test)]
mod tests {
    use super::*;
    use crate::traits::YuuTraits;

    #[test]
    fn atlas_size_and_skin_base() {
        let t = YuuTraits::default();
        let px = generate_atlas(&t);
        assert_eq!(px.len(), ATLAS_SIZE * ATLAS_SIZE * 4);
        assert_eq!(&px[0..4], &[232, 181, 137, 255]);
    }

    #[test]
    fn face_cell_uvs_in_face_block() {
        let uv = face_cell_uv(0, 3);
        assert!(uv[0] >= 0.0 && uv[2] <= 1.0);
        assert!(uv[1] >= 0.5 && uv[1] <= 0.625);
        assert!(uv[3] >= 0.5 && uv[3] <= 0.625);
        assert!(uv[2] > uv[0] && uv[3] > uv[1]);
    }

    #[test]
    fn styles_and_blink_change_pixels() {
        let a = generate_atlas(&YuuTraits::default());
        let varied = YuuTraits { eye_style: 5, mouth_style: 3, ..Default::default() };
        let b = generate_atlas(&varied);
        let blinked = generate_atlas_with_blink(&YuuTraits::default(), true);
        assert_ne!(a, b, "style indices must change atlas pixels");
        assert_ne!(a, blinked, "blinking must change eye cell pixels");
    }

    #[test]
    fn material_swatches_paint_distinct_regions() {
        let t = YuuTraits {
            shirt_color: 0xFF10_9030,
            hat_color: 0xFFE0_2020,
            hair_color: 0xFF40_2080,
            ..Default::default()
        };
        let px = generate_atlas(&t);
        let at = |x: usize, y: usize| -> [u8; 4] {
            let o = (y * ATLAS_SIZE + x) * 4;
            [px[o], px[o + 1], px[o + 2], px[o + 3]]
        };
        assert_eq!(at(80, 16), [0x40, 0x20, 0x80, 0xFF], "hair swatch");
        assert_eq!(at(16, 80), [0xE0, 0x20, 0x20, 0xFF], "hat swatch");
        assert_ne!(at(160, 40), at(8, 8), "shirt block differs from skin");
    }

    #[test]
    fn face_cell_geometry_and_overlay_cells_stay_valid() {
        assert_eq!(face_cell(), (21, 32));
        assert_eq!(face_cell_uv(0, 12), face_cell_uv(0, 0));
        assert_eq!(face_cell_uv(0, -5), face_cell_uv(0, 0));
        for style in 0..4 {
            assert_eq!(overlay_cell_uv(style), face_cell_uv(1, 8 + style));
        }
        let px = generate_atlas(&YuuTraits { mole_style: 2, ..Default::default() });
        let (cw, ch) = face_cell();
        let o = ((FACE_Y + ch + ch / 2) * ATLAS_SIZE + FACE_X + 10 * cw + cw / 2) * 4;
        assert_eq!(&px[o..o + 4], &[0x22, 0x1A, 0x14, 0xFF]);
    }
}
