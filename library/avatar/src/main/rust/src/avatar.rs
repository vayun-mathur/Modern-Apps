//! Yuu avatar model: joint hierarchy, trait mapping, forward kinematics.
//!
//! The skeleton is the 13-joint upper-body rig: `root -> spine -> chest -> neck ->
//! head`, plus `clavicle_L/R -> upperArm -> forearm -> hand` on each side.
//! Joint order here is the bone-matrix UBO order, so it must match the skinning
//! shader's `bones[]` indexing.

use crate::pose::{smoothstep, JointRotation, YuuPose, POSE_CHEER, POSE_LAUGH, POSE_WAVE};
use crate::traits::YuuTraits;
use glam::{Mat4, Quat, Vec3};

/// Bone-matrix UBO capacity: 13 joints fit with headroom for future extensions.
pub const MAX_BONES: usize = 32;

/// Joint indices in UBO order.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
#[repr(usize)]
pub enum Joint {
    /// Scene root (identity base for the turntable sway).
    Root = 0,
    /// Lower torso; body height scales this chain.
    Spine = 1,
    /// Upper torso; body weight widens this chain.
    Chest = 2,
    /// Head stalk; face shape scales the head above it.
    Neck = 3,
    /// Face + hair + attachments anchor.
    Head = 4,
    /// Left collar anchor.
    ClavicleL = 5,
    /// Left upper arm.
    UpperArmL = 6,
    /// Left forearm.
    ForearmL = 7,
    /// Left hand.
    HandL = 8,
    /// Right collar anchor.
    ClavicleR = 9,
    /// Right upper arm.
    UpperArmR = 10,
    /// Right forearm.
    ForearmR = 11,
    /// Right hand (wave/hero end effector).
    HandR = 12,
}

/// Number of modeled joints (indices `0..JOINT_COUNT`).
pub const JOINT_COUNT: usize = 13;

/// Rest-pose local offsets (metres) from each joint's parent.
pub fn rest_offset(joint: Joint) -> Vec3 {
    match joint {
        Joint::Root => Vec3::ZERO,
        Joint::Spine => Vec3::new(0.0, 0.55, 0.0),
        Joint::Chest => Vec3::new(0.0, 0.28, 0.0),
        Joint::Neck => Vec3::new(0.0, 0.22, 0.0),
        Joint::Head => Vec3::new(0.0, 0.14, 0.0),
        Joint::ClavicleL => Vec3::new(-0.16, 0.16, 0.0),
        Joint::UpperArmL => Vec3::new(-0.10, -0.04, 0.0),
        Joint::ForearmL => Vec3::new(0.0, -0.26, 0.0),
        Joint::HandL => Vec3::new(0.0, -0.24, 0.0),
        Joint::ClavicleR => Vec3::new(0.16, 0.16, 0.0),
        Joint::UpperArmR => Vec3::new(0.10, -0.04, 0.0),
        Joint::ForearmR => Vec3::new(0.0, -0.26, 0.0),
        Joint::HandR => Vec3::new(0.0, -0.24, 0.0),
    }
}

/// Parent joint index, if any.
pub fn parent_of(joint: Joint) -> Option<Joint> {
    match joint {
        Joint::Root => None,
        Joint::Spine => Some(Joint::Root),
        Joint::Chest => Some(Joint::Spine),
        Joint::Neck => Some(Joint::Chest),
        Joint::Head => Some(Joint::Neck),
        Joint::ClavicleL => Some(Joint::Chest),
        Joint::UpperArmL => Some(Joint::ClavicleL),
        Joint::ForearmL => Some(Joint::UpperArmL),
        Joint::HandL => Some(Joint::ForearmL),
        Joint::ClavicleR => Some(Joint::Chest),
        Joint::UpperArmR => Some(Joint::ClavicleR),
        Joint::ForearmR => Some(Joint::UpperArmR),
        Joint::HandR => Some(Joint::ForearmR),
    }
}

