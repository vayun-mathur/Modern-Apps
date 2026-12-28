// Continuous parametric organic head, sculpted curved ears, lofted neck,
// face decals, and top-level avatar assembly.
//
// Included by `mesh.rs` (same module scope) so every file stays < 500 lines.

fn j(name: &str) -> f32 {
    joint_by_name(name).map(|jj| jj as u32 as f32).unwrap_or(0.0)
}

/// Center of the sculpted stylized parametric head in model space (aligned over
/// the `head` joint at y = 1.19 for natural Nintendo/Yuu proportions).
const HEAD_CENTER: Vec3 = Vec3::new(0.0, 1.245, 0.0);

/// Face decal plane: just proud of the smooth front face mask (z <= 0.1655)
/// so decals sit flush without z-fighting, floating edges, or clipping.
const FACE_Z: f32 = 0.169;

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

    // Smooth anatomical width curve from cranium → cheeks → jaw → chin.
    let jaw_taper = 1.0 - (1.0 - jaw_w) * lower.powf(1.22);
    let cheek_swell = cheek_band * ((cheek_w - 1.0) * 0.65 + front * 0.038);
    let jaw_corner = jaw_sq * lower * (1.0 - lower) * 4.0 * (sx * cz).abs();
    let brow_mod = brow_band * (brow_w - 1.0) * 0.45;
    let rx = (0.178 * (jaw_taper + cheek_swell + jaw_corner + brow_mod) + radial_offset).max(0.02);

    // Charming stylized proportions: full rounded cranium above, soft chin below.
    let ry = if cos_p >= 0.0 {
        0.194 + 0.006 * upper + radial_offset
    } else {
        0.198 + chin_drop + radial_offset
    };

    // Depth profile: gentle brow & occipital fullness, smooth nape & chin tuck.
    let mut rz = 0.165 + radial_offset;
    rz += 0.009 * back * (1.0 - lower);
    rz -= 0.020 * back * lower.powf(1.3);
    rz += 0.003 * brow_band * front;
    rz -= 0.014 * lower * lower * front;

    // Smoothly flatten the central facial-mask plane across the decal region
    // so the head's own surface normal aligns closely with `[0, 0, 1]` right
    // behind `FACE_Z = 0.169`, blending decals invisibly into the skin!
    let mut z_unit = sin_p * cz;
    if radial_offset.abs() < 1e-4 && front > 0.25 {
        let f_u = ((front - 0.30) / 0.42).clamp(0.0, 1.0);
        let f_u = f_u * f_u * (3.0 - 2.0 * f_u);
        let f_v = (1.0 - ((cos_p - 0.02) / 0.72).powi(2)).clamp(0.0, 1.0);
        let face_mask = f_u * f_v;
        let soft_z = z_unit.max(0.0).powf(0.22);
        z_unit = z_unit + (soft_z - z_unit) * face_mask * 0.94;
    }

    let x = HEAD_CENTER.x + sin_p * sx * rx;
    let y = HEAD_CENTER.y + cos_p * ry;
    let mut z = HEAD_CENTER.z + z_unit * rz;
    if radial_offset.abs() < 1e-4 && z > 0.1665 {
        z = 0.1665;
    }
    Vec3::new(x, y, z)
}

