// Continuous parametric organic head with sculpted 3D nose and seamless baked
// spherical face UVs, sculpted curved ears, lofted neck, and top-level assembly.
//
// Included by `mesh.rs` (same module scope) so every file stays < 500 lines.

fn j(name: &str) -> f32 {
    joint_by_name(name).map(|jj| jj as u32 as f32).unwrap_or(0.0)
}

/// Center of the Theme #3 Chibi Yuu squircle-oval head in model space
/// (2.4-head ratio, sitting snugly above the compact collar with zero long neck).
const HEAD_CENTER: Vec3 = Vec3::new(0.0, 1.215, 0.0);

/// Per-face-shape anatomical contour parameters:
/// `(jaw_width, cheek_fullness, chin_drop, jaw_squareness, brow_width)`.
fn face_shape_profile(face_shape: i32) -> (f32, f32, f32, f32, f32) {
    match face_shape.rem_euclid(8) {
        1 => (0.86, 0.98, 0.004, 0.00, 0.97),  // Slim chibi oval
        2 => (1.02, 1.08, -0.006, 0.00, 1.02), // Soft chubby round
        3 => (1.01, 1.02, -0.002, 0.09, 1.01), // Soft squircle jaw
        4 => (0.88, 0.96, 0.014, 0.00, 0.97),  // Gentle oval
        5 => (0.80, 1.06, 0.005, 0.00, 1.03),  // Heart / cute tapered chin
        6 => (0.84, 1.06, 0.003, 0.00, 0.96),  // Soft diamond cheeks
        7 => (1.05, 1.09, -0.008, 0.04, 1.01), // Broad cheerful chibi
        _ => (0.94, 1.03, 0.000, 0.02, 1.00),  // Theme #3 classic squircle-oval
    }
}

/// Evaluate one point on the continuous Theme #3 chibi squircle-oval head surface at
/// spherical coordinates `(theta, phi)` (`phi = 0` crown, `phi = PI` chin;
/// `theta = 0` front `+Z`), expanded outward by `radial_offset`.
fn head_surface_point(theta: f32, phi: f32, face_shape: i32, radial_offset: f32) -> Vec3 {
    let (jaw_w, cheek_w, chin_drop, jaw_sq, brow_w) = face_shape_profile(face_shape);
    let sin_p = phi.sin().max(0.0);
    let cos_p = phi.cos();
    let sx = theta.sin();
    let cz = theta.cos();

    let lower = ((-cos_p - 0.04) / 0.96).clamp(0.0, 1.0);
    let upper = ((cos_p - 0.15) / 0.85).clamp(0.0, 1.0);
    let cheek_band = (1.0 - ((cos_p + 0.14) / 0.48).powi(2)).clamp(0.0, 1.0);
    let brow_band = (1.0 - ((cos_p - 0.34) / 0.30).powi(2)).clamp(0.0, 1.0);
    let front = cz.max(0.0);
    let back = (-cz).max(0.0);

    // Theme #3 Animal Crossing x Wii squircle-oval silhouette: generously wide
    // plump cheeks, soft continuous rounded crown, and cozy tucked chin.
    let squircle_boost = 1.0 + 0.032 * (2.0 * phi).sin().powi(2);
    let jaw_taper = 1.0 - (1.0 - jaw_w) * lower.powf(1.30);
    let cheek_swell = cheek_band * ((cheek_w - 1.0) * 0.65 + front * 0.048);
    let jaw_corner = jaw_sq * lower * (1.0 - lower) * 4.0 * (sx * cz).abs();
    let brow_mod = brow_band * (brow_w - 1.0) * 0.42;
    let rx = (0.212 * squircle_boost * (jaw_taper + cheek_swell + jaw_corner + brow_mod)
        + radial_offset)
        .max(0.02);

    // 2.4-head chibi ratio: full dome above, soft rounded chin sitting right on collar.
    let ry = if cos_p >= 0.0 {
        0.200 + 0.006 * upper + radial_offset
    } else {
        0.204 + chin_drop + radial_offset
    };

    // Smooth plump 3D bean/squircle depth (zero flat plane, zero sharp jawbone).
    let mut rz = 0.194 * squircle_boost + radial_offset;
    rz += 0.010 * back * (1.0 - lower);
    rz -= 0.018 * back * lower.powf(1.3);
    rz += 0.004 * brow_band * front;
    rz += 0.008 * cheek_band * front;
    rz -= 0.012 * lower * lower * front;

    Vec3::new(
        HEAD_CENTER.x + sin_p * sx * rx,
        HEAD_CENTER.y + cos_p * ry,
        HEAD_CENTER.z + sin_p * cz * rz,
    )
}

