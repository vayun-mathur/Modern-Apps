//! Procedural avatar texture atlas: tactile material swatches + seamless baked head/face map.
//!
//! Generates a 512×512 RGBA8 atlas at runtime from [`YuuTraits`] — no external
//! texture files needed.
//! Layout:
//! - `[0..128, 0..128]` (`u 0..0.25, v 0..0.25`): base skin tone (`px[0..4]` = exact base skin)
//!   used by ears, neck, hands, and exposed forearms — matched identically to the head map.
//! - `[256..512, 0..256]` (`u 0.5..1.0, v 0..0.5`): shirt / outfit primary with
//!   subtle woven twill/knit fabric micro-grain.
//! - Spare top-half 64×64 tactile material swatches: combed-strand hair, bristle
//!   beard, glossy glasses frame/lens, knit/twill hat primary/accent, satin outfit
//!   accent, and warm shaded skin.
//! - Bottom half `[0..512, 256..512]` (`v 0.5..1.0`): continuous spherical `(theta, phi)`
//!   head & face skin texture (`u = 0.5` = front center `theta = 0`, `v` = crown→chin)
//!   with eyes, eyebrows, blush, mouth, and overlays painted directly onto the head skin.

use crate::traits::YuuTraits;

/// Atlas edge in pixels.
pub const ATLAS_SIZE: usize = 512;

/// Continuous head/face block origin (bottom half of the atlas).
pub const FACE_X: usize = 0;
pub const FACE_Y: usize = 256;
pub const FACE_W: usize = 512;
pub const FACE_H: usize = 256;

/// Vertical guard-band inset (in pixels) inside the head/face block so bilinear
/// filtering at the crown and chin poles never bleeds into the top half.
const FACE_INSET_Y: f32 = 2.0;

/// Named material regions packed into the 512×512 atlas.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MaterialSlot {
    /// Base skin tone `[0..128, 0..128]` (neck, ears, hands, forearms).
    Skin,
    /// Continuous seamless spherical head + baked face features `[0..512, 256..512]`.
    HeadFace,
    /// Warm shaded skin `[192..256, 128..192]` (ear interior).
    SkinShade,
    /// Primary outfit / shirt `[256..512, 0..256]`.
    Shirt,
    /// Secondary outfit accent / collar / stripes `[128..192, 128..192]`.
    OutfitAccent,
    /// Hair color `[128..192, 0..64]`.
    Hair,
    /// Facial hair / brow tint `[192..256, 0..64]`.
    Beard,
    /// Glasses frame `[128..192, 64..128]`.
    GlassesFrame,
    /// Glasses lens `[192..256, 64..128]`.
    GlassesLens,
    /// Hat / headwear primary `[0..64, 128..192]`.
    Hat,
    /// Hat / headwear accent / gold `[64..128, 128..192]`.
    HatAccent,
}

/// UV rect `[u0, v0, u1, v1]` inset from a material swatch so bilinear sampling
/// never bleeds into neighbouring blocks.
pub fn material_uv_rect(slot: MaterialSlot) -> [f32; 4] {
    let s = ATLAS_SIZE as f32;
    let (x0, y0, x1, y1): (f32, f32, f32, f32) = match slot {
        MaterialSlot::Skin => (4.0, 4.0, 124.0, 124.0),
        MaterialSlot::HeadFace => (
            0.0,
            FACE_Y as f32 + FACE_INSET_Y,
            ATLAS_SIZE as f32,
            (FACE_Y + FACE_H) as f32 - FACE_INSET_Y,
        ),
        MaterialSlot::Shirt => (260.0, 4.0, 508.0, 252.0),
        MaterialSlot::Hair => (132.0, 4.0, 188.0, 60.0),
        MaterialSlot::Beard => (196.0, 4.0, 252.0, 60.0),
        MaterialSlot::GlassesFrame => (132.0, 68.0, 188.0, 124.0),
        MaterialSlot::GlassesLens => (196.0, 68.0, 252.0, 124.0),
        MaterialSlot::Hat => (4.0, 132.0, 60.0, 188.0),
        MaterialSlot::HatAccent => (68.0, 132.0, 124.0, 188.0),
        MaterialSlot::OutfitAccent => (132.0, 132.0, 188.0, 188.0),
        MaterialSlot::SkinShade => (196.0, 132.0, 252.0, 188.0),
    };
    [x0 / s, y0 / s, x1 / s, y1 / s]
}

