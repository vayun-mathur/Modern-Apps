//! Runtime `.glb` sub-mesh emitter with live vehicle & driver node animations.
//!
//! When a `.glb` asset is registered for a chassis (`kart_classic`, `kart_bike`,
//! `kart_buggy`, `kart_aero`) or driver (e.g. `kado`, `alistair`), this module
//! transforms each named sub-mesh into world-space [`KartVertex`] triangles with
//! per-node live animation overrides:
//! - `wheel_FL`/`wheel_FR`/`wheel_RL`/`wheel_RR`: spin + front steering + 90° Anti-Grav hover fold
//! - `propeller_assembly`: unfolds and spins while `underwater`
//! - `glider_wing`: visible only while `gliding`
//! - `head`: subtly looks into turns (`steer`)

use crate::glb_loader::{GlbModel, GlbSubMesh};
use crate::mesh::KartVertex;
use glam::{Mat4, Vec3};

/// Per-frame animation inputs driving `.glb` sub-mesh node transforms.
#[derive(Debug, Clone, Copy, Default)]
pub struct GlbAnimState {
    /// Wheel rotation angle in radians.
    pub wheel_spin: f32,
    /// Front wheel / head steering angle in `[-1, 1]`.
    pub steer: f32,
    /// Anti-Gravity wheel fold factor (`0.0 = road`, `1.0 = 90° horizontal hover-disc`).
    pub wheel_fold: f32,
    /// Underwater rear propeller unfold factor (`0.0 = stowed`, `1.0 = deployed`).
    pub propeller_fold: f32,
    /// Underwater propeller spin angle in radians.
    pub propeller_spin: f32,
    /// True while airborne with glider wings deployed.
    pub gliding: bool,
    /// Seat/star/ghost color tint multiplier.
    pub tint: [f32; 3],
    /// Extra emissive boost (e.g. Invincibility Star or Anti-Grav hover glow).
    pub extra_emissive: f32,
}

/// Emit a parsed [`GlbModel`] into `out` under root `world_xform` with live sub-mesh animations.
pub fn emit_glb_model(
    out: &mut Vec<KartVertex>,
    model: &GlbModel,
    world_xform: Mat4,
    anim: GlbAnimState,
) {
    for sub in &model.sub_meshes {
        let lower = sub.name.to_ascii_lowercase();
        if lower.contains("glider") && !anim.gliding {
            continue;
        }
        if lower.contains("propeller") && anim.propeller_fold <= 0.02 {
            continue;
        }
        let anim_local = node_anim_matrix(&lower, anim);
        let node_xform = world_xform * sub.world_transform * anim_local;
        emit_sub_mesh(out, sub, &lower, node_xform, anim);
    }
}

fn node_anim_matrix(lower_name: &str, anim: GlbAnimState) -> Mat4 {
    if lower_name.contains("wheel") {
        let is_front =
            lower_name.contains("fl") || lower_name.contains("fr") || lower_name.contains("front");
        let is_left =
            lower_name.contains("fl") || lower_name.contains("rl") || lower_name.contains("_l");
        let fold_sign = if is_left { 1.0 } else { -1.0 };
        let fold_rot =
            Mat4::from_rotation_z(fold_sign * anim.wheel_fold * std::f32::consts::FRAC_PI_2);
        let steer_rot = if is_front {
            Mat4::from_rotation_y(-anim.steer.clamp(-1.0, 1.0) * 0.42)
        } else {
            Mat4::IDENTITY
        };
        let spin_rot = Mat4::from_rotation_x(anim.wheel_spin);
        steer_rot * fold_rot * spin_rot
    } else if lower_name.contains("propeller") {
        let scale = anim.propeller_fold.clamp(0.05, 1.0);
        Mat4::from_scale(Vec3::splat(scale)) * Mat4::from_rotation_z(anim.propeller_spin)
    } else if lower_name.contains("head") {
        Mat4::from_rotation_y(-anim.steer.clamp(-1.0, 1.0) * 0.30)
    } else {
        Mat4::IDENTITY
    }
}