/// Evaluate a point on the bare head surface including the subtle cute Theme #3
/// button nose sculpted smoothly onto the continuous parametric head surface.
fn head_point_with_nose(theta: f32, phi: f32, traits: &YuuTraits) -> Vec3 {
    let mut p = head_surface_point(theta, phi, traits.face_shape, 0.0);
    if theta.abs() < 1.0 {
        let nose_phi = 1.76 - (traits.nose_height.clamp(0.0, 1.0) - 0.5) * 0.16;
        let (tip_out, tip_w, tip_h, bridge_out, bridge_w) =
            match traits.nose_style.rem_euclid(5) {
                1 => (0.025f32, 0.130f32, 0.100f32, 0.009f32, 0.080f32), // Subtle sculpted button
                2 => (0.027, 0.165, 0.115, 0.005, 0.095),                // Plump cute button
                3 => (0.022, 0.120, 0.090, 0.006, 0.074),                // Petite button
                4 => (0.026, 0.180, 0.112, 0.006, 0.100),                // Broad friendly button
                _ => (0.024, 0.145, 0.102, 0.005, 0.086),                // Classic Theme #3 button
            };
        let tip = (-(theta / tip_w).powi(2) - ((phi - nose_phi) / tip_h).powi(2)).exp();
        let bridge =
            (-(theta / bridge_w).powi(2) - ((phi - (nose_phi - 0.120)) / 0.135).powi(2)).exp();
        p.z += tip_out * tip + bridge_out * bridge;
        p.y -= 0.002 * tip;
    }
    p
}

/// Emit the continuous `(theta, phi)` organic head surface mapped directly onto
/// `MaterialSlot::HeadFace` (`u = 0.5 + theta / TAU`, `v = phi / PI`), with denser
/// vertex clustering across the front face so the 3D sculpted nose shades silky-smooth.
fn push_parametric_head(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let head = j("head");
    let neck = j("neck");
    let pi = std::f32::consts::PI;
    let tau = std::f32::consts::TAU;
    let (nu, nv) = (20usize, 12usize);

    let mut grid = Vec::with_capacity(nv + 1);
    for iv in 0..=nv {
        let v_lin = iv as f32 / nv as f32; // 0 = chin (phi = PI), 1 = crown (phi = 0)
        let q = 1.0 - v_lin;
        // Gently concentrate latitude rows over the eyes/nose/mouth band (q ≈ 0.5).
        let phi = pi * (q + 0.058 * (tau * q).sin()).clamp(0.0, 1.0);
        let mut row = Vec::with_capacity(nu + 1);
        for iu in 0..=nu {
            let t = iu as f32 / nu as f32; // 0..1 -> theta = -PI..+PI (front center at 0.5)
            let s = 2.0 * t - 1.0;
            // Concentrate longitude columns over the front face (s ≈ 0) for crisp 3D nose form.
            let theta = pi * (0.60 * s + 0.40 * s * s * s);
            let pos = head_point_with_nose(theta, phi, traits);
            let neck_w = ((1.095 - pos.y) / 0.06).clamp(0.0, 1.0) * 0.20;
            let skin = SkinBind::blend2(head, neck, neck_w);
            let u_tex = (0.5 + theta / tau).clamp(0.0, 1.0);
            let v_tex = (phi / pi).clamp(0.0, 1.0);
            row.push(GridPt { pos, uv: [u_tex, v_tex], skin });
        }
        grid.push(row);
    }
    emit_smooth_grid(out, &grid, MaterialSlot::HeadFace, true, true, true);
}

/// Emit cute rounded chibi ears tucked naturally against the squircle head sides.
fn push_parametric_ears(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let head = SkinBind::rigid(j("head"));
    let ear_s = 0.72 + traits.ear_size.clamp(0.0, 1.0) * 0.50;
    let face_shape = traits.face_shape;

    for side in [-1.0f32, 1.0] {
        let anchor =
            head_surface_point(side * std::f32::consts::FRAC_PI_2, 1.66, face_shape, -0.010);
        let center = Vec3::new(anchor.x + side * 0.007 * ear_s, anchor.y, anchor.z - 0.006);
        let rot = Quat::from_euler(
            glam::EulerRot::XYZ,
            0.0,
            (side * -16.0f32).to_radians(),
            (side * -6.0f32).to_radians(),
        );
        emit_parametric_surface(
            out,
            8,
            5,
            std::f32::consts::PI,
            0.0,
            MaterialSlot::Skin,
            true,
            true,
            |_theta, _phi, dir| {
                let lobe_taper = if dir.y < 0.0 { 1.0 + dir.y * 0.18 } else { 1.0 };
                let cup = (dir.z.max(0.0)) * 0.005 * ear_s * side;
                let local = Vec3::new(
                    dir.x * 0.024 * ear_s * lobe_taper + cup,
                    dir.y * 0.041 * ear_s,
                    dir.z * 0.029 * ear_s * lobe_taper,
                );
                center + rot * local
            },
            |_pos, _v| head,
        );
        emit_ellipsoid(
            out,
            center + rot * Vec3::new(side * 0.006 * ear_s, -0.002 * ear_s, 0.009 * ear_s),
            Vec3::new(0.011 * ear_s, 0.021 * ear_s, 0.012 * ear_s),
            rot,
            6,
            4,
            MaterialSlot::SkinShade,
            head,
        );
    }
}