/// Emit the continuous `(theta, phi)` organic head surface.
fn push_parametric_head(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let head = j("head");
    let neck = j("neck");
    let face_shape = traits.face_shape;

    emit_parametric_surface(
        out,
        18,
        11,
        std::f32::consts::PI,
        0.0,
        MaterialSlot::Skin,
        true,
        true,
        |theta, phi, _dir| head_surface_point(theta, phi, face_shape, 0.0),
        |pos, _v| {
            // Keep the face & cranium 100% rigid on `head` so face decals and
            // glasses stay locked during nods/tilts; blend only under-chin.
            let neck_w = ((1.095 - pos.y) / 0.06).clamp(0.0, 1.0) * 0.20;
            SkinBind::blend2(head, neck, neck_w)
        },
    );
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

fn push_decal_quad(out: &mut Vec<YuuVertex>, cx: f32, cy: f32, hw: f32, hh: f32, uv: [f32; 4]) {
    let head = j("head");
    // Atlas Y runs top-down (`uv[1]` = top, `uv[3]` = bottom), while world Y runs bottom-up.
    let corners = [
        ([cx - hw, cy - hh], [uv[0], uv[3]]),
        ([cx + hw, cy - hh], [uv[2], uv[3]]),
        ([cx + hw, cy + hh], [uv[2], uv[1]]),
        ([cx - hw, cy + hh], [uv[0], uv[1]]),
    ];
    for k in [0, 1, 2, 0, 2, 3] {
        let (xy, t) = corners[k];
        out.push(YuuVertex {
            pos: [xy[0], xy[1], FACE_Z],
            normal: [0.0, 0.0, 1.0],
            uv: t,
            joints: [head, 0.0, 0.0, 0.0],
            weights: [1.0, 0.0, 0.0, 0.0],
        });
    }
}

fn push_face_decals(out: &mut Vec<YuuVertex>, traits: &YuuTraits) {
    let eye_off = 0.032 + traits.eye_spacing.clamp(0.0, 1.0) * 0.030;
    let eye_hw = eye_off + 0.042 + traits.eye_size.clamp(0.0, 1.0) * 0.026;
    let eye_cy = 1.268 + (traits.eye_height.clamp(0.0, 1.0) - 0.5) * 0.055;
    let eye_hh = 0.026 + traits.eye_size.clamp(0.0, 1.0) * 0.020;
    push_decal_quad(out, 0.0, eye_cy, eye_hw, eye_hh, face_cell_uv(0, traits.eye_style));

    let brow_cy = 1.335 + (traits.brow_height.clamp(0.0, 1.0) - 0.5) * 0.05;
    push_decal_quad(out, 0.0, brow_cy, 0.098, 0.017, face_cell_uv(1, traits.brow_style));

    let nose_cy = 1.210 + (traits.nose_height.clamp(0.0, 1.0) - 0.5) * 0.045;
    push_decal_quad(out, 0.0, nose_cy, 0.026, 0.024, face_cell_uv(2, traits.nose_style));

    let mouth_cy = 1.148 + (traits.mouth_height.clamp(0.0, 1.0) - 0.5) * 0.045;
    let mouth_hw = 0.036 + traits.mouth_size.clamp(0.0, 1.0) * 0.040;
    push_decal_quad(out, 0.0, mouth_cy, mouth_hw, 0.024, face_cell_uv(3, traits.mouth_style));

    if traits.mole_style > 0 {
        let idx = traits.mole_style.max(0) as usize;
        let side = if idx % 2 == 0 { -1.0 } else { 1.0 };
        let mx = side * (0.062 + 0.01 * (idx % 4) as f32);
        let my = 1.20 - 0.008 * (idx % 3) as f32;
        push_decal_quad(out, mx, my, 0.012, 0.012, overlay_cell_uv(traits.mole_style));
    }
    if traits.wrinkle_style != 0 {
        push_decal_quad(out, 0.0, 1.365, 0.065, 0.009, overlay_cell_uv(traits.wrinkle_style));
    }
    if traits.blush_style > 0 {
        let uv = overlay_cell_uv(traits.blush_style);
        push_decal_quad(out, -0.074, 1.202, 0.022, 0.015, uv);
        push_decal_quad(out, 0.074, 1.202, 0.022, 0.015, uv);
    }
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
    push_face_decals(&mut out, traits);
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
    fn face_shape_profiles_produce_distinct_parametric_head_geometry() {
        let oval = head_surface_point(0.8, 2.3, 0, 0.0);
        let round = head_surface_point(0.8, 2.3, 2, 0.0);
        let heart = head_surface_point(0.8, 2.3, 5, 0.0);
        assert!(round.x > oval.x, "round jaw should be wider than oval");
        assert!(heart.x < oval.x, "heart jaw should taper narrower than oval");
        for shape in 0..8 {
            let nose_pt = head_surface_point(0.0, std::f32::consts::FRAC_PI_2, shape, 0.0);
            assert!(
                nose_pt.z < FACE_Z,
                "head front z {} must stay behind FACE_Z {FACE_Z} for shape {shape}",
                nose_pt.z
            );
        }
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
    fn trait_sliders_move_decals_without_changing_body_count() {
        let base = build_avatar_mesh(&YuuTraits::default());
        let moved = build_avatar_mesh(&YuuTraits {
            eye_height: 1.0,
            eye_size: 1.0,
            mouth_size: 1.0,
            ..Default::default()
        });
        assert_eq!(base.len(), moved.len());
        assert_ne!(
            base.iter().map(|v| v.pos).collect::<Vec<_>>(),
            moved.iter().map(|v| v.pos).collect::<Vec<_>>()
        );
        let neg = build_avatar_mesh(&YuuTraits { mole_style: -1, ..Default::default() });
        assert_eq!(neg.len(), base.len());
    }
}