fn emit_sub_mesh(
    out: &mut Vec<KartVertex>,
    sub: &GlbSubMesh,
    lower_name: &str,
    xform: Mat4,
    anim: GlbAnimState,
) {
    let mat = &sub.material;
    let is_wheel_hover = lower_name.contains("wheel") && anim.wheel_fold > 0.35;
    let emissive_mag = mat.emissive_factor[0]
        .max(mat.emissive_factor[1])
        .max(mat.emissive_factor[2])
        .max(if is_wheel_hover { 0.85 * anim.wheel_fold } else { 0.0 })
        .max(anim.extra_emissive);
    let clearcoat = if lower_name.contains("chassis") || lower_name.contains("body") {
        mat.metallic_factor.max(0.65)
    } else {
        mat.metallic_factor.max(0.25)
    };
    let roughness = mat.roughness_factor.clamp(0.08, 0.98);
    let mat_vec = [roughness, clearcoat, emissive_mag, 0.0];

    let base_col = [
        (mat.base_color_factor[0] * anim.tint[0]).clamp(0.0, 1.0),
        (mat.base_color_factor[1] * anim.tint[1]).clamp(0.0, 1.0),
        (mat.base_color_factor[2] * anim.tint[2]).clamp(0.0, 1.0),
    ];

    let normal_mat = xform.inverse().transpose();
    for &idx in &sub.indices {
        let Some(v) = sub.vertices.get(idx as usize) else {
            continue;
        };
        let p = xform.transform_point3(Vec3::from_array(v.pos));
        let n = normal_mat
            .transform_vector3(Vec3::from_array(v.normal))
            .try_normalize()
            .unwrap_or(Vec3::Y);
        let mut col = [
            (base_col[0] * v.color[0]).clamp(0.0, 1.0),
            (base_col[1] * v.color[1]).clamp(0.0, 1.0),
            (base_col[2] * v.color[2]).clamp(0.0, 1.0),
        ];
        if is_wheel_hover {
            let k = anim.wheel_fold;
            col = [
                col[0] * (1.0 - k) + 0.14 * k,
                col[1] * (1.0 - k) + 0.90 * k,
                col[2] * (1.0 - k) + 1.00 * k,
            ];
        }
        out.push(KartVertex::pbr(p.to_array(), n.to_array(), col, v.uv, mat_vec));
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::glb_loader::{GlbMaterial, GlbVertex};

    fn dummy_model() -> GlbModel {
        let tri = vec![
            GlbVertex {
                pos: [0.0, 0.0, 0.0],
                normal: [0.0, 1.0, 0.0],
                uv: [0.0, 0.0],
                color: [1.0; 4],
            },
            GlbVertex {
                pos: [1.0, 0.0, 0.0],
                normal: [0.0, 1.0, 0.0],
                uv: [1.0, 0.0],
                color: [1.0; 4],
            },
            GlbVertex {
                pos: [0.0, 0.0, 1.0],
                normal: [0.0, 1.0, 0.0],
                uv: [0.0, 1.0],
                color: [1.0; 4],
            },
        ];
        GlbModel {
            name: "test_kart".into(),
            sub_meshes: vec![
                GlbSubMesh {
                    name: "chassis".into(),
                    node_index: 0,
                    parent_index: None,
                    local_transform: Mat4::IDENTITY,
                    world_transform: Mat4::IDENTITY,
                    vertices: tri.clone(),
                    indices: vec![0, 1, 2],
                    material: GlbMaterial::default(),
                },
                GlbSubMesh {
                    name: "wheel_FL".into(),
                    node_index: 1,
                    parent_index: Some(0),
                    local_transform: Mat4::from_translation(Vec3::new(-0.9, 0.0, 0.8)),
                    world_transform: Mat4::from_translation(Vec3::new(-0.9, 0.0, 0.8)),
                    vertices: tri.clone(),
                    indices: vec![0, 1, 2],
                    material: GlbMaterial::default(),
                },
                GlbSubMesh {
                    name: "propeller_assembly".into(),
                    node_index: 2,
                    parent_index: Some(0),
                    local_transform: Mat4::IDENTITY,
                    world_transform: Mat4::IDENTITY,
                    vertices: tri.clone(),
                    indices: vec![0, 1, 2],
                    material: GlbMaterial::default(),
                },
                GlbSubMesh {
                    name: "glider_wing".into(),
                    node_index: 3,
                    parent_index: Some(0),
                    local_transform: Mat4::IDENTITY,
                    world_transform: Mat4::IDENTITY,
                    vertices: tri,
                    indices: vec![0, 1, 2],
                    material: GlbMaterial::default(),
                },
            ],
        }
    }

    #[test]
    fn glider_and_propeller_toggle_by_anim_state_and_wheels_glow_in_antigrav() {
        let model = dummy_model();
        let mut standard = Vec::new();
        emit_glb_model(
            &mut standard,
            &model,
            Mat4::IDENTITY,
            GlbAnimState { tint: [1.0, 1.0, 1.0], ..Default::default() },
        );
        // Only chassis + wheel_FL (propeller and glider stowed).
        assert_eq!(standard.len(), 6);

        let mut transformed = Vec::new();
        emit_glb_model(
            &mut transformed,
            &model,
            Mat4::IDENTITY,
            GlbAnimState {
                tint: [1.0, 1.0, 1.0],
                wheel_fold: 1.0,
                propeller_fold: 1.0,
                propeller_spin: 1.2,
                gliding: true,
                ..Default::default()
            },
        );
        assert_eq!(transformed.len(), 12);
        // Folded wheel emits bright cyan glow.
        assert!(transformed[3].mat[2] > 0.7);
    }
}