/// Children of a joint, in hierarchy order.
pub fn children_of(joint: Joint) -> &'static [Joint] {
    match joint {
        Joint::Root => &[Joint::Spine],
        Joint::Spine => &[Joint::Chest],
        Joint::Chest => &[Joint::Neck, Joint::ClavicleL, Joint::ClavicleR],
        Joint::Neck => &[Joint::Head],
        Joint::Head => &[],
        Joint::ClavicleL => &[Joint::UpperArmL],
        Joint::UpperArmL => &[Joint::ForearmL],
        Joint::ForearmL => &[Joint::HandL],
        Joint::HandL => &[],
        Joint::ClavicleR => &[Joint::UpperArmR],
        Joint::UpperArmR => &[Joint::ForearmR],
        Joint::ForearmR => &[Joint::HandR],
        Joint::HandR => &[],
    }
}

/// All joints in parent-before-child order (safe for forward kinematics).
pub const ALL_JOINTS: [Joint; JOINT_COUNT] = [
    Joint::Root,
    Joint::Spine,
    Joint::Chest,
    Joint::Neck,
    Joint::Head,
    Joint::ClavicleL,
    Joint::UpperArmL,
    Joint::ForearmL,
    Joint::HandL,
    Joint::ClavicleR,
    Joint::UpperArmR,
    Joint::ForearmR,
    Joint::HandR,
];

/// Joint name key used in pose joint maps.
pub fn joint_name(joint: Joint) -> &'static str {
    match joint {
        Joint::Root => "root",
        Joint::Spine => "spine",
        Joint::Chest => "chest",
        Joint::Neck => "neck",
        Joint::Head => "head",
        Joint::ClavicleL => "clavicle_L",
        Joint::UpperArmL => "upperArm_L",
        Joint::ForearmL => "forearm_L",
        Joint::HandL => "hand_L",
        Joint::ClavicleR => "clavicle_R",
        Joint::UpperArmR => "upperArm_R",
        Joint::ForearmR => "forearm_R",
        Joint::HandR => "hand_R",
    }
}

/// Look up a joint by its [`joint_name`] key.
pub fn joint_by_name(name: &str) -> Option<Joint> {
    ALL_JOINTS.iter().copied().find(|j| joint_name(*j) == name)
}

/// Compute world-space bone matrices for a single pose over the rest skeleton.
pub fn compute_bone_matrices(traits: &YuuTraits, pose: &YuuPose, time_s: f32) -> [Mat4; MAX_BONES] {
    compute_blended_bone_matrices(traits, pose, pose, 1.0, time_s)
}

/// Compute world-space skinning matrices (`world * inverse_bind`) smoothly
/// blended between `from_pose` and `to_pose` at normalized `blend_t` (0..=1),
/// layered with subtle idle breathing and lively pose motion at `time_s`.
///
/// At `time_s == 0.0`, all sinusoidal breathing/sway terms evaluate to 0 so
/// rest-pose assertions remain exact.
pub fn compute_blended_bone_matrices(
    traits: &YuuTraits,
    from_pose: &YuuPose,
    to_pose: &YuuPose,
    blend_t: f32,
    time_s: f32,
) -> [Mat4; MAX_BONES] {
    let inverse_bind = rest_world_matrices();
    let mut out = [Mat4::IDENTITY; MAX_BONES];
    let alpha = smoothstep(blend_t);
    let sway = (time_s * 1.2).sin() * 0.02;
    let breath = (time_s * 2.1).sin();
    let wave_osc = (time_s * 6.0).sin();
    let mut world = [Mat4::IDENTITY; JOINT_COUNT];

    for joint in ALL_JOINTS.iter().copied() {
        let mut offset = rest_offset(joint);
        match joint {
            Joint::Spine | Joint::Chest => {
                offset.y *= traits.height_scale();
            }
            _ => {}
        }
        match joint {
            Joint::Chest
            | Joint::ClavicleL
            | Joint::ClavicleR
            | Joint::UpperArmL
            | Joint::UpperArmR => {
                offset.x *= traits.weight_scale();
            }
            _ => {}
        }
        // Subtle idle breathing: gentle chest rise + shoulder lift (zero at t=0).
        match joint {
            Joint::Chest => offset.y += breath * 0.008,
            Joint::ClavicleL | Joint::ClavicleR => offset.y += breath * 0.004,
            _ => {}
        }

        let name = joint_name(joint);
        let q_from =
            from_pose.joints.get(name).copied().unwrap_or_else(JointRotation::identity).to_quat();
        let q_to =
            to_pose.joints.get(name).copied().unwrap_or_else(JointRotation::identity).to_quat();
        let mut rot = q_from.slerp(q_to, alpha);
        rot *= live_motion_quat(joint, &to_pose.id, alpha, sway, breath, wave_osc);

        let scale = if joint == Joint::Head { traits.head_scale() } else { Vec3::ONE };
        let local = Mat4::from_translation(offset) * Mat4::from_quat(rot) * Mat4::from_scale(scale);
        let parent_world = match parent_of(joint) {
            Some(p) => {
                let pi = ALL_JOINTS.iter().position(|jj| *jj == p).unwrap_or(usize::MAX);
                if pi == usize::MAX {
                    Mat4::IDENTITY
                } else {
                    world[pi]
                }
            }
            None => Mat4::IDENTITY,
        };
        let ji = ALL_JOINTS.iter().position(|jj| *jj == joint).unwrap_or(usize::MAX);
        if ji != usize::MAX {
            world[ji] = parent_world * local;
        }
        out[joint as usize] = parent_world * local * inverse_bind[joint as usize];
    }
    out
}

