// Core procedural mesh primitives, sculpted head/ears, face decals, and
// top-level avatar assembly.
//
// Included by `mesh.rs` (same module scope) so every file stays < 500 lines.

type RoundedGrid = Vec<Vec<([f32; 3], [f32; 3], [f32; 2])>>;

/// Push a rounded axis-aligned box into `out`, mapped onto `part.slot`'s atlas
/// region with `part.subdiv × part.subdiv` cells per face.
fn box_skinned(out: &mut Vec<YuuVertex>, part: &Part) {
    box_skinned_rotated(out, part, [0.0, 0.0, 0.0]);
}

/// Push a rounded box rotated around its own center by Euler XYZ degrees.
fn box_skinned_rotated(out: &mut Vec<YuuVertex>, part: &Part, euler_deg: [f32; 3]) {
    let (cx, cy, cz) = (part.center[0], part.center[1], part.center[2]);
    let (sx, sy, sz) = (part.size[0] / 2.0, part.size[1] / 2.0, part.size[2] / 2.0);
    let min_half = sx.min(sy).min(sz).max(1e-4);
    let r = (min_half * 0.62).min(0.06);
    let rot = glam::Quat::from_euler(
        glam::EulerRot::XYZ,
        euler_deg[0].to_radians(),
        euler_deg[1].to_radians(),
        euler_deg[2].to_radians(),
    );
    let has_rot = euler_deg[0] != 0.0 || euler_deg[1] != 0.0 || euler_deg[2] != 0.0;
    let c = [
        [-sx, -sy, -sz],
        [sx, -sy, -sz],
        [sx, sy, -sz],
        [-sx, sy, -sz],
        [-sx, -sy, sz],
        [sx, -sy, sz],
        [sx, sy, sz],
        [-sx, sy, sz],
    ];
    let faces: [([usize; 4], [[f32; 2]; 4]); 6] = [
        ([0, 1, 2, 3], [[0.0, 0.0], [1.0, 0.0], [1.0, 1.0], [0.0, 1.0]]),
        ([5, 4, 7, 6], [[0.0, 0.0], [1.0, 0.0], [1.0, 1.0], [0.0, 1.0]]),
        ([4, 0, 3, 7], [[0.0, 0.0], [1.0, 0.0], [1.0, 1.0], [0.0, 1.0]]),
        ([1, 5, 6, 2], [[0.0, 0.0], [1.0, 0.0], [1.0, 1.0], [0.0, 1.0]]),
        ([4, 5, 1, 0], [[0.0, 0.0], [1.0, 0.0], [1.0, 1.0], [0.0, 1.0]]),
        ([3, 2, 6, 7], [[0.0, 0.0], [1.0, 0.0], [1.0, 1.0], [0.0, 1.0]]),
    ];
    let uv_rect = material_uv_rect(part.slot);
    let w0 = 1.0 - part.blend;
    let s = part.subdiv.max(1);
    for (corners, face_uv) in faces {
        let mut grid: RoundedGrid = Vec::with_capacity(s + 1);
        for iy in 0..=s {
            let v = iy as f32 / s as f32;
            let mut row = Vec::with_capacity(s + 1);
            for ix in 0..=s {
                let u = ix as f32 / s as f32;
                let mut local = [0.0f32; 3];
                let mut uv = [0.0f32; 2];
                let ws = [(1.0 - u) * (1.0 - v), u * (1.0 - v), u * v, (1.0 - u) * v];
                for k in 0..4 {
                    for a in 0..3 {
                        local[a] += ws[k] * c[corners[k]][a];
                    }
                    uv[0] += ws[k] * face_uv[k][0];
                    uv[1] += ws[k] * face_uv[k][1];
                }
                let half = [sx, sy, sz];
                let clamped = [
                    local[0].clamp(-(half[0] - r), half[0] - r),
                    local[1].clamp(-(half[1] - r), half[1] - r),
                    local[2].clamp(-(half[2] - r), half[2] - r),
                ];
                let mut n = rounded_normal_from_offset(local, clamped);
                let mut pt = [
                    clamped[0] + n[0] * r,
                    clamped[1] + n[1] * r,
                    clamped[2] + n[2] * r,
                ];
                if has_rot {
                    pt = (rot * glam::Vec3::from_array(pt)).to_array();
                    n = (rot * glam::Vec3::from_array(n)).normalize_or_zero().to_array();
                }
                let world_pt = [cx + pt[0], cy + pt[1], cz + pt[2]];
                let mapped_uv = [
                    uv_rect[0] + uv[0] * (uv_rect[2] - uv_rect[0]),
                    uv_rect[1] + uv[1] * (uv_rect[3] - uv_rect[1]),
                ];
                row.push((world_pt, n, mapped_uv));
            }
            grid.push(row);
        }
        for iy in 0..s {
            for ix in 0..s {
                let quad = [
                    grid[iy][ix],
                    grid[iy][ix + 1],
                    grid[iy + 1][ix + 1],
                    grid[iy + 1][ix],
                ];
                for k in [0, 1, 2, 0, 2, 3] {
                    let (pos, normal, uv) = quad[k];
                    out.push(YuuVertex {
                        pos,
                        normal,
                        uv,
                        joints: [part.joint, part.blend_joint, 0.0, 0.0],
                        weights: [w0, part.blend, 0.0, 0.0],
                    });
                }
            }
        }
    }
}

