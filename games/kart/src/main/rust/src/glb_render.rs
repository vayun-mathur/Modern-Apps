//! Runtime `.glb` sub-mesh emitter with hierarchical vehicle & articulated driver animations.
//!
//! When a `.glb` asset is registered for a chassis (`kart_classic`, `kart_bike`,
//! `kart_buggy`, `kart_aero`) or driver (e.g. `kado`), this module evaluates the
//! full node hierarchy and transforms each sub-mesh into world-space [`KartVertex`]
//! triangles with live per-node animations:
//! - `wheel_FL`/`wheel_FR`/`wheel_RL`/`wheel_RR`: spin + front steering + 90° Anti-Grav hover fold
//! - `steering_wheel`: rotates smoothly with steering input (`DriverAnimPose::steering_wheel_roll`)
//! - `propeller_assembly`: unfolds and spins while `underwater`
//! - `glider_wing`: visible only while `gliding`
//! - `torso` → `head`, `arm_L`, `arm_R`, `tail`, `scarf_tail`: full physics-driven [`DriverAnimPose`]

use crate::driver_anim::DriverAnimPose;
use crate::glb_loader::{GlbModel, GlbSubMesh};
use crate::mesh::KartVertex;
use glam::{Mat4, Vec3};

/// Per-frame animation inputs driving `.glb` sub-mesh node transforms.
#[derive(Debug, Clone, Copy, Default)]
pub struct GlbAnimState {
    /// Wheel rotation angle in radians.
    pub wheel_spin: f32,
    /// Front wheel steering angle in `[-1, 1]`.
    pub steer: f32,
    /// Anti-Gravity wheel fold factor (`0.0 = road`, `1.0 = 90° horizontal hover-disc`).
    pub wheel_fold: f32,
    /// Underwater rear propeller unfold factor (`0.0 = stowed`, `1.0 = deployed`).
    pub propeller_fold: f32,
    /// Underwater propeller spin angle in radians.
    pub propeller_spin: f32,
    /// True while airborne with glider wings deployed.
    pub gliding: bool,
    /// Articulated driver & steering-wheel pose computed by [`crate::driver_anim`].
    pub driver_pose: DriverAnimPose,
    /// Seat/star/ghost color tint multiplier.
    pub tint: [f32; 3],
    /// Extra emissive boost (e.g. Invincibility Star or Anti-Grav hover glow).
    pub extra_emissive: f32,
}

/// Emit a parsed [`GlbModel`] into `out` under root `world_xform` with hierarchical animations.
pub fn emit_glb_model(
    out: &mut Vec<KartVertex>,
    model: &GlbModel,
    world_xform: Mat4,
    anim: GlbAnimState,
) {
    let node_worlds = compute_animated_node_worlds(model, anim);
    for sub in &model.sub_meshes {
        let lower = sub.name.to_ascii_lowercase();
        if lower.contains("glider") && !anim.gliding {
            continue;
        }
        if lower.contains("propeller") && anim.propeller_fold <= 0.02 {
            continue;
        }
        let local_world = if let Some(&m) = node_worlds.get(sub.node_index) {
            m
        } else {
            sub.world_transform * node_anim_matrix(&lower, anim)
        };
        let node_xform = world_xform * local_world;
        emit_sub_mesh(out, sub, &lower, node_xform, anim);
    }
}

/// Evaluate animated hierarchy transforms for every node in `model.nodes` (parent → child).
fn compute_animated_node_worlds(model: &GlbModel, anim: GlbAnimState) -> Vec<Mat4> {
    let n = model.nodes.len();
    if n == 0 {
        return Vec::new();
    }
    let locals: Vec<Mat4> = model
        .nodes
        .iter()
        .map(|node| {
            let lower = node.name.to_ascii_lowercase();
            node.local_transform * node_anim_matrix(&lower, anim)
        })
        .collect();
    let mut worlds = Vec::with_capacity(n);
    for idx in 0..n {
        let mut chain = Vec::new();
        let mut cur = idx;
        for _ in 0..n {
            chain.push(locals[cur]);
            match model.nodes[cur].parent_index {
                Some(p) if p < n && p != cur => cur = p,
                _ => break,
            }
        }
        let mut acc = Mat4::IDENTITY;
        for m in chain.into_iter().rev() {
            acc *= m;
        }
        worlds.push(acc);
    }
    worlds
}