/// Subtle procedural life motion layered over the blended pose (identity at t=0).
fn live_motion_quat(
    joint: Joint,
    pose_id: &str,
    alpha: f32,
    sway: f32,
    breath: f32,
    wave_osc: f32,
) -> Quat {
    match joint {
        Joint::Root => Quat::from_rotation_y(sway),
        Joint::Head => {
            let nod = breath * 0.015;
            let extra = if pose_id == POSE_LAUGH { wave_osc * 0.05 * alpha } else { 0.0 };
            Quat::from_rotation_x(nod + extra)
        }
        Joint::ForearmR | Joint::HandR if pose_id == POSE_WAVE => {
            Quat::from_rotation_z(wave_osc * 0.16 * alpha)
        }
        Joint::UpperArmL | Joint::UpperArmR if pose_id == POSE_CHEER => {
            let sign = if joint == Joint::UpperArmL { 1.0 } else { -1.0 };
            Quat::from_rotation_z(sign * wave_osc * 0.08 * alpha)
        }
        Joint::ClavicleL | Joint::ClavicleR if pose_id == POSE_LAUGH => {
            let sign = if joint == Joint::ClavicleL { 1.0 } else { -1.0 };
            Quat::from_rotation_z(sign * wave_osc * 0.06 * alpha)
        }
        _ => Quat::IDENTITY,
    }
}

/// Inverse bind-pose matrices: inverse of each joint's rest-pose world matrix.
fn rest_world_matrices() -> [Mat4; MAX_BONES] {
    let mut world = [Mat4::IDENTITY; JOINT_COUNT];
    for joint in ALL_JOINTS.iter().copied() {
        let local = Mat4::from_translation(rest_offset(joint));
        let parent_world = match parent_of(joint) {
            Some(p) => {
                let pi = ALL_JOINTS.iter().position(|jj| *jj == p).unwrap_or(usize::MAX);
                if pi == usize::MAX {
                    Mat4::IDENTITY
                } else {
                    world[pi]
                }
            }
            None => Mat4::IDENTITY,
        };
        let ji = ALL_JOINTS.iter().position(|jj| *jj == joint).unwrap_or(usize::MAX);
        if ji != usize::MAX {
            world[ji] = parent_world * local;
        }
    }
    let mut out = [Mat4::IDENTITY; MAX_BONES];
    for joint in ALL_JOINTS.iter().copied() {
        let ji = ALL_JOINTS.iter().position(|jj| *jj == joint).unwrap_or(usize::MAX);
        if ji != usize::MAX {
            out[joint as usize] = world[ji].inverse();
        }
    }
    out
}

#[cfg(test)]
#[path = "avatar_tests.rs"]
mod tests;

#[cfg(test)]
#[path = "avatar_tests_extra.rs"]
mod tests_extra;