/// Convenience helper for rigid single-joint attachments (hair, hats, glasses, beard).
fn head_box(
    out: &mut Vec<YuuVertex>,
    center: [f32; 3],
    size: [f32; 3],
    euler_deg: [f32; 3],
    slot: MaterialSlot,
    subdiv: usize,
) {
    let head = j("head");
    let part = Part {
        center,
        size,
        joint: head,
        blend_joint: head,
        blend: 0.0,
        slot,
        subdiv,
    };
    box_skinned_rotated(out, &part, euler_deg);
}

fn rounded_normal_from_offset(local: [f32; 3], clamped: [f32; 3]) -> [f32; 3] {
    let mut n = [
        local[0] - clamped[0],
        local[1] - clamped[1],
        local[2] - clamped[2],
    ];
    let len = (n[0] * n[0] + n[1] * n[1] + n[2] * n[2]).sqrt();
    if len < 1e-6 {
        let mut ax = 0;
        let mut best = local[0].abs();
        for (a, value) in local.iter().enumerate().skip(1) {
            if value.abs() > best {
                best = value.abs();
                ax = a;
            }
        }
        let mut nn = [0.0f32; 3];
        nn[ax] = if local[ax] >= 0.0 { 1.0 } else { -1.0 };
        return nn;
    }
    n[0] /= len;
    n[1] /= len;
    n[2] /= len;
    n
}

fn j(name: &str) -> f32 {
    joint_by_name(name).map(|jj| jj as u32 as f32).unwrap_or(0.0)
}

/// Face decal plane: just proud of the head front (z = 0.14) so decals never z-fight.
const FACE_Z: f32 = 0.145;

