//! Parametric 3D Yuu cockpit driver mesh builder for `kart_engine`.
//!
//! Matches `:library:avatar`'s continuous `(theta, phi)` organic head, sculpted
//! ears, smooth lofted torso/collar/arms/hands, and curved hairstyles/glasses/
//! headwear/facial hair — zero cuboid/box primitives.

use crate::mesh::{darken, KartVertex};
use crate::mesh_driver_prims::ghost_tint;
use crate::mesh_yuu_accessories::{emit_yuu_beard, emit_yuu_glasses, emit_yuu_hat};
use crate::mesh_yuu_param::{
    emit_yuu_ellipsoid, emit_yuu_grid, emit_yuu_loft, emit_yuu_tube, yuu_head_point,
    yuu_head_point_with_nose, MAT_FABRIC, MAT_GLOSS, MAT_SKIN,
};
use crate::mesh_yuu_styles::emit_yuu_hair;
pub use crate::yuu_traits::YuuDriverTraits;
use glam::Vec3;

/// Build the continuous parametric 3D Yuu avatar seated inside the kart cockpit,
/// articulated by the live physics-driven [`crate::driver_anim::DriverAnimPose`].
pub fn build_yuu_driver_mesh<F: Fn(f32, f32, f32) -> [f32; 3]>(
    out: &mut Vec<KartVertex>,
    put: &F,
    traits: &YuuDriverTraits,
    is_ghost: bool,
    steer: f32,
    pose: crate::driver_anim::DriverAnimPose,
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
    let torso_pivot = [0.0, 0.78, -0.16];
    let torso_put = |lx: f32, ly: f32, lz: f32| -> [f32; 3] {
        let p = crate::driver_anim::rotate_proc_point(
            [lx, ly + pose.torso_bounce, lz],
            torso_pivot,
            pose.torso_yaw,
            pose.torso_pitch,
            pose.torso_roll,
        );
        put(p[0], p[1], p[2])
    };
    let torso_rings = [
        (Vec3::new(tx * 0.4, 0.78, -0.17), torso_rx * 0.86, torso_rz * 0.90),
        (Vec3::new(tx * 0.7, 0.78 + torso_h * 0.38, -0.16), torso_rx * 1.02, torso_rz * 1.04),
        (Vec3::new(tx * 0.9, 0.78 + torso_h * 0.76, -0.15), torso_rx * 0.98, torso_rz * 0.94),
        (Vec3::new(tx, 0.78 + torso_h * 0.94, -0.14), torso_rx * 0.62, torso_rz * 0.66),
        (Vec3::new(tx, 0.78 + torso_h, -0.13), 0.13, 0.12),
    ];
    emit_yuu_loft(out, &torso_put, &torso_rings, 10, true, false, shirt, MAT_FABRIC);
    emit_outfit_detail(
        out,
        &torso_put,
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
        let shoulder = [tx + side * (torso_rx * 0.94), 0.78 + torso_h * 0.76, -0.13];
        let (ap, ay, ar) = if side < 0.0 {
            (pose.arm_l_pitch, pose.arm_l_yaw, pose.arm_l_roll)
        } else {
            (pose.arm_r_pitch, pose.arm_r_yaw, pose.arm_r_roll)
        };
        let arm_put = |lx: f32, ly: f32, lz: f32| -> [f32; 3] {
            let p = crate::driver_anim::rotate_proc_arm([lx, ly, lz], shoulder, ap, ay, ar);
            torso_put(p[0], p[1], p[2])
        };
        let arm_spine = [
            Vec3::from_array(shoulder),
            Vec3::new(tx + side * (torso_rx + 0.08), 0.98, 0.06),
            Vec3::new(lean * 0.8 + side * 0.31, 0.96, 0.28),
            Vec3::new(lean + side * 0.24, 0.96, 0.43),
        ];
        emit_yuu_tube(out, &arm_put, &arm_spine, 0.078, 0.078, 6, false, shirt, MAT_FABRIC);
        emit_yuu_ellipsoid(
            out,
            &arm_put,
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
    emit_yuu_loft(out, &torso_put, &neck_rings, 8, false, false, darken(skin, 0.94), MAT_SKIN);

    // 4. Continuous parametric `(theta, phi)` organic sculpted head with built-in 3D nose!
    let hs = traits.head_scale();
    let head_r = Vec3::new(0.285 * hs[0], 0.295 * hs[1], 0.275 * hs[2]);
    let head_c = Vec3::new(lean, neck_y + 0.07 + head_r.y, -0.10);
    let head_pivot = [lean, neck_y + 0.08, -0.11];
    let head_put = |lx: f32, ly: f32, lz: f32| -> [f32; 3] {
        let p = crate::driver_anim::rotate_proc_point(
            [lx, ly, lz],
            head_pivot,
            pose.head_yaw,
            pose.head_pitch,
            pose.head_roll,
        );
        torso_put(p[0], p[1], p[2])
    };
    let pi = std::f32::consts::PI;
    let tau = std::f32::consts::TAU;
    let (nu, nv) = (16usize, 10usize);
    let mut head_grid = Vec::with_capacity(nv + 1);
    for iv in 0..=nv {
        let q = 1.0 - iv as f32 / nv as f32;
        let phi = pi * (q + 0.055 * (tau * q).sin()).clamp(0.0, 1.0);
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let s = 2.0 * (iu as f32 / nu as f32) - 1.0;
            let th = pi * (0.60 * s + 0.40 * s * s * s);
            row.push(yuu_head_point_with_nose(th, phi, traits.face_shape, head_c, head_r, 0.0));
        }
        head_grid.push(row);
    }
    emit_yuu_grid(out, &head_put, &head_grid, skin, MAT_SKIN, true, true, true);

    // 5. Smooth sculpted organic ears scaled by `ear_size` (exact skin match!).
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
            &head_put,
            anchor + Vec3::new(side * 0.018 * ear_s, 0.0, -0.012),
            Vec3::new(0.038 * ear_s, 0.072 * ear_s, 0.048 * ear_s),
            6,
            4,
            skin,
            MAT_SKIN,
        );
    }

    // 6. Sculpted expressive glossy eyes, curved brows & curved smile (nose is sculpted on head!).
    emit_yuu_face_features(out, &head_put, traits, is_ghost, head_c, head_r);

    // 7. Parametric hair, facial hair, glasses, headwear.
    emit_yuu_hair(
        out,
        &head_put,
        traits.hair_style,
        traits.hat_style,
        traits.face_shape,
        head_c,
        head_r,
        hair,
        accent,
    );
    if traits.beard_style > 0 {
        emit_yuu_beard(out, &head_put, traits.beard_style, traits.face_shape, head_c, head_r, hair);
    }
    if traits.glasses_style > 0 {
        let g_col = ghost_tint(traits.glasses_rgb(), is_ghost);
        emit_yuu_glasses(out, &head_put, traits.glasses_style, head_c, head_r, g_col);
    }
    if traits.hat_style > 0 {
        let hat_col = ghost_tint(traits.hat_rgb(), is_ghost);
        emit_yuu_hat(
            out,
            &head_put,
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
) {
    let eye_col = ghost_tint(traits.eye_rgb(), is_ghost);
    let brow_col = ghost_tint(traits.brow_rgb(), is_ghost);
    let mouth_col = ghost_tint(traits.mouth_rgb(), is_ghost);
    let eye_y = head_c.y + head_r.y * 0.09;
    let face_z = head_c.z + head_r.z;

    for side in [-1.0f32, 1.0] {
        let ex = head_c.x + side * head_r.x * 0.36;
        let ez = face_z - 0.020;
        // Glossy curved sclera oval + colored iris dome + bright specular catchlight!
        emit_yuu_ellipsoid(
            out,
            put,
            Vec3::new(ex, eye_y, ez),
            Vec3::new(0.052, 0.054, 0.022),
            6,
            4,
            [0.98, 0.98, 1.0],
            MAT_GLOSS,
        );
        emit_yuu_ellipsoid(
            out,
            put,
            Vec3::new(ex, eye_y - 0.002, ez + 0.013),
            Vec3::new(0.034, 0.040, 0.017),
            6,
            3,
            eye_col,
            MAT_GLOSS,
        );
        emit_yuu_ellipsoid(
            out,
            put,
            Vec3::new(ex - 0.013, eye_y + 0.018, ez + 0.024),
            Vec3::new(0.014, 0.014, 0.009),
            4,
            3,
            [1.0, 1.0, 1.0],
            MAT_GLOSS,
        );
        // Arched curved eyebrow tube.
        let brow = [
            Vec3::new(ex - side * 0.052, eye_y + 0.082, ez - 0.005),
            Vec3::new(ex, eye_y + 0.096, ez + 0.006),
            Vec3::new(ex + side * 0.054, eye_y + 0.076, ez - 0.018),
        ];
        emit_yuu_tube(out, put, &brow, 0.013, 0.012, 4, false, brow_col, MAT_FABRIC);
    }
    // Warm curved smile arc hugging the lower face curve (3D nose is sculpted directly on head).
    let smile = [
        Vec3::new(head_c.x - 0.080, head_c.y - head_r.y * 0.36, face_z - 0.042),
        Vec3::new(head_c.x - 0.030, head_c.y - head_r.y * 0.42, face_z - 0.020),
        Vec3::new(head_c.x + 0.030, head_c.y - head_r.y * 0.42, face_z - 0.020),
        Vec3::new(head_c.x + 0.080, head_c.y - head_r.y * 0.36, face_z - 0.042),
    ];
    emit_yuu_tube(out, put, &smile, 0.013, 0.013, 4, false, mouth_col, MAT_GLOSS);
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
        let neutral = crate::driver_anim::DriverAnimPose::default();
        build_yuu_driver_mesh(
            &mut base,
            &identity_put,
            &YuuDriverTraits::default(),
            false,
            0.0,
            neutral,
        );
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
        build_yuu_driver_mesh(&mut full, &identity_put, &accessorized, false, 0.5, neutral);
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
            let pose =
                crate::driver_anim::compute_driver_pose(crate::driver_anim::DriverAnimInput {
                    steer: -0.3,
                    drift_dir: -1.0,
                    drift_tier: (style % 4) as u8,
                    speed: 40.0,
                    trick_timer: if style == 3 { 0.3 } else { 0.0 },
                    look_back: style == 5,
                    ..Default::default()
                });
            build_yuu_driver_mesh(&mut v, &identity_put, &t, style % 2 == 0, -0.3, pose);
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
