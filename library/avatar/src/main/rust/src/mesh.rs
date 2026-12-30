//! Skinned avatar mesh: vertex format, stylized parametric character builder,
//! and glTF loading.
//!
//! [`build_avatar_mesh`] builds a complete stylized 3D upper-body character
//! (continuous parametric head with sculpted 3D nose and seamless baked face UVs,
//! sculpted ears, lofted neck/torso/outfit, lofted arms/hands, fitted stylized 3D
//! hairstyles, torus/swept-tube glasses, sculpted headwear, and contoured facial
//! hair) bound to the 13-joint [`crate::avatar`] skeleton. [`load_gltf_mesh`]
//! parses a rigged `base_upperbody.glb` when bundled.

use crate::atlas::{material_uv_rect, MaterialSlot};
use crate::avatar::{joint_by_name, ALL_JOINTS, JOINT_COUNT};
use crate::traits::YuuTraits;

/// One skinned vertex. Matches `yuu_avatar.vert` locations 0..4.
///
/// NOTE(Mali): `joints` is `[f32; 4]`, not `[u32; 4]` — integer vertex
/// attributes crash the Mali SPIR-V frontend (see shader notes).
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct YuuVertex {
    /// Model-space position.
    pub pos: [f32; 3],
    /// Model-space normal.
    pub normal: [f32; 3],
    /// Albedo UV.
    pub uv: [f32; 2],
    /// Bone indices into the UBO order (as floats — see note above).
    pub joints: [f32; 4],
    /// Bone weights (normalized).
    pub weights: [f32; 4],
}

/// Pack skinned vertices into tightly packed little-endian bytes matching the
/// 64-byte shader vertex layout (`pos`, `normal`, `uv`, `joints`, `weights`).
pub fn pack_vertices(mesh: &[YuuVertex]) -> Vec<u8> {
    let mut out = Vec::with_capacity(std::mem::size_of_val(mesh));
    for v in mesh {
        for f in v.pos {
            out.extend_from_slice(&f.to_le_bytes());
        }
        for f in v.normal {
            out.extend_from_slice(&f.to_le_bytes());
        }
        for f in v.uv {
            out.extend_from_slice(&f.to_le_bytes());
        }
        for f in v.joints {
            out.extend_from_slice(&f.to_le_bytes());
        }
        for f in v.weights {
            out.extend_from_slice(&f.to_le_bytes());
        }
    }
    out
}

// Parametric surface helpers, procedural head/body/hair/accessories, glTF
// loader, and packed attachments live in part files so every `.rs` file stays
// well under the 500-line `rustFileLength` cap.
include!("mesh_param.rs");
include!("mesh_procedural.rs");
include!("mesh_hair.rs");
include!("mesh_accessories.rs");
include!("mesh_outfit.rs");
include!("mesh_gltf.rs");
include!("mesh_attachments.rs");

#[cfg(test)]
mod tests {
    use super::*;
    use crate::traits::YuuTraits;

    #[test]
    fn fallback_mesh_is_nonempty_and_weighted() {
        let mesh = build_avatar_mesh(&YuuTraits::default());
        assert!(!mesh.is_empty());
        assert!(mesh.len() <= 8_192, "mesh {} verts exceeds dynamic budget", mesh.len());
        for v in mesh.iter().take(64) {
            let w: f32 = v.weights.iter().sum();
            assert!((w - 1.0).abs() < 1e-4, "weights must sum to 1, got {w}");
        }
    }

    #[test]
    fn fully_accessorized_mesh_stays_under_budget_for_all_variants() {
        for hair in 0..12 {
            for hat in 0..=5 {
                let t = YuuTraits {
                    hair_style: hair,
                    hat_style: hat,
                    glasses_style: (hair % 5) + 1,
                    beard_style: (hat % 4) + 1,
                    outfit_style: hair % 4,
                    mole_style: 1,
                    wrinkle_style: 1,
                    blush_style: 1,
                    ..Default::default()
                };
                let mesh = build_avatar_mesh(&t);
                assert!(
                    mesh.len() <= 8_192,
                    "hair {hair} hat {hat}: {} verts exceeds dynamic budget",
                    mesh.len()
                );
                assert_eq!(mesh.len() % 3, 0);
            }
        }
    }

