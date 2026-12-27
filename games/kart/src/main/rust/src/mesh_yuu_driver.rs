//! Procedural 3D Yuu cockpit driver mesh builder for `kart_engine`.

use crate::mesh::{darken, quad, KartVertex};
pub use crate::yuu_traits::YuuDriverTraits;

fn ghost_tint(col: [f32; 3], is_ghost: bool) -> [f32; 3] {
    if !is_ghost {
        return col;
    }
    [col[0] * 0.35 + 0.48, col[1] * 0.35 + 0.62, col[2] * 0.35 + 0.65]
}

/// Build the sculpted 3D Yuu avatar seated inside the kart cockpit.
pub fn build_yuu_driver_mesh<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    traits: &YuuDriverTraits,
    is_ghost: bool,
    steer: f32,
) {
    let lean = steer.clamp(-1.0, 1.0) * 0.06;
    let skin = ghost_tint(traits.skin_rgb(), is_ghost);
    let hair = ghost_tint(traits.hair_rgb(), is_ghost);
    let shirt = ghost_tint(traits.shirt_rgb(), is_ghost);
    let accent = ghost_tint(traits.accent_rgb(), is_ghost);
    let width_scale = 0.88 + traits.body_weight.clamp(0.0, 1.0) * 0.24;
    let height_scale = 0.92 + traits.body_height.clamp(0.0, 1.0) * 0.16;

    // Torso + outfit detail + steering arms.
    let torso_w = 0.72 * width_scale;
    let torso_h = 0.50 * height_scale;
    emit_box(out, put, [lean * 0.5, 0.78, -0.16], [torso_w, torso_h, 0.56], shirt);
    emit_outfit_detail(out, put, traits.outfit_style, lean * 0.5, torso_w, torso_h, accent);
    // Left & right arms reaching forward to the steering wheel.
    let arm_x = torso_w * 0.5 + 0.10;
    emit_box(out, put, [-arm_x + lean * 0.4, 0.96, 0.16], [0.18, 0.16, 0.56], shirt);
    emit_box(out, put, [arm_x + lean * 0.4, 0.96, 0.16], [0.18, 0.16, 0.56], shirt);
    emit_box(out, put, [-0.24 + lean, 0.96, 0.44], [0.15, 0.14, 0.15], skin);
    emit_box(out, put, [0.24 + lean, 0.96, 0.44], [0.15, 0.14, 0.15], skin);

    // Neck + sculpted head.
    let neck_y = 0.78 + torso_h;
    emit_box(out, put, [lean, neck_y - 0.02, -0.12], [0.22, 0.14, 0.22], darken(skin, 0.92));
    let hs = traits.head_scale();
    let hw = 0.56 * hs[0];
    let hh = 0.54 * hs[1];
    let hd = 0.54 * hs[2];
    let head_y = neck_y + 0.08;
    let head_z = -0.10;
    emit_box(out, put, [lean, head_y, head_z], [hw, hh, hd], skin);

    // Sculpted 3D ears.
    let ear_s = 0.09 + traits.ear_size.clamp(0.0, 1.0) * 0.06;
    emit_box(
        out,
        put,
        [lean - hw * 0.5 - ear_s * 0.35, head_y + hh * 0.35, head_z],
        [ear_s, ear_s * 1.4, ear_s],
        darken(skin, 0.94),
    );
    emit_box(
        out,
        put,
        [lean + hw * 0.5 + ear_s * 0.35, head_y + hh * 0.35, head_z],
        [ear_s, ear_s * 1.4, ear_s],
        darken(skin, 0.94),
    );

    // Facial features (front face at +Z).
    let face_z = head_z + hd * 0.5 + 0.02;
    let eye_col = ghost_tint(traits.eye_rgb(), is_ghost);
    let brow_col = ghost_tint(traits.brow_rgb(), is_ghost);
    let mouth_col = ghost_tint(traits.mouth_rgb(), is_ghost);
    let eye_y = head_y + hh * 0.52;
    for side in [-1.0f32, 1.0] {
        let ex = lean + side * hw * 0.22;
        emit_box(out, put, [ex, eye_y, face_z], [0.11, 0.09, 0.04], [0.96, 0.96, 0.98]);
        emit_box(out, put, [ex, eye_y + 0.01, face_z + 0.015], [0.06, 0.07, 0.03], eye_col);
        emit_box(out, put, [ex, eye_y + 0.11, face_z], [0.12, 0.03, 0.03], brow_col);
    }
    emit_box(
        out,
        put,
        [lean, head_y + hh * 0.36, face_z + 0.02],
        [0.07, 0.08, 0.06],
        darken(skin, 0.90),
    );
    emit_box(out, put, [lean, head_y + hh * 0.18, face_z], [0.16, 0.04, 0.03], mouth_col);

    // Hair, facial hair, glasses, headwear.
    emit_hair(out, put, traits.hair_style, lean, head_y, head_z, hw, hh, hd, hair);
    if traits.beard_style > 0 {
        emit_beard(out, put, traits.beard_style, lean, head_y, face_z, hw, hh, hair);
    }
    if traits.glasses_style > 0 {
        let g_col = ghost_tint(traits.glasses_rgb(), is_ghost);
        emit_glasses(out, put, traits.glasses_style, lean, eye_y, face_z + 0.04, hw, g_col);
    }
    if traits.hat_style > 0 {
        let hat_col = ghost_tint(traits.hat_rgb(), is_ghost);
        emit_hat(out, put, traits.hat_style, lean, head_y + hh, head_z, hw, hd, hat_col, accent);
    }
}