/// Convert spherical head angle `theta` (`-PI..+PI`, `0` = front center `+Z`)
/// to atlas pixel X coordinate inside the continuous `HeadFace` block.
pub(crate) fn theta_to_px(theta: f32) -> f32 {
    (0.5 + theta / std::f32::consts::TAU) * FACE_W as f32 - 0.5
}

/// Convert spherical head polar angle `phi` (`0` = crown, `PI` = chin)
/// to atlas pixel Y coordinate inside the continuous `HeadFace` block.
pub(crate) fn phi_to_px(phi: f32) -> f32 {
    let span = FACE_H as f32 - 2.0 * FACE_INSET_Y;
    FACE_Y as f32 + FACE_INSET_Y + (phi / std::f32::consts::PI) * span - 0.5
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
    if a <= 0.0 {
        return;
    }
    let o = (y * ATLAS_SIZE + x) * 4;
    for k in 0..3 {
        let dst = px[o + k] as f32;
        px[o + k] = (dst * (1.0 - a) + color[k] as f32 * a).clamp(0.0, 255.0) as u8;
    }
    px[o + 3] = 0xFF;
}

/// Generate the 512×512 RGBA face & material atlas with open eyes.
pub fn generate_atlas(traits: &YuuTraits) -> Vec<u8> {
    generate_atlas_with_blink(traits, false)
}

/// Generate the 512×512 RGBA face & material atlas, optionally painting closed
/// eyelids for periodic blinking.
pub fn generate_atlas_with_blink(traits: &YuuTraits, blinking: bool) -> Vec<u8> {
    let skin = rgb_to_rgba(traits.skin_rgb());
    let mut px = vec![0u8; ATLAS_SIZE * ATLAS_SIZE * 4];
    for o in px.chunks_exact_mut(4) {
        o.copy_from_slice(&skin);
    }

    paint_material_swatches(&mut px, traits, skin);
    paint_head_skin_base(&mut px, skin);
    paint_face_features(&mut px, traits, skin, blinking);
    px
}

