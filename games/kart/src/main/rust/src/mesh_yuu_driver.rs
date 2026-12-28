//! Parametric 3D Yuu cockpit driver mesh builder for `kart_engine`.
//!
//! Matches `:library:avatar`'s continuous `(theta, phi)` organic head, sculpted
//! ears, smooth lofted torso/collar/arms/hands, and curved hairstyles/glasses/
//! headwear/facial hair — zero cuboid/box primitives.

use crate::mesh::{darken, KartVertex};
use crate::mesh_driver_prims::ghost_tint;
use crate::mesh_yuu_accessories::{emit_yuu_beard, emit_yuu_glasses, emit_yuu_hat};
use crate::mesh_yuu_param::{
    emit_yuu_ellipsoid, emit_yuu_grid, emit_yuu_loft, emit_yuu_tube, yuu_head_point, MAT_FABRIC,
    MAT_GLOSS, MAT_SKIN,
};
use crate::mesh_yuu_styles::emit_yuu_hair;
pub use crate::yuu_traits::YuuDriverTraits;
use glam::Vec3;

/// Build the continuous parametric 3D Yuu avatar seated inside the kart cockpit.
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
    let w_sc = 0.88 + traits.body_weight.clamp(0.0, 1.0) * 0.24;
    let h_sc = 0.92 + traits.body_height.clamp(0.0, 1.0) * 0.16;

    // 1. Continuous lofted torso → sloped shoulders + smooth outfit details.
    let torso_rx = 0.34 * w_sc;
    let torso_rz = 0.24 * w_sc;
    let torso_h = 0.50 * h_sc;
    let tx = lean * 0.5;
    let torso_rings = [
        (Vec3::new(tx * 0.4, 0.78, -0.17), torso_rx * 0.86, torso_rz * 0.90),
        (Vec3::new(tx * 0.7, 0.78 + torso_h * 0.38, -0.16), torso_rx * 1.02, torso_rz * 1.04),
        (Vec3::new(tx * 0.9, 0.78 + torso_h * 0.76, -0.15), torso_rx * 0.98, torso_rz * 0.94),
        (Vec3::new(tx, 0.78 + torso_h * 0.94, -0.14), torso_rx * 0.62, torso_rz * 0.66),
        (Vec3::new(tx, 0.78 + torso_h, -0.13), 0.13, 0.12),
    ];
    emit_yuu_loft(out, put, &torso_rings, 10, true, false, shirt, MAT_FABRIC);
    emit_outfit_detail(
        out,
        put,
        traits.outfit_style,
        tx,
        torso_rx,
        torso_rz,
        torso_h,
        shirt,
        accent,
    );

    // 2. Smooth lofted steering arms reaching from shoulders → elbows → rounded hands on wheel.
    for side in [-1.0f32, 1.0] {
        let arm_spine = [
            Vec3::new(tx + side * (torso_rx * 0.94), 0.78 + torso_h * 0.76, -0.13),
            Vec3::new(tx + side * (torso_rx + 0.08), 0.98, 0.06),
            Vec3::new(lean * 0.8 + side * 0.31, 0.96, 0.28),
            Vec3::new(lean + side * 0.24, 0.96, 0.43),
        ];
        emit_yuu_tube(out, put, &arm_spine, 0.078, 0.078, 6, false, shirt, MAT_FABRIC);
        emit_yuu_ellipsoid(
            out,
            put,
            Vec3::new(lean + side * 0.24, 0.96, 0.45),
            Vec3::new(0.075, 0.072, 0.078),
            6,
            4,
            skin,
            MAT_SKIN,
        );
    }

    // 3. Smooth lofted neck rising seamlessly into skull base.
    let neck_y = 0.78 + torso_h;
    let neck_rings = [
        (Vec3::new(lean * 0.85, neck_y - 0.03, -0.13), 0.115, 0.110),
        (Vec3::new(lean * 0.95, neck_y + 0.05, -0.12), 0.098, 0.096),
        (Vec3::new(lean, neck_y + 0.13, -0.11), 0.106, 0.106),
    ];
    emit_yuu_loft(out, put, &neck_rings, 8, false, false, darken(skin, 0.94), MAT_SKIN);

    // 4. Continuous parametric `(theta, phi)` organic sculpted head!
    let hs = traits.head_scale();
    let head_r = Vec3::new(0.285 * hs[0], 0.295 * hs[1], 0.275 * hs[2]);
    let head_c = Vec3::new(lean, neck_y + 0.07 + head_r.y, -0.10);
    let tau = std::f32::consts::TAU;
    let (nu, nv) = (12usize, 8usize);
    let mut head_grid = Vec::with_capacity(nv + 1);
    for iv in 0..=nv {
        let phi = std::f32::consts::PI * (1.0 - iv as f32 / nv as f32);
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let th = (iu as f32 / nu as f32) * tau;
            row.push(yuu_head_point(th, phi, traits.face_shape, head_c, head_r, 0.0));
        }
        head_grid.push(row);
    }
    emit_yuu_grid(out, put, &head_grid, skin, MAT_SKIN, true, true, true);

    // 5. Smooth sculpted organic ears scaled by `ear_size`.
    let ear_s = 0.72 + traits.ear_size.clamp(0.0, 1.0) * 0.56;
    for side in [-1.0f32, 1.0] {
        let anchor = yuu_head_point(
            side * std::f32::consts::FRAC_PI_2,
            1.66,
            traits.face_shape,
            head_c,
            head_r,
            -0.01,
        );
        emit_yuu_ellipsoid(
            out,
            put,
            anchor + Vec3::new(side * 0.018 * ear_s, 0.0, -0.012),
            Vec3::new(0.038 * ear_s, 0.072 * ear_s, 0.048 * ear_s),
            6,
            4,
            darken(skin, 0.94),
            MAT_SKIN,
        );
    }

    // 6. Sculpted expressive glossy eyes, curved brows, smooth nose & curved smile.
    emit_yuu_face_features(out, put, traits, is_ghost, head_c, head_r, skin);

    // 7. Parametric hair, facial hair, glasses, headwear.
    emit_yuu_hair(
        out,
        put,
        traits.hair_style,
        traits.hat_style,
        traits.face_shape,
        head_c,
        head_r,
        hair,
        accent,
    );
    if traits.beard_style > 0 {
        emit_yuu_beard(out, put, traits.beard_style, traits.face_shape, head_c, head_r, hair);
    }
    if traits.glasses_style > 0 {
        let g_col = ghost_tint(traits.glasses_rgb(), is_ghost);
        emit_yuu_glasses(out, put, traits.glasses_style, head_c, head_r, g_col);
    }
    if traits.hat_style > 0 {
        let hat_col = ghost_tint(traits.hat_rgb(), is_ghost);
        emit_yuu_hat(
            out,
            put,
            traits.hat_style,
            traits.face_shape,
            head_c,
            head_r,
            hat_col,
            accent,
        );
    }
}