fn emit_outfit_detail<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    style: i32,
    cx: f32,
    torso_w: f32,
    torso_h: f32,
    accent: [f32; 3],
) {
    match style.rem_euclid(4) {
        1 => {
            // Hoodie: collar hood behind neck.
            emit_box(
                out,
                put,
                [cx, 0.78 + torso_h - 0.06, -0.44],
                [torso_w * 0.72, 0.18, 0.20],
                accent,
            );
        }
        2 => {
            // Jacket: front center stripe & shoulder trim.
            emit_box(out, put, [cx, 0.78, 0.14], [0.14, torso_h, 0.06], accent);
            emit_box(
                out,
                put,
                [cx, 0.78 + torso_h - 0.08, -0.16],
                [torso_w + 0.06, 0.08, 0.58],
                accent,
            );
        }
        3 => {
            // Racing jersey: twin vertical stripes on back & front.
            emit_box(out, put, [cx - 0.14, 0.78, -0.46], [0.08, torso_h, 0.05], accent);
            emit_box(out, put, [cx + 0.14, 0.78, -0.46], [0.08, torso_h, 0.05], accent);
        }
        _ => {
            // Classic tee: collar ring.
            emit_box(out, put, [cx, 0.78 + torso_h - 0.04, -0.14], [0.34, 0.06, 0.34], accent);
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn emit_hair<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    style: i32,
    cx: f32,
    head_y: f32,
    head_z: f32,
    hw: f32,
    hh: f32,
    hd: f32,
    hair: [f32; 3],
) {
    let top_y = head_y + hh - 0.05;
    let back_z = head_z - hd * 0.5 - 0.04;
    match style.rem_euclid(12) {
        0 => {
            // Buzz cut: tight thin cap.
            emit_box(out, put, [cx, top_y, head_z - 0.02], [hw * 1.02, 0.10, hd * 1.02], hair);
        }
        2 => {
            // Spiky: crown cap + 3 vertical spikes.
            emit_box(out, put, [cx, top_y, head_z - 0.02], [hw * 1.08, 0.16, hd * 1.06], hair);
            for sx in [-0.18f32, 0.0, 0.18] {
                emit_box(
                    out,
                    put,
                    [cx + sx, top_y + 0.14, head_z + 0.02],
                    [0.12, 0.18, 0.16],
                    hair,
                );
            }
        }
        3 => {
            // Swept bangs: top + angled front fringe.
            emit_box(out, put, [cx, top_y, head_z - 0.02], [hw * 1.08, 0.18, hd * 1.08], hair);
            emit_box(
                out,
                put,
                [cx + 0.06, head_y + hh * 0.72, head_z + hd * 0.48],
                [hw * 0.86, 0.16, 0.12],
                hair,
            );
        }
        4 => {
            // Bob: thick dome + side framing cheeks.
            emit_box(out, put, [cx, top_y, head_z - 0.02], [hw * 1.14, 0.18, hd * 1.12], hair);
            emit_box(
                out,
                put,
                [cx - hw * 0.52, head_y + 0.06, head_z - 0.04],
                [0.12, hh * 0.90, hd * 0.88],
                hair,
            );
            emit_box(
                out,
                put,
                [cx + hw * 0.52, head_y + 0.06, head_z - 0.04],
                [0.12, hh * 0.90, hd * 0.88],
                hair,
            );
            emit_box(out, put, [cx, head_y + 0.06, back_z], [hw * 1.12, hh * 0.92, 0.14], hair);
        }
        5 => {
            // Long flowing: cap + flowing back curtain down to shoulders.
            emit_box(out, put, [cx, top_y, head_z - 0.02], [hw * 1.12, 0.18, hd * 1.10], hair);
            emit_box(
                out,
                put,
                [cx, head_y - 0.24, back_z - 0.04],
                [hw * 1.16, hh + 0.28, 0.18],
                hair,
            );
        }
        6 => {
            // Ponytail: cap + high tail projecting behind head (iconic from chase cam!).
            emit_box(out, put, [cx, top_y, head_z - 0.02], [hw * 1.08, 0.16, hd * 1.06], hair);
            emit_box(out, put, [cx, head_y + 0.08, back_z], [hw * 1.02, hh * 0.88, 0.10], hair);
            emit_box(out, put, [cx, head_y + 0.12, back_z - 0.18], [0.22, 0.34, 0.24], hair);
        }
        7 => {
            // Afro / puffy crown.
            emit_box(
                out,
                put,
                [cx, head_y + hh * 0.72, head_z - 0.04],
                [hw * 1.38, 0.38, hd * 1.32],
                hair,
            );
        }
        8 => {
            // Side part: asymmetric crest + neat back.
            emit_box(out, put, [cx - 0.04, top_y, head_z], [hw * 1.10, 0.18, hd * 1.08], hair);
            emit_box(out, put, [cx, head_y + 0.10, back_z], [hw * 1.04, hh * 0.82, 0.10], hair);
        }
        9 => {
            // Mohawk ridge down center.
            emit_box(out, put, [cx, top_y + 0.02, head_z - 0.02], [0.16, 0.28, hd * 1.18], hair);
        }
        10 => {
            // Twin buns on top left & right!
            emit_box(out, put, [cx, top_y, head_z - 0.02], [hw * 1.06, 0.15, hd * 1.06], hair);
            emit_box(
                out,
                put,
                [cx - hw * 0.48, top_y + 0.10, head_z - 0.04],
                [0.22, 0.22, 0.22],
                hair,
            );
            emit_box(
                out,
                put,
                [cx + hw * 0.48, top_y + 0.10, head_z - 0.04],
                [0.22, 0.22, 0.22],
                hair,
            );
        }
        11 => {
            // Wavy curls: layered volume around back & sides.
            emit_box(out, put, [cx, top_y, head_z - 0.02], [hw * 1.20, 0.22, hd * 1.16], hair);
            emit_box(
                out,
                put,
                [cx, head_y - 0.08, back_z - 0.02],
                [hw * 1.22, hh * 1.05, 0.18],
                hair,
            );
        }
        _ => {
            // Style 1 (default): clean short crop + back trim.
            emit_box(out, put, [cx, top_y, head_z - 0.02], [hw * 1.08, 0.16, hd * 1.08], hair);
            emit_box(out, put, [cx, head_y + 0.14, back_z], [hw * 1.04, hh * 0.78, 0.10], hair);
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn emit_beard<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    style: i32,
    cx: f32,
    head_y: f32,
    face_z: f32,
    hw: f32,
    hh: f32,
    hair: [f32; 3],
) {
    match style {
        1 | 5 => {
            // Mustache / handlebar.
            let w = if style == 5 { hw * 0.72 } else { hw * 0.48 };
            emit_box(out, put, [cx, head_y + hh * 0.24, face_z + 0.01], [w, 0.06, 0.05], hair);
        }
        2 => {
            // Goatee.
            emit_box(out, put, [cx, head_y + 0.02, face_z + 0.01], [hw * 0.34, 0.14, 0.06], hair);
        }
        3 => {
            // Stubble jaw wrap.
            emit_box(
                out,
                put,
                [cx, head_y, face_z - 0.04],
                [hw * 0.96, 0.14, 0.14],
                darken(hair, 0.85),
            );
        }
        _ => {
            // Full beard.
            emit_box(out, put, [cx, head_y - 0.04, face_z - 0.02], [hw * 0.98, 0.22, 0.16], hair);
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn emit_glasses<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    style: i32,
    cx: f32,
    eye_y: f32,
    z: f32,
    hw: f32,
    frame: [f32; 3],
) {
    if style == 5 {
        // Racing shades / visor bar.
        emit_box(out, put, [cx, eye_y - 0.01, z], [hw * 0.96, 0.13, 0.06], frame);
        return;
    }
    let lens_h = if style == 1 || style == 3 { 0.13 } else { 0.10 };
    emit_box(out, put, [cx - hw * 0.24, eye_y - 0.01, z], [0.18, lens_h, 0.05], frame);
    emit_box(out, put, [cx + hw * 0.24, eye_y - 0.01, z], [0.18, lens_h, 0.05], frame);
    emit_box(out, put, [cx, eye_y + 0.03, z], [0.12, 0.03, 0.04], frame);
}

#[allow(clippy::too_many_arguments)]
fn emit_hat<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    style: i32,
    cx: f32,
    crown_y: f32,
    head_z: f32,
    hw: f32,
    hd: f32,
    hat_col: [f32; 3],
    accent: [f32; 3],
) {
    match style {
        1 => {
            // Racing cap with forward brim.
            emit_box(out, put, [cx, crown_y - 0.04, head_z], [hw * 1.12, 0.20, hd * 1.10], hat_col);
            emit_box(
                out,
                put,
                [cx, crown_y - 0.02, head_z + hd * 0.66],
                [hw * 0.96, 0.06, 0.28],
                accent,
            );
        }
        2 => {
            // Knit beanie with folded cuff & pom-pom.
            emit_box(out, put, [cx, crown_y - 0.04, head_z], [hw * 1.14, 0.10, hd * 1.14], accent);
            emit_box(out, put, [cx, crown_y + 0.04, head_z], [hw * 1.04, 0.20, hd * 1.02], hat_col);
            emit_box(out, put, [cx, crown_y + 0.24, head_z], [0.14, 0.14, 0.14], accent);
        }
        3 => {
            // Crown with 3 points.
            emit_box(out, put, [cx, crown_y, head_z], [hw * 0.96, 0.12, hd * 0.96], hat_col);
            for sx in [-0.18f32, 0.0, 0.18] {
                emit_box(out, put, [cx + sx, crown_y + 0.12, head_z], [0.10, 0.14, 0.10], accent);
            }
        }
        4 => {
            // Over-ear headphones band + ear cups.
            emit_box(out, put, [cx, crown_y + 0.04, head_z], [hw * 1.24, 0.08, 0.12], hat_col);
            emit_box(
                out,
                put,
                [cx - hw * 0.60, crown_y - 0.26, head_z],
                [0.14, 0.22, 0.20],
                accent,
            );
            emit_box(
                out,
                put,
                [cx + hw * 0.60, crown_y - 0.26, head_z],
                [0.14, 0.22, 0.20],
                accent,
            );
        }
        _ => {
            // Sport headband.
            emit_box(out, put, [cx, crown_y - 0.08, head_z], [hw * 1.14, 0.09, hd * 1.14], hat_col);
        }
    }
}

fn emit_box<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    center: [f32; 3],
    size: [f32; 3],
    color: [f32; 3],
) {
    let (cx, cy, cz) = (center[0], center[1], center[2]);
    let (hx, sy, hz) = (size[0] * 0.5, size[1], size[2] * 0.5);
    let b0 = put(cx - hx, cy, cz - hz);
    let b1 = put(cx + hx, cy, cz - hz);
    let b2 = put(cx - hx, cy, cz + hz);
    let b3 = put(cx + hx, cy, cz + hz);
    let t0 = put(cx - hx, cy + sy, cz - hz);
    let t1 = put(cx + hx, cy + sy, cz - hz);
    let t2 = put(cx - hx, cy + sy, cz + hz);
    let t3 = put(cx + hx, cy + sy, cz + hz);
    quad(out, t0, t1, t2, t3, color);
    quad(out, b2, b3, t2, t3, darken(color, 0.90));
    quad(out, b1, b0, t1, t0, darken(color, 0.85));
    quad(out, b0, b2, t0, t2, darken(color, 0.76));
    quad(out, b3, b1, t3, t1, darken(color, 0.76));
}

#[cfg(test)]
mod tests {
    use super::*;

    fn identity_put(lx: f32, ly: f32, lz: f32) -> [f32; 3] {
        [lx, ly, lz]
    }

    #[test]
    fn parses_camel_case_yuu_face_config_json() {
        let json = r#"{"faceShape":4,"skinTone":4294959059,"hairStyle":6,"hairColor":4292453441,"glassesStyle":5,"glassesColor":4281545523,"beardStyle":2,"hatStyle":1,"hatColor":4292428862,"outfitStyle":3,"shirtColor":4281891542,"accentColor":4294296637}"#;
        let t = YuuDriverTraits::from_config_json(json).expect("valid yuu json");
        assert_eq!(t.face_shape, 4);
        assert_eq!(t.hair_style, 6);
        assert_eq!(t.glasses_style, 5);
        assert_eq!(t.beard_style, 2);
        assert_eq!(t.hat_style, 1);
        assert_eq!(t.outfit_style, 3);
        assert!(YuuDriverTraits::from_config_json("").is_none());
        assert!(YuuDriverTraits::from_config_json("not json").is_none());
    }

    #[test]
    fn generates_distinct_meshes_across_hair_hats_glasses_and_beards() {
        let mut base = Vec::new();
        build_yuu_driver_mesh(&mut base, &identity_put, &YuuDriverTraits::default(), false, 0.0);
        assert!(!base.is_empty());
        assert!(
            base.len() < 1500,
            "cockpit yuu stays well inside dynamic vertex budget: {}",
            base.len()
        );

        let accessorized = YuuDriverTraits {
            hair_style: 10,
            glasses_style: 2,
            beard_style: 4,
            hat_style: 3,
            outfit_style: 3,
            ..Default::default()
        };
        let mut full = Vec::new();
        build_yuu_driver_mesh(&mut full, &identity_put, &accessorized, false, 0.5);
        assert!(full.len() > base.len(), "accessories must emit extra geometry");
        assert!(full.len() < 2000, "fully accessorized yuu fits budget: {}", full.len());

        // Exercise every hairstyle, beard, glasses, hat, and outfit variant cleanly.
        for style in 0..12 {
            let mut v = Vec::new();
            let t = YuuDriverTraits {
                face_shape: style % 8,
                hair_style: style,
                glasses_style: style % 7,
                beard_style: style % 6,
                hat_style: style % 6,
                outfit_style: style % 4,
                ..Default::default()
            };
            build_yuu_driver_mesh(&mut v, &identity_put, &t, style % 2 == 0, -0.3);
            assert!(!v.is_empty());
            assert!(v.iter().all(|vx| vx.pos.iter().all(|p| p.is_finite())));
        }
    }
}