/// Emit compact snug chibi collar-connector under the chin (zero creepy long human neck!).
fn push_lofted_neck(out: &mut Vec<YuuVertex>) {
    let neck = j("neck");
    let chest = j("chest");
    let head = j("head");
    let rings = [
        LoftRing::axis_aligned(
            Vec3::new(0.0, 0.955, -0.002),
            0.072,
            0.068,
            SkinBind::blend2(chest, neck, 0.40),
            0.0,
        ),
        LoftRing::axis_aligned(
            Vec3::new(0.0, 0.995, 0.000),
            0.066,
            0.064,
            SkinBind::rigid(neck),
            0.50,
        ),
        LoftRing::axis_aligned(
            Vec3::new(0.0, 1.038, 0.002),
            0.072,
            0.070,
            SkinBind::blend2(neck, head, 0.55),
            1.0,
        ),
    ];
    emit_lofted_rings(out, &rings, 10, MaterialSlot::Skin, false, false);
}

/// Build the complete stylized 3D parametric upper-body Yuu avatar mesh.
pub fn build_avatar_mesh(traits: &YuuTraits) -> Vec<YuuVertex> {
    let mut out = Vec::with_capacity(6144);
    push_parametric_head(&mut out, traits);
    push_parametric_ears(&mut out, traits);
    push_lofted_neck(&mut out);
    push_outfit_body(&mut out, traits);
    push_hair_mesh(&mut out, traits);
    push_glasses_mesh(&mut out, traits);
    push_beard_mesh(&mut out, traits);
    push_hat_mesh(&mut out, traits);
    out
}

#[cfg(test)]
mod procedural_tests {
    use super::*;

    #[test]
    fn joint_index_helper_maps_names_and_defaults_to_root() {
        assert_eq!(j("head"), 4.0);
        assert_eq!(j("root"), 0.0);
        assert_eq!(j("hand_L"), 8.0);
        assert_eq!(j("nope"), 0.0);
    }

    #[test]
    fn face_shape_profiles_and_3d_nose_sculpt_head_geometry() {
        let oval = head_surface_point(0.8, 2.3, 0, 0.0);
        let round = head_surface_point(0.8, 2.3, 2, 0.0);
        let heart = head_surface_point(0.8, 2.3, 5, 0.0);
        assert!(round.x > oval.x, "round jaw should be wider than oval");
        assert!(heart.x < oval.x, "heart jaw should taper narrower than oval");

        let traits = YuuTraits::default();
        let bare = head_surface_point(0.0, 1.76, traits.face_shape, 0.0);
        let with_nose = head_point_with_nose(0.0, 1.76, &traits);
        assert!(
            with_nose.z > bare.z + 0.018,
            "sculpted 3D nose must protrude smoothly past bare head: {} vs {}",
            with_nose.z,
            bare.z
        );
    }

    #[test]
    fn procedural_mesh_global_invariants_and_determinism() {
        let traits = YuuTraits::default();
        let (a, b) = (build_avatar_mesh(&traits), build_avatar_mesh(&traits));
        assert_eq!(a.len(), b.len());
        assert!(a.iter().zip(&b).all(|(x, y)| x.pos == y.pos && x.uv == y.uv));
        assert_eq!(a.len() % 3, 0);
        for v in &a {
            assert!(v.pos.iter().all(|p| p.is_finite()));
            assert!((v.weights.iter().sum::<f32>() - 1.0).abs() < 1e-4);
            assert!(v.joints.iter().all(|j| (0.0..JOINT_COUNT as f32).contains(j)));
            assert!(v.uv.iter().all(|u| (0.0..=1.0).contains(u)));
            assert!((v.normal.iter().map(|n| n * n).sum::<f32>() - 1.0).abs() < 1e-3);
        }
    }

    #[test]
    fn nose_slider_sculpts_3d_nose_without_changing_vertex_count() {
        let base = build_avatar_mesh(&YuuTraits::default());
        let shifted = build_avatar_mesh(&YuuTraits {
            nose_height: 1.0,
            nose_style: 2,
            ..Default::default()
        });
        assert_eq!(base.len(), shifted.len());
        assert_ne!(
            base.iter().map(|v| v.pos).collect::<Vec<_>>(),
            shifted.iter().map(|v| v.pos).collect::<Vec<_>>()
        );
        let neg = build_avatar_mesh(&YuuTraits { mole_style: -1, ..Default::default() });
        assert_eq!(neg.len(), base.len());
    }

    #[test]
    fn theme3_chibi_proportions_keep_squircle_head_and_snug_collar() {
        let crown = head_surface_point(0.0, 0.0, 0, 0.0);
        let chin = head_surface_point(0.0, std::f32::consts::PI, 0, 0.0);
        let cheek_r = head_surface_point(std::f32::consts::FRAC_PI_2, std::f32::consts::FRAC_PI_2, 0, 0.0);
        let head_h = crown.y - chin.y;
        let head_w = cheek_r.x * 2.0;
        assert!(head_h > 0.38 && head_h < 0.45, "chibi head height {head_h}");
        assert!(head_w > 0.40 && head_w < 0.48, "generous squircle head width {head_w}");
        // Chin sits snugly near collar (y ~ 1.01) — zero creepy long human neck.
        assert!(chin.y < 1.04 && chin.y > 0.98, "snug chibi chin height {}", chin.y);
    }
}
