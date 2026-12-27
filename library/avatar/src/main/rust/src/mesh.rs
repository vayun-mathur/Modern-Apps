//! Skinned avatar mesh: vertex format, stylized procedural character builder,
//! and glTF loading.
//!
//! [`build_avatar_mesh`] builds a complete stylized 3D upper-body character
//! (rounded head, sculpted ears, torso/outfit, arms/hands, 3D hairstyles,
//! glasses, headwear, facial hair, and face decals) bound to the 13-joint
//! [`crate::avatar`] skeleton. [`load_gltf_mesh`] parses a rigged
//! `base_upperbody.glb` when bundled.

use crate::atlas::{face_cell_uv, material_uv_rect, overlay_cell_uv, MaterialSlot};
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

/// A rounded box part swept into skinned vertices with 2-bone seam blending.
struct Part {
    center: [f32; 3],
    size: [f32; 3],
    joint: f32,
    blend_joint: f32,
    blend: f32,
    slot: MaterialSlot,
    subdiv: usize,
}

/// Default subdivisions per face edge for hero parts (head).
const ROUND_SUBDIV: usize = 4;

// Procedural builders, hairstyles, accessories, outfits, glTF loader, and
// packed attachments live in part files so every `.rs` file stays well under
// the 500-line `rustFileLength` cap.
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
        let afro = build_avatar_mesh(&YuuTraits { hair_style: 5, ..Default::default() });
        assert!(spiky.len() > bald.len(), "spiky hair must add 3D geometry over bald");
        assert!(afro.len() > bald.len(), "afro hair must add 3D geometry over bald");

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
        for v in &mesh {
            let dx = v.pos[0] - 0.31;
            let dy = v.pos[1] - 0.34;
            let dz = v.pos[2];
            if dx.abs() < 0.06 && dy.abs() < 0.06 && dz.abs() < 0.06 {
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
    fn face_quad_verts_use_face_block_uvs() {
        use crate::atlas::face_cell_uv;
        let traits = YuuTraits::default();
        let mesh = build_avatar_mesh(&traits);
        assert!(mesh.len() <= 8_192, "mesh {} verts exceeds budget", mesh.len());
        let head = j("head");
        let rows = [
            face_cell_uv(0, traits.eye_style),
            face_cell_uv(1, traits.brow_style),
            face_cell_uv(2, traits.nose_style),
            face_cell_uv(3, traits.mouth_style),
        ];
        let mut face_count = 0;
        for v in &mesh {
            if v.normal != [0.0, 0.0, 1.0] || (v.pos[2] - FACE_Z).abs() >= 1e-6 {
                continue;
            }
            assert_eq!(v.joints, [head, 0.0, 0.0, 0.0]);
            assert_eq!(v.weights, [1.0, 0.0, 0.0, 0.0]);
            assert!(v.uv[0] >= 0.0 && v.uv[0] <= 1.0);
            assert!(v.uv[1] >= 0.5 && v.uv[1] <= 1.0);
            assert!(
                rows.iter().any(|r| {
                    v.uv[0] >= r[0] - 1e-6
                        && v.uv[0] <= r[2] + 1e-6
                        && v.uv[1] >= r[1] - 1e-6
                        && v.uv[1] <= r[3] + 1e-6
                }),
                "face vert uv {:?} outside the four band cells",
                v.uv
            );
            face_count += 1;
        }
        assert_eq!(face_count, 24, "expected 4 bands x 6 verts, got {face_count}");
    }

    #[test]
    fn overlay_styles_append_extra_quads() {
        use crate::atlas::{face_cell_uv, overlay_cell_uv};
        fn is_decal(v: &&YuuVertex) -> bool {
            v.normal == [0.0, 0.0, 1.0] && (v.pos[2] - FACE_Z).abs() < 1e-6
        }
        let traits =
            YuuTraits { mole_style: 1, wrinkle_style: 2, blush_style: 3, ..Default::default() };
        let mesh = build_avatar_mesh(&traits);
        let face_count = mesh.iter().filter(is_decal).count();
        assert_eq!(face_count, 48, "overlay quads missing, got {face_count}");
        let cells = [
            face_cell_uv(0, traits.eye_style),
            face_cell_uv(1, traits.brow_style),
            face_cell_uv(2, traits.nose_style),
            face_cell_uv(3, traits.mouth_style),
            overlay_cell_uv(traits.mole_style),
            overlay_cell_uv(traits.wrinkle_style),
            overlay_cell_uv(traits.blush_style),
        ];
        for v in mesh.iter().filter(is_decal) {
            assert!(
                cells.iter().any(|r| {
                    v.uv[0] >= r[0] - 1e-6
                        && v.uv[0] <= r[2] + 1e-6
                        && v.uv[1] >= r[1] - 1e-6
                        && v.uv[1] <= r[3] + 1e-6
                }),
                "overlay vert uv {:?} outside band/overlay cells",
                v.uv
            );
        }
        assert!(mesh.len() <= 8_192);
    }
}