/// Paint continuous, seamless skin across the entire `HeadFace` block `[0..512, 256..512]`
/// starting from the exact same `skin` color used by `MaterialSlot::Skin` (ears/neck/hands)
/// with only an ultra-gentle, smooth natural cheek warmth and soft under-chin softness —
/// zero rectangular regions or boundary edges anywhere.
fn paint_head_skin_base(px: &mut [u8], skin: [u8; 4]) {
    let tau = std::f32::consts::TAU;
    for ly in 0..FACE_H {
        let v = ((ly as f32 + 0.5 - FACE_INSET_Y) / (FACE_H as f32 - 2.0 * FACE_INSET_Y))
            .clamp(0.0, 1.0);
        let phi = v * std::f32::consts::PI;
        let chin_soft = ((phi - 2.35) / 0.78).clamp(0.0, 1.0);
        let chin_shade = 1.0 - 0.035 * chin_soft * chin_soft;
        let cheek_v = (-((phi - 1.74) / 0.24).powi(2)).exp();
        for lx in 0..FACE_W {
            let u = (lx as f32 + 0.5) / FACE_W as f32;
            let theta = (u - 0.5) * tau;
            let cheek_l = (-((theta + 0.46) / 0.26).powi(2)).exp();
            let cheek_r = (-((theta - 0.46) / 0.26).powi(2)).exp();
            let cheek = (cheek_l + cheek_r) * cheek_v * 0.055;
            let c = tint_rgba(
                skin,
                chin_shade + cheek * 1.1,
                chin_shade - cheek * 0.35,
                chin_shade - cheek * 0.45,
            );
            set_px(px, FACE_X + lx, FACE_Y + ly, c);
        }
    }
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
    let skin_shade = tint_rgba(skin, 0.88, 0.80, 0.78);

    // 1. Skin swatch [0..128, 0..128] is already exact `skin` from buffer init,
    // guaranteeing 100% seamless match across head, ears, neck, forearms, and hands.

    // 2. Shirt block [256..512, 0..256]: tactile woven fabric twill / knit micro-grain
    // + soft vertical chest-to-waist tonal gradient.
    let style = traits.outfit_style.rem_euclid(4);
    for row in 0..256 {
        let v = row as f32 / 255.0;
        let grad = 1.03 - 0.08 * v;
        for col in 0..256 {
            let weave = match style {
                1 => {
                    let rib = if (col / 2) % 3 == 0 { 0.020 } else { -0.010 };
                    let knit = if (col + row * 2) % 6 == 0 { 0.014 } else { -0.006 };
                    rib + knit
                }
                2 => match (col / 2 + row / 2) % 4 {
                    0 => 0.026,
                    2 => -0.016,
                    _ => 0.0,
                },
                3 => {
                    if col % 4 == 0 && row % 4 == 0 {
                        -0.030
                    } else {
                        0.008
                    }
                }
                _ => {
                    let cross =
                        if ((col / 2) % 2 == 0) ^ ((row / 2) % 2 == 0) { 0.014 } else { -0.014 };
                    cross + if row % 6 == 0 { 0.007 } else { 0.0 }
                }
            };
            set_px(px, 256 + col, row, scale_rgba(shirt, grad + weave));
        }
    }

    // 3. Hair swatch [128..192, 0..64]: lustrous combed hair-strand grain lines + soft sheen band
    // (exact `hair` preserved at local (32, 32) -> global (160, 32)).
    for ly in 0..64 {
        let v = ly as f32 / 63.0;
        let sheen = 0.11 * (-((v - 0.34) / 0.14).powi(2)).exp();
        let root_shade = -0.05 * (1.0 - v).powi(2);
        for lx in 0..64 {
            if lx == 32 && ly == 32 {
                set_px(px, 128 + lx, ly, hair);
                continue;
            }
            let x = lx as f32 - 32.0;
            let strand = 0.065 * (x * 0.95).sin()
                + 0.034 * (x * 1.9 + ly as f32 * 0.08).cos()
                + 0.018 * (x * 3.4 - ly as f32 * 0.05).sin();
            set_px(px, 128 + lx, ly, scale_rgba(hair, 1.0 + strand + sheen + root_shade));
        }
    }

    // 4. Beard swatch [192..256, 0..64]: fine directional bristle grain.
    for ly in 0..64 {
        for lx in 0..64 {
            let bristle = 0.050 * (lx as f32 * 1.15 + ly as f32 * 0.18).sin();
            set_px(px, 192 + lx, ly, scale_rgba(beard, 1.0 + bristle));
        }
    }

    // 5. Glasses frame [128..192, 64..128]: sleek polished acetate sheen.
    for ly in 0..64 {
        let sheen = 1.0 + 0.12 * (-((ly as f32 / 63.0 - 0.28) / 0.18).powi(2)).exp();
        fill_rect(px, 128, 64 + ly, 64, 1, scale_rgba(frame, sheen));
    }

    // 6. Glasses lens [192..256, 64..128]: glossy glass diagonal reflection band.
    for ly in 0..64 {
        for lx in 0..64 {
            let diag = (lx as f32 + ly as f32) / 126.0;
            let glint = 0.24 * (-((diag - 0.36) / 0.09).powi(2)).exp()
                + 0.10 * (-((diag - 0.56) / 0.05).powi(2)).exp();
            set_px(px, 192 + lx, 64 + ly, scale_rgba(lens, 1.0 + glint));
        }
    }

    // 7. Hat swatch [0..64, 128..192]: tactile knit rib / cap twill weave
    // (exact `hat` preserved at local (32, 32) -> global (32, 160)).
    for ly in 0..64 {
        for lx in 0..64 {
            if lx == 32 && ly == 32 {
                set_px(px, lx, 128 + ly, hat);
                continue;
            }
            let grain = 0.032 * ((lx as f32 - 32.0) * 0.80).sin()
                + if ((lx / 2) + (ly / 2)) % 3 == 0 { 0.014 } else { -0.008 };
            set_px(px, lx, 128 + ly, scale_rgba(hat, 1.0 + grain));
        }
    }

    // 8. Hat accent [64..128, 128..192], outfit accent [128..192, 128..192], skin shade [192..256, 128..192].
    for ly in 0..64 {
        let satin = 1.03 - 0.06 * (ly as f32 / 63.0);
        for lx in 0..64 {
            let weave = if ((lx / 2) + (ly / 2)) % 2 == 0 { 0.012 } else { -0.012 };
            set_px(px, 64 + lx, 128 + ly, scale_rgba(hat_accent, satin + weave));
            set_px(px, 128 + lx, 128 + ly, scale_rgba(accent, satin + weave));
            set_px(px, 192 + lx, 128 + ly, scale_rgba(skin_shade, satin));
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
    fn head_face_uv_rect_lives_in_bottom_half_with_guard_band() {
        let uv = material_uv_rect(MaterialSlot::HeadFace);
        assert_eq!(uv[0], 0.0);
        assert_eq!(uv[2], 1.0);
        assert!(uv[1] > 0.5 && uv[1] < 0.51);
        assert!(uv[3] < 1.0 && uv[3] > 0.99);
    }

    #[test]
    fn styles_sliders_overlays_and_blink_change_head_face_pixels() {
        let base = generate_atlas(&YuuTraits::default());
        let varied =
            generate_atlas(&YuuTraits { eye_style: 5, mouth_style: 3, ..Default::default() });
        let blinked = generate_atlas_with_blink(&YuuTraits::default(), true);
        let moved = generate_atlas(&YuuTraits {
            eye_height: 0.9,
            eye_size: 0.9,
            mouth_size: 0.9,
            ..Default::default()
        });
        let overlays = generate_atlas(&YuuTraits {
            mole_style: 2,
            wrinkle_style: 1,
            blush_style: 2,
            ..Default::default()
        });
        assert_ne!(base, varied, "style indices must change baked face pixels");
        assert_ne!(base, blinked, "blinking must change baked eye pixels");
        assert_ne!(base, moved, "face sliders must shift baked face pixels");
        assert_ne!(base, overlays, "mole/wrinkle/blush must paint onto baked head skin");
    }

    #[test]
    fn forehead_and_back_skin_match_base_skin_seamlessly() {
        let t = YuuTraits::default();
        let px = generate_atlas(&t);
        let at = |x: usize, y: usize| -> [u8; 4] {
            let o = (y * ATLAS_SIZE + x) * 4;
            [px[o], px[o + 1], px[o + 2], px[o + 3]]
        };
        let base_skin = at(0, 0);
        // Upper forehead center (theta = 0, phi = 0.80) and back of head (theta = PI, phi = 1.4).
        let fh = at(theta_to_px(0.0).round() as usize, phi_to_px(0.80).round() as usize);
        let bk = at(1, phi_to_px(1.40).round() as usize);
        for k in 0..3 {
            assert!(
                (fh[k] as i32 - base_skin[k] as i32).abs() <= 2,
                "forehead channel {k}: {fh:?} vs {base_skin:?}"
            );
            assert!(
                (bk[k] as i32 - base_skin[k] as i32).abs() <= 2,
                "back-head channel {k}: {bk:?} vs {base_skin:?}"
            );
        }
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
        assert_eq!(at(160, 32), [0x40, 0x20, 0x80, 0xFF], "hair swatch");
        assert_eq!(at(32, 160), [0xE0, 0x20, 0x20, 0xFF], "hat swatch");
        assert_ne!(at(320, 80), at(16, 16), "shirt block differs from skin");
    }
}
