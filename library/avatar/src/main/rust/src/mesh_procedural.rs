// Continuous parametric organic head with sculpted 3D nose and seamless baked
// spherical face UVs, sculpted curved ears, lofted neck, and top-level assembly.
//
// Included by `mesh.rs` (same module scope) so every file stays < 500 lines.

fn j(name: &str) -> f32 {
    joint_by_name(name).map(|jj| jj as u32 as f32).unwrap_or(0.0)
}

/// Center of the sculpted stylized parametric head in model space (aligned over
/// the `head` joint at y = 1.19 for natural Nintendo/Yuu proportions).
const HEAD_CENTER: Vec3 = Vec3::new(0.0, 1.245, 0.0);

/// Per-face-shape anatomical contour parameters:
/// `(jaw_width, cheek_fullness, chin_drop, jaw_squareness, brow_width)`.
fn face_shape_profile(face_shape: i32) -> (f32, f32, f32, f32, f32) {
    match face_shape.rem_euclid(8) {
        1 => (0.80, 0.96, 0.004, 0.00, 0.96),  // Slim oval
        2 => (0.97, 1.07, -0.006, 0.00, 1.02), // Soft round
        3 => (0.98, 1.01, -0.002, 0.10, 1.01), // Sculpted square jaw
        4 => (0.82, 0.95, 0.015, 0.00, 0.96),  // Long slender
        5 => (0.74, 1.06, 0.006, 0.00, 1.04),  // Heart / tapered chin
        6 => (0.78, 1.06, 0.004, 0.00, 0.94),  // Diamond cheekbones
        7 => (1.03, 1.08, -0.008, 0.04, 1.00), // Broad cheerful
        _ => (0.86, 1.00, 0.000, 0.00, 0.99),  // Classic oval
    }
}

/// Evaluate one point on the continuous organic parametric head surface at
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
    let cheek_band = (1.0 - ((cos_p + 0.10) / 0.44).powi(2)).clamp(0.0, 1.0);
    let brow_band = (1.0 - ((cos_p - 0.36) / 0.28).powi(2)).clamp(0.0, 1.0);
    let front = cz.max(0.0);
    let back = (-cz).max(0.0);

    // Smooth anatomical width curve from cranium -> cheeks -> jaw -> chin.
    let jaw_taper = 1.0 - (1.0 - jaw_w) * lower.powf(1.22);
    let cheek_swell = cheek_band * ((cheek_w - 1.0) * 0.65 + front * 0.042);
    let jaw_corner = jaw_sq * lower * (1.0 - lower) * 4.0 * (sx * cz).abs();
    let brow_mod = brow_band * (brow_w - 1.0) * 0.45;
    let rx = (0.178 * (jaw_taper + cheek_swell + jaw_corner + brow_mod) + radial_offset).max(0.02);

    // Charming stylized proportions: full rounded cranium above, soft chin below.
    let ry = if cos_p >= 0.0 {
        0.194 + 0.006 * upper + radial_offset
    } else {
        0.198 + chin_drop + radial_offset
    };

    // True smooth rounded 3D face depth (no flat decal plane): gentle brow & cheek fullness,
    // soft occipital curve behind, and graceful chin tuck below.
    let mut rz = 0.168 + radial_offset;
    rz += 0.010 * back * (1.0 - lower);
    rz -= 0.020 * back * lower.powf(1.3);
    rz += 0.004 * brow_band * front;
    rz += 0.005 * cheek_band * front;
    rz -= 0.014 * lower * lower * front;

    Vec3::new(
        HEAD_CENTER.x + sin_p * sx * rx,
        HEAD_CENTER.y + cos_p * ry,
        HEAD_CENTER.z + sin_p * cz * rz,
    )
}