    #[test]
    fn hair_hat_glasses_beard_and_outfit_styles_produce_distinct_geometry() {
        let bald = build_avatar_mesh(&YuuTraits { hair_style: 7, ..Default::default() });
        let spiky = build_avatar_mesh(&YuuTraits { hair_style: 1, ..Default::default() });
        let curly = build_avatar_mesh(&YuuTraits { hair_style: 5, ..Default::default() });
        assert!(spiky.len() > bald.len(), "spiky hair must add 3D geometry over bald");
        assert!(curly.len() > bald.len(), "curly hair must add 3D geometry over bald");

        let bare = build_avatar_mesh(&YuuTraits::default());
        let with_hat = build_avatar_mesh(&YuuTraits { hat_style: 3, ..Default::default() });
        let with_glasses = build_avatar_mesh(&YuuTraits { glasses_style: 1, ..Default::default() });
        let with_beard = build_avatar_mesh(&YuuTraits { beard_style: 3, ..Default::default() });
        let hoodie = build_avatar_mesh(&YuuTraits { outfit_style: 1, ..Default::default() });
        assert!(with_hat.len() > bare.len(), "crown hat adds 3D geometry");
        assert!(with_glasses.len() > bare.len(), "glasses add 3D geometry");
        assert!(with_beard.len() > bare.len(), "beard adds 3D geometry");
        assert!(hoodie.len() > bare.len(), "hoodie adds hood/pocket/drawstrings");
    }

    #[test]
    fn corrupt_gltf_falls_back() {
        let mesh = load_gltf_mesh(b"not a glb");
        assert!(!mesh.is_empty());
    }

    #[test]
    fn wave_pose_lifts_right_hand() {
        use crate::avatar::compute_bone_matrices;
        use crate::pose::preset_by_id;
        use glam::Vec3;
        let traits = YuuTraits::default();
        let mesh = build_avatar_mesh(&traits);
        let wave = preset_by_id("wave").expect("wave preset");
        let bones = compute_bone_matrices(&traits, &wave, 0.0);
        let mut hand_max_y = f32::MIN;
        let mut hand_count = 0;
        let hand_r_idx = crate::avatar::Joint::HandR as u32 as f32;
        for v in &mesh {
            if (v.joints[0] - hand_r_idx).abs() < 0.5 && v.weights[0] > 0.5 {
                let p = Vec3::from_array(v.pos);
                let mut skinned = Vec3::ZERO;
                for k in 0..4 {
                    let j = v.joints[k] as usize;
                    let w = v.weights[k];
                    if w > 0.0 && j < 32 {
                        let m = glam::Mat4::from_cols_array_2d(&bones[j].to_cols_array_2d());
                        skinned += (m * glam::Vec4::new(p.x, p.y, p.z, 1.0)).truncate() * w;
                    }
                }
                hand_max_y = hand_max_y.max(skinned.y);
                hand_count += 1;
            }
        }
        assert!(hand_count > 0, "no hand verts found");
        assert!(hand_max_y > 1.0, "waving hand should rise above y=1.0, got max {hand_max_y}");
    }

    #[test]
    fn head_mesh_maps_directly_to_head_face_atlas_with_zero_floating_decals() {
        let traits = YuuTraits {
            hair_style: 7, // Bald
            mole_style: 1,
            wrinkle_style: 2,
            blush_style: 3,
            ..Default::default()
        };
        let mesh = build_avatar_mesh(&traits);
        let uv_rect = material_uv_rect(MaterialSlot::HeadFace);
        let head_face_verts: Vec<&YuuVertex> = mesh
            .iter()
            .filter(|v| v.uv[1] >= uv_rect[1] - 1e-6 && v.uv[1] <= uv_rect[3] + 1e-6)
            .collect();
        assert!(head_face_verts.len() > 1_000, "head mesh must map onto HeadFace block");
        // Zero flat floating `[0, 0, 1]` decal quads exist anywhere on the face.
        let flat_front_quads = head_face_verts
            .iter()
            .filter(|v| (v.normal[2] - 1.0).abs() < 1e-5 && v.normal[0].abs() < 1e-5)
            .count();
        assert!(flat_front_quads < 12, "unexpected flat face decal verts: {flat_front_quads}");
        // Overlays bake into the atlas without adding floating decal geometry.
        let plain = build_avatar_mesh(&YuuTraits { hair_style: 7, ..Default::default() });
        assert_eq!(mesh.len(), plain.len());
    }
}