#[allow(clippy::too_many_arguments)]
fn emit_yuu_face_features<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    traits: &YuuDriverTraits,
    is_ghost: bool,
    head_c: Vec3,
    head_r: Vec3,
    skin: [f32; 3],
) {
    let eye_col = ghost_tint(traits.eye_rgb(), is_ghost);
    let brow_col = ghost_tint(traits.brow_rgb(), is_ghost);
    let mouth_col = ghost_tint(traits.mouth_rgb(), is_ghost);
    let eye_y = head_c.y + head_r.y * 0.14;
    let face_z = head_c.z + head_r.z;

    for side in [-1.0f32, 1.0] {
        let ex = head_c.x + side * head_r.x * 0.39;
        let ez = face_z - 0.018;
        // Glossy curved sclera oval + colored iris dome + bright specular catchlight!
        emit_yuu_ellipsoid(
            out,
            put,
            Vec3::new(ex, eye_y, ez),
            Vec3::new(0.056, 0.058, 0.024),
            6,
            4,
            [0.98, 0.98, 1.0],
            MAT_GLOSS,
        );
        emit_yuu_ellipsoid(
            out,
            put,
            Vec3::new(ex, eye_y - 0.002, ez + 0.014),
            Vec3::new(0.036, 0.042, 0.018),
            6,
            3,
            eye_col,
            MAT_GLOSS,
        );
        emit_yuu_ellipsoid(
            out,
            put,
            Vec3::new(ex - 0.014, eye_y + 0.020, ez + 0.026),
            Vec3::new(0.015, 0.015, 0.010),
            4,
            3,
            [1.0, 1.0, 1.0],
            MAT_GLOSS,
        );
        // Arched curved eyebrow tube.
        let brow = [
            Vec3::new(ex - side * 0.055, eye_y + 0.088, ez - 0.005),
            Vec3::new(ex, eye_y + 0.102, ez + 0.006),
            Vec3::new(ex + side * 0.058, eye_y + 0.082, ez - 0.018),
        ];
        emit_yuu_tube(out, put, &brow, 0.014, 0.013, 4, false, brow_col, MAT_FABRIC);
    }
    // Smooth sculpted 3D button nose.
    emit_yuu_ellipsoid(
        out,
        put,
        Vec3::new(head_c.x, head_c.y - head_r.y * 0.08, face_z + 0.012),
        Vec3::new(0.036, 0.036, 0.034),
        6,
        4,
        darken(skin, 0.92),
        MAT_SKIN,
    );
    // Warm curved smile arc hugging the lower face curve.
    let smile = [
        Vec3::new(head_c.x - 0.082, head_c.y - head_r.y * 0.34, face_z - 0.036),
        Vec3::new(head_c.x - 0.032, head_c.y - head_r.y * 0.40, face_z - 0.014),
        Vec3::new(head_c.x + 0.032, head_c.y - head_r.y * 0.40, face_z - 0.014),
        Vec3::new(head_c.x + 0.082, head_c.y - head_r.y * 0.34, face_z - 0.036),
    ];
    emit_yuu_tube(out, put, &smile, 0.014, 0.014, 4, false, mouth_col, MAT_GLOSS);
}