/// Evaluate a point on the bare head surface including the smooth sculpted 3D nose
/// (Switch Mii / Animal Crossing style Gaussian bridge + rounded tip directly on the
/// continuous parametric head surface so it shares seamless skin lighting).
fn head_point_with_nose(theta: f32, phi: f32, traits: &YuuTraits) -> Vec3 {
    let mut p = head_surface_point(theta, phi, traits.face_shape, 0.0);
    if theta.abs() < 1.0 {
        let nose_phi = 1.80 - (traits.nose_height.clamp(0.0, 1.0) - 0.5) * 0.18;
        let (tip_out, tip_w, tip_h, bridge_out, bridge_w) =
            match traits.nose_style.rem_euclid(5) {
                1 => (0.031f32, 0.135f32, 0.110f32, 0.016f32, 0.085f32), // Classic sculpted bridge
                2 => (0.033, 0.175, 0.125, 0.009, 0.105),                // Soft rounded button
                3 => (0.026, 0.125, 0.095, 0.012, 0.078),                // Delicate petite
                4 => (0.032, 0.195, 0.120, 0.010, 0.110),                // Broad cheerful
                _ => (0.029, 0.150, 0.110, 0.010, 0.092),                // Cute button nose
            };
        let tip = (-(theta / tip_w).powi(2) - ((phi - nose_phi) / tip_h).powi(2)).exp();
        let bridge =
            (-(theta / bridge_w).powi(2) - ((phi - (nose_phi - 0.135)) / 0.155).powi(2)).exp();
        p.z += tip_out * tip + bridge_out * bridge;
        p.y -= 0.003 * tip;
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

/// Emit sculpted organic left & right ears (curved outer helix + recessed inner concha).
fn push_parametric_ears(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let head = SkinBind::rigid(j("head"));
    let ear_s = 0.72 + traits.ear_size.clamp(0.0, 1.0) * 0.56;
    let face_shape = traits.face_shape;

    for side in [-1.0f32, 1.0] {
        let anchor = head_surface_point(side * std::f32::consts::FRAC_PI_2, 1.64, face_shape, -0.008);
        let center = Vec3::new(anchor.x + side * 0.008 * ear_s, anchor.y, anchor.z - 0.008);
        let rot = Quat::from_euler(
            glam::EulerRot::XYZ,
            0.0,
            (side * -18.0f32).to_radians(),
            (side * -8.0f32).to_radians(),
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
                let lobe_taper = if dir.y < 0.0 { 1.0 + dir.y * 0.26 } else { 1.0 };
                let cup = (dir.z.max(0.0)) * 0.006 * ear_s * side;
                let local = Vec3::new(
                    dir.x * 0.025 * ear_s * lobe_taper + cup,
                    dir.y * 0.048 * ear_s,
                    dir.z * 0.032 * ear_s * lobe_taper,
                );
                center + rot * local
            },
            |_pos, _v| head,
        );
        emit_ellipsoid(
            out,
            center + rot * Vec3::new(side * 0.007 * ear_s, -0.002 * ear_s, 0.010 * ear_s),
            Vec3::new(0.012 * ear_s, 0.025 * ear_s, 0.014 * ear_s),
            rot,
            6,
            4,
            MaterialSlot::SkinShade,
            head,
        );
    }
}

/// Emit natural short continuous lofted neck rising from collarbone into skull base.
fn push_lofted_neck(out: &mut Vec<YuuVertex>) {
    let neck = j("neck");
    let chest = j("chest");
    let head = j("head");
    let rings = [
        LoftRing::axis_aligned(Vec3::new(0.0, 0.945, -0.004), 0.072, 0.066, SkinBind::blend2(chest, neck, 0.35), 0.0),
        LoftRing::axis_aligned(Vec3::new(0.0, 0.990, -0.002), 0.060, 0.058, SkinBind::blend2(neck, chest, 0.25), 0.38),
        LoftRing::axis_aligned(Vec3::new(0.0, 1.045, 0.000), 0.058, 0.058, SkinBind::rigid(neck), 0.72),
        LoftRing::axis_aligned(Vec3::new(0.0, 1.095, 0.002), 0.064, 0.064, SkinBind::blend2(neck, head, 0.50), 1.0),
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
        let bare = head_surface_point(0.0, 1.80, traits.face_shape, 0.0);
        let with_nose = head_point_with_nose(0.0, 1.80, &traits);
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
}