fn push_decal_quad(out: &mut Vec<YuuVertex>, cx: f32, cy: f32, hw: f32, hh: f32, uv: [f32; 4]) {
    let head = j("head");
    let corners = [
        ([cx - hw, cy - hh], [uv[0], uv[1]]),
        ([cx + hw, cy - hh], [uv[2], uv[1]]),
        ([cx + hw, cy + hh], [uv[2], uv[3]]),
        ([cx - hw, cy + hh], [uv[0], uv[3]]),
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
    let eye_off = 0.03 + traits.eye_spacing.clamp(0.0, 1.0) * 0.03;
    let eye_hw = eye_off + 0.038 + traits.eye_size.clamp(0.0, 1.0) * 0.028;
    let eye_cy = 1.315 + (traits.eye_height.clamp(0.0, 1.0) - 0.5) * 0.055;
    let eye_hh = 0.018 + traits.eye_size.clamp(0.0, 1.0) * 0.022;
    push_decal_quad(out, 0.0, eye_cy, eye_hw, eye_hh, face_cell_uv(0, traits.eye_style));

    let brow_cy = 1.375 + (traits.brow_height.clamp(0.0, 1.0) - 0.5) * 0.05;
    push_decal_quad(out, 0.0, brow_cy, 0.088, 0.014, face_cell_uv(1, traits.brow_style));

    let nose_cy = 1.258 + (traits.nose_height.clamp(0.0, 1.0) - 0.5) * 0.045;
    push_decal_quad(out, 0.0, nose_cy, 0.024, 0.022, face_cell_uv(2, traits.nose_style));

    let mouth_cy = 1.192 + (traits.mouth_height.clamp(0.0, 1.0) - 0.5) * 0.045;
    let mouth_hw = 0.032 + traits.mouth_size.clamp(0.0, 1.0) * 0.042;
    push_decal_quad(out, 0.0, mouth_cy, mouth_hw, 0.018, face_cell_uv(3, traits.mouth_style));

    if traits.mole_style > 0 {
        let idx = traits.mole_style.max(0) as usize;
        let side = if idx % 2 == 0 { -1.0 } else { 1.0 };
        let mx = side * (0.055 + 0.01 * (idx % 4) as f32);
        let my = 1.25 - 0.008 * (idx % 3) as f32;
        push_decal_quad(out, mx, my, 0.012, 0.012, overlay_cell_uv(traits.mole_style));
    }
    if traits.wrinkle_style != 0 {
        push_decal_quad(out, 0.0, 1.40, 0.06, 0.008, overlay_cell_uv(traits.wrinkle_style));
    }
    if traits.blush_style > 0 {
        let uv = overlay_cell_uv(traits.blush_style);
        push_decal_quad(out, -0.072, 1.235, 0.022, 0.015, uv);
        push_decal_quad(out, 0.072, 1.235, 0.022, 0.015, uv);
    }
}

/// Build the complete stylized 3D procedural upper-body Yuu avatar mesh.
pub fn build_avatar_mesh(traits: &YuuTraits) -> Vec<YuuVertex> {
    let mut out = Vec::with_capacity(4096);
    let head = j("head");
    let neck = j("neck");
    let chest = j("chest");

    // Sculpted rounded head + soft chin/jaw.
    box_skinned(&mut out, &Part {
        center: [0.0, 1.28, 0.0],
        size: [0.30, 0.30, 0.28],
        joint: head,
        blend_joint: neck,
        blend: 0.12,
        slot: MaterialSlot::Skin,
        subdiv: ROUND_SUBDIV,
    });
    box_skinned(&mut out, &Part {
        center: [0.0, 1.12, 0.015],
        size: [0.22, 0.11, 0.22],
        joint: head,
        blend_joint: neck,
        blend: 0.22,
        slot: MaterialSlot::Skin,
        subdiv: 2,
    });
    // Sculpted left & right ears scaled by ear_size (0..1).
    let ear_s = 0.72 + traits.ear_size.clamp(0.0, 1.0) * 0.56;
    for side in [-1.0f32, 1.0] {
        box_skinned_rotated(
            &mut out,
            &Part {
                center: [side * 0.155, 1.26, -0.008],
                size: [0.048 * ear_s, 0.088 * ear_s, 0.056 * ear_s],
                joint: head,
                blend_joint: head,
                blend: 0.0,
                slot: MaterialSlot::Skin,
                subdiv: 2,
            },
            [0.0, side * -12.0, side * -6.0],
        );
        head_box(
            &mut out,
            [side * 0.158, 1.26, 0.006],
            [0.022 * ear_s, 0.046 * ear_s, 0.026 * ear_s],
            [0.0, side * -12.0, 0.0],
            MaterialSlot::SkinShade,
            1,
        );
    }
    // Neck.
    box_skinned(&mut out, &Part {
        center: [0.0, 1.02, 0.0],
        size: [0.105, 0.11, 0.105],
        joint: neck,
        blend_joint: chest,
        blend: 0.28,
        slot: MaterialSlot::Skin,
        subdiv: 2,
    });

    // Outfit torso + arms + hands with thumbs.
    push_outfit_body(&mut out, traits);
    // 3D hairstyles, glasses, facial hair, and headwear.
    push_hair_mesh(&mut out, traits);
    push_glasses_mesh(&mut out, traits);
    push_beard_mesh(&mut out, traits);
    push_hat_mesh(&mut out, traits);
    // Face decals (eyes, brows, nose, mouth, overlays).
    push_face_decals(&mut out, traits);
    out
}

#[cfg(test)]
mod procedural_tests {
    use super::*;

    #[test]
    fn rounded_normal_face_corner_and_zero_cases() {
        assert_eq!(rounded_normal_from_offset([0.1, 0.02, 0.0], [0.1, 0.02, 0.0]), [1.0, 0.0, 0.0]);
        assert_eq!(rounded_normal_from_offset([0.0, -0.3, 0.1], [0.0, -0.3, 0.1]), [0.0, -1.0, 0.0]);
        assert_eq!(rounded_normal_from_offset([0.0; 3], [0.0; 3]), [1.0, 0.0, 0.0]);
        let n = rounded_normal_from_offset([1.0, 1.0, 0.0], [0.5, 0.5, 0.0]);
        let inv = std::f32::consts::FRAC_1_SQRT_2;
        assert!((n[0] - inv).abs() < 1e-6 && (n[1] - inv).abs() < 1e-6 && n[2] == 0.0);
    }

    #[test]
    fn joint_index_helper_maps_names_and_defaults_to_root() {
        assert_eq!(j("head"), 4.0);
        assert_eq!(j("root"), 0.0);
        assert_eq!(j("hand_L"), 8.0);
        assert_eq!(j("nope"), 0.0);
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