/// Compute local dynamic animation transform for one named glTF node (`+X right, +Y up, -Z fwd`).
pub(crate) fn node_anim_matrix(lower_name: &str, anim: GlbAnimState) -> Mat4 {
    let p = anim.driver_pose;
    if lower_name.contains("steering_wheel") {
        let roll = if p.steering_wheel_roll.abs() > 1e-5 {
            p.steering_wheel_roll
        } else {
            anim.steer.clamp(-1.0, 1.0) * 0.74
        };
        Mat4::from_rotation_z(-roll)
    } else if lower_name.contains("wheel") {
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
    } else if lower_name.starts_with("torso") || lower_name.contains("_torso") {
        Mat4::from_translation(Vec3::new(0.0, p.torso_bounce, 0.0))
            * Mat4::from_rotation_y(-p.torso_yaw)
            * Mat4::from_rotation_z(-p.torso_roll)
            * Mat4::from_rotation_x(-p.torso_pitch)
    } else if lower_name.contains("head") {
        let yaw =
            if p.head_yaw.abs() > 1e-5 || p.head_pitch.abs() > 1e-5 || p.head_roll.abs() > 1e-5 {
                p.head_yaw
            } else {
                anim.steer.clamp(-1.0, 1.0) * 0.30
            };
        Mat4::from_rotation_y(-yaw)
            * Mat4::from_rotation_x(-p.head_pitch)
            * Mat4::from_rotation_z(-p.head_roll)
    } else if lower_name.starts_with("arm_l") || lower_name.contains("_arm_l") {
        Mat4::from_rotation_y(-p.arm_l_yaw)
            * Mat4::from_rotation_x(p.arm_l_pitch)
            * Mat4::from_rotation_z(-p.arm_l_roll)
    } else if lower_name.starts_with("arm_r") || lower_name.contains("_arm_r") {
        Mat4::from_rotation_y(-p.arm_r_yaw)
            * Mat4::from_rotation_x(p.arm_r_pitch)
            * Mat4::from_rotation_z(-p.arm_r_roll)
    } else if lower_name.contains("tail") || lower_name.contains("scarf") {
        Mat4::from_rotation_y(p.tail_yaw) * Mat4::from_rotation_x(-p.tail_pitch)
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
    let is_wheel_hover =
        lower_name.contains("wheel") && !lower_name.contains("steering") && anim.wheel_fold > 0.35;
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
    use crate::driver_anim::{compute_driver_pose, DriverAnimInput};
    use crate::glb_loader::{GlbMaterial, GlbNodeInfo, GlbVertex};

    fn dummy_tri() -> Vec<GlbVertex> {
        vec![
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
                pos: [0.0, 0.5, -1.0],
                normal: [0.0, 1.0, 0.0],
                uv: [0.0, 1.0],
                color: [1.0; 4],
            },
        ]
    }

    fn dummy_model() -> GlbModel {
        let tri = dummy_tri();
        GlbModel {
            name: "test_kart".into(),
            nodes: Vec::new(),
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

    #[test]
    fn articulated_driver_nodes_animate_hierarchically_from_driver_pose() {
        let tri = dummy_tri();
        let model = GlbModel {
            name: "kado_test".into(),
            nodes: vec![
                GlbNodeInfo {
                    name: "torso".into(),
                    parent_index: None,
                    local_transform: Mat4::IDENTITY,
                },
                GlbNodeInfo {
                    name: "head".into(),
                    parent_index: Some(0),
                    local_transform: Mat4::from_translation(Vec3::new(0.0, 0.72, -0.04)),
                },
                GlbNodeInfo {
                    name: "arm_R".into(),
                    parent_index: Some(0),
                    local_transform: Mat4::from_translation(Vec3::new(0.18, 0.40, -0.02)),
                },
                GlbNodeInfo {
                    name: "tail".into(),
                    parent_index: Some(0),
                    local_transform: Mat4::from_translation(Vec3::new(0.0, 0.14, 0.14)),
                },
            ],
            sub_meshes: vec![
                GlbSubMesh {
                    name: "torso".into(),
                    node_index: 0,
                    parent_index: None,
                    local_transform: Mat4::IDENTITY,
                    world_transform: Mat4::IDENTITY,
                    vertices: tri.clone(),
                    indices: vec![0, 1, 2],
                    material: GlbMaterial::default(),
                },
                GlbSubMesh {
                    name: "head".into(),
                    node_index: 1,
                    parent_index: Some(0),
                    local_transform: Mat4::from_translation(Vec3::new(0.0, 0.72, -0.04)),
                    world_transform: Mat4::from_translation(Vec3::new(0.0, 0.72, -0.04)),
                    vertices: tri.clone(),
                    indices: vec![0, 1, 2],
                    material: GlbMaterial::default(),
                },
                GlbSubMesh {
                    name: "arm_R".into(),
                    node_index: 2,
                    parent_index: Some(0),
                    local_transform: Mat4::from_translation(Vec3::new(0.18, 0.40, -0.02)),
                    world_transform: Mat4::from_translation(Vec3::new(0.18, 0.40, -0.02)),
                    vertices: tri.clone(),
                    indices: vec![0, 1, 2],
                    material: GlbMaterial::default(),
                },
                GlbSubMesh {
                    name: "tail".into(),
                    node_index: 3,
                    parent_index: Some(0),
                    local_transform: Mat4::from_translation(Vec3::new(0.0, 0.14, 0.14)),
                    world_transform: Mat4::from_translation(Vec3::new(0.0, 0.14, 0.14)),
                    vertices: tri,
                    indices: vec![0, 1, 2],
                    material: GlbMaterial::default(),
                },
            ],
        };

        let mut neutral = Vec::new();
        emit_glb_model(
            &mut neutral,
            &model,
            Mat4::IDENTITY,
            GlbAnimState { tint: [1.0; 3], ..Default::default() },
        );
        let trick_pose = compute_driver_pose(DriverAnimInput {
            speed: 42.0,
            airborne: true,
            trick_timer: 0.30,
            ..Default::default()
        });
        let mut animated = Vec::new();
        emit_glb_model(
            &mut animated,
            &model,
            Mat4::IDENTITY,
            GlbAnimState { tint: [1.0; 3], driver_pose: trick_pose, ..Default::default() },
        );
        assert_eq!(neutral.len(), animated.len());
        // Right arm tip (vertex index 8) must lift upward during trick fist-pump!
        assert!(
            animated[8].pos[1] > neutral[8].pos[1] + 0.3,
            "arm_R tip should lift: neutral={:?} animated={:?}",
            neutral[8].pos,
            animated[8].pos
        );
        // Steering wheel rotates cleanly around Z without turning into a road wheel.
        let sw_mat = node_anim_matrix(
            "steering_wheel",
            GlbAnimState {
                steer: 0.8,
                wheel_fold: 1.0,
                driver_pose: DriverAnimPose { steering_wheel_roll: 0.6, ..Default::default() },
                ..Default::default()
            },
        );
        let top = sw_mat.transform_point3(Vec3::Y);
        assert!(
            top.x > 0.4 && top.z.abs() < 1e-4,
            "steering_wheel rotates cleanly around Z: {top:?}"
        );
    }
}