#[allow(clippy::too_many_arguments)]
fn emit_outfit_detail<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    style: i32,
    tx: f32,
    torso_rx: f32,
    torso_rz: f32,
    torso_h: f32,
    shirt: [f32; 3],
    accent: [f32; 3],
) {
    let top_y = 0.78 + torso_h;
    match style.rem_euclid(4) {
        1 => {
            // Hoodie: draped curved rear hood torus hugging behind the neck.
            let mut hood = Vec::with_capacity(7);
            for i in 0..7 {
                let th = std::f32::consts::PI + (i as f32 / 6.0 - 0.5) * 3.8;
                hood.push(Vec3::new(tx + 0.21 * th.sin(), top_y - 0.02, -0.17 + 0.19 * th.cos()));
            }
            emit_yuu_tube(out, put, &hood, 0.072, 0.058, 5, false, accent, MAT_FABRIC);
        }
        2 => {
            // Jacket: popped curved collar + front center zip accent.
            let mut pop = Vec::with_capacity(7);
            for i in 0..7 {
                let th = std::f32::consts::PI + (i as f32 / 6.0 - 0.5) * 3.6;
                pop.push(Vec3::new(tx + 0.16 * th.sin(), top_y + 0.02, -0.13 + 0.15 * th.cos()));
            }
            emit_yuu_tube(out, put, &pop, 0.032, 0.044, 4, false, shirt, MAT_FABRIC);
            let stripe = [
                Vec3::new(tx, 0.80, -0.16 + torso_rz * 1.02),
                Vec3::new(tx, top_y - 0.08, -0.14 + torso_rz * 0.96),
            ];
            emit_yuu_tube(out, put, &stripe, 0.038, 0.020, 4, false, accent, MAT_FABRIC);
        }
        3 => {
            // Racing jersey: twin vertical curved racing stripes on back (visible in chase cam!).
            for side in [-1.0f32, 1.0] {
                let stripe = [
                    Vec3::new(tx + side * 0.12, 0.80, -0.17 - torso_rz * 0.94),
                    Vec3::new(tx + side * 0.12, 0.78 + torso_h * 0.50, -0.16 - torso_rz * 1.04),
                    Vec3::new(tx + side * 0.11, top_y - 0.06, -0.15 - torso_rz * 0.86),
                ];
                emit_yuu_tube(out, put, &stripe, 0.032, 0.018, 4, false, accent, MAT_FABRIC);
            }
        }
        _ => {
            // Classic tee: smooth torus crew-neck collar ring.
            let mut collar = Vec::with_capacity(8);
            for i in 0..8 {
                let a = (i as f32 / 8.0) * std::f32::consts::TAU;
                collar.push(Vec3::new(tx + 0.145 * a.sin(), top_y - 0.01, -0.13 + 0.135 * a.cos()));
            }
            emit_yuu_tube(out, put, &collar, 0.026, 0.024, 4, true, accent, MAT_FABRIC);
            let _ = torso_rx;
        }
    }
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
    fn generates_distinct_smooth_parametric_meshes_across_all_variants() {
        let mut base = Vec::new();
        build_yuu_driver_mesh(&mut base, &identity_put, &YuuDriverTraits::default(), false, 0.0);
        assert!(!base.is_empty());
        assert!(
            base.len() < 4500,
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
        assert!(full.len() < 6000, "fully accessorized yuu fits budget: {}", full.len());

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
            assert_eq!(v.len() % 3, 0);
            assert!(v.iter().all(|vx| vx.pos.iter().all(|p| p.is_finite())));
            assert!(v.iter().all(|vx| {
                let n2: f32 = vx.normal.iter().map(|n| n * n).sum();
                (n2 - 1.0).abs() < 1e-2
            }));
        }
    }
}
